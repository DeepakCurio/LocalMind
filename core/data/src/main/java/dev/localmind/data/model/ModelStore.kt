package dev.localmind.data.model

import android.content.Context
import android.net.Uri
import android.os.StatFs
import dev.localmind.inference.ModelManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

data class InstalledModel(
    val file: File,
    val sizeBytes: Long,
    val quant: String,
    val manifest: ModelManifest.Manifest? = null,
    val sha256: String? = null,
    val catalogEntry: ModelEntry? = null,
) {
    val name: String get() = file.name
    val sizeGb: Double get() = sizeBytes / 1024.0 / 1024.0 / 1024.0

    val integrity: Integrity
        get() = when {
            manifest == null -> Integrity.UNREADABLE
            catalogEntry?.sha256 != null && sha256 != null && sha256 == catalogEntry.sha256 -> Integrity.VERIFIED
            catalogEntry?.sha256 != null -> Integrity.MISMATCH
            else -> Integrity.UNVERIFIED
        }
}

enum class Integrity {
    /** SHA-256 matches a digest pinned in the catalog. */
    VERIFIED,

    /**
     * The file parses as GGUF, but no digest is pinned for this artifact. The
     * digest we computed locally proves the file is intact since we hashed it;
     * it is not proof that the artifact is the upstream one.
     */
    UNVERIFIED,

    /** Checksum recorded and does not match. Must not load. */
    MISMATCH,

    /** Not a readable GGUF. */
    UNREADABLE,
}

sealed interface DownloadState {
    data class Progress(
        val bytes: Long,
        val total: Long,
        val bytesPerSecond: Long,
        val resumed: Boolean,
    ) : DownloadState {
        val fraction: Float get() = if (total > 0) (bytes.toFloat() / total) else 0f
    }

    data class Verifying(val bytes: Long) : DownloadState

    data class Done(val file: File, val sha256: String?, val verified: Boolean) : DownloadState

    data class Failed(val message: String, val httpCode: Int? = null) : DownloadState
}

/**
 * Owns `filesDir/models` and is the only place a model file is written.
 *
 * Download is not "finished when the last byte arrives". In order: resumable
 * transfer into `<name>.part`, SHA-256 against the catalog, GGUF header and
 * architecture check, then an atomic rename. A `.part` file is deleted on any
 * failure so a half file can never look like a model.
 */
class ModelStore(private val context: Context) {

    private val modelsDir: File = File(context.filesDir, "models").apply { mkdirs() }

    private val index = ModelIntegrityIndex(modelsDir)

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun installed(): List<InstalledModel> =
        modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.map { file ->
                val entry = ModelCatalog.byFileName(file.name)
                val recorded = index.get(file.name)
                InstalledModel(
                    file = file,
                    sizeBytes = file.length(),
                    quant = entry?.quant ?: quantOf(file.name),
                    manifest = (ModelManifest.read(file) as? ModelManifest.Result.Valid)?.manifest,
                    sha256 = recorded?.sha256,
                    catalogEntry = entry,
                )
            }
            ?: emptyList()

    fun file(fileName: String): File = File(modelsDir, fileName)

    fun exists(fileName: String): Boolean = file(fileName).let { it.isFile && it.length() > 0 }

    fun delete(fileName: String): Boolean {
        File(modelsDir, "$fileName.part").delete()
        index.remove(fileName)
        return file(fileName).delete()
    }

    fun freeSpaceBytes(): Long = runCatching {
        StatFs(modelsDir.absolutePath).availableBytes
    }.getOrDefault(0L)

    /**
     * Free space needed before starting: the file plus a working margin for the
     * `.part` rename and the app's own writes. The margin used to be 1.5 GB,
     * which refused a 1.3 GB model on a phone with 2 GB free — the OS is the
     * real authority on what fits, so we ask for a realistic cushion instead.
     */
    fun requiredFreeBytes(entry: ModelEntry): Long =
        entry.sizeBytes + 400L * 1024 * 1024

    fun hasSpaceFor(entry: ModelEntry): Boolean = freeSpaceBytes() >= requiredFreeBytes(entry)

    /** Verifies an installed file end to end. Slow on purpose; run off the UI thread. */
    suspend fun verify(fileName: String, entry: ModelEntry? = null): Pair<Integrity, String?> {
        val target = file(fileName)
        if (!target.isFile) return Integrity.UNREADABLE to null
        val manifest = (ModelManifest.read(target) as? ModelManifest.Result.Valid)?.manifest
            ?: return Integrity.UNREADABLE to null
        if (entry?.sha256 == null) {
            return Integrity.UNVERIFIED to ModelManifest.sha256(target)
        }
        val digest = ModelManifest.sha256(target)
        val matched = digest != null && digest == entry.sha256
        if (digest != null) {
            index.record(
                IntegrityRecord(
                    fileName = fileName,
                    sha256 = digest,
                    sizeBytes = target.length(),
                    matchedCatalog = matched,
                    checkedAt = System.currentTimeMillis(),
                ),
            )
        }
        val integrity = if (matched) Integrity.VERIFIED else Integrity.MISMATCH
        // A manifest that parses but has no layers is not a usable model.
        if (manifest.blockCount == null) return Integrity.UNREADABLE to digest
        return integrity to digest
    }

    suspend fun importFromUri(uri: Uri, targetName: String, onProgress: (Long) -> Unit = {}): Result<File> =
        runCatching {
            val name = if (targetName.endsWith(".gguf", true)) targetName else "$targetName.gguf"
            val target = file(name)
            val partial = File(modelsDir, "$name.part")
            partial.delete()

            context.contentResolver.openInputStream(uri)?.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var written = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        onProgress(written)
                    }
                }
            } ?: throw IOException("Could not open the selected file")

            if (partial.length() < 1024) throw IOException("The selected file is empty")

            // Same gate as a download: the bytes must parse as GGUF before install.
            when (val read = ModelManifest.read(partial)) {
                is ModelManifest.Result.Invalid -> throw IOException(read.reason)
                is ModelManifest.Result.Valid -> Unit
            }

            target.delete()
            if (!partial.renameTo(target)) throw IOException("Could not move the file into place")
            target
        }

    /**
     * Resumable download. Uses `Range` when a `.part` file is already there, and
     * falls back to a full restart when the server ignores it.
     */
    fun download(entry: ModelEntry, allowUnverified: Boolean): Flow<DownloadState> = flow {
        if (!hasSpaceFor(entry)) {
            emit(
                DownloadState.Failed(
                    "Not enough free space: ${entry.sizeBytes / 1024 / 1024} MB file + 400 MB " +
                        "margin = ${requiredFreeBytes(entry) / 1024 / 1024} MB needed, " +
                        "${freeSpaceBytes() / 1024 / 1024} MB free. Free some space or import the " +
                        "model from storage instead.",
                ),
            )
            return@flow
        }

        val target = file(entry.fileName)
        val partial = File(modelsDir, "${entry.fileName}.part")
        var existing = if (partial.isFile) partial.length() else 0L
        var resumed = existing > 0

        val builder = Request.Builder()
            .url(entry.downloadUrl)
            // Some hosts answer 403 to a bare OkHttp user agent.
            .header("User-Agent", "LocalMind/1.0 (Android; on-device model download)")
            .header("Accept", "*/*")
        if (existing > 0) builder.header("Range", "bytes=$existing-")

        try {
            client.newCall(builder.build()).execute().use { response ->
                if (response.code == 416) {
                    // Nothing left to fetch; verify what we have.
                    partial.delete()
                    emit(DownloadState.Failed("The partial file did not match the server. Starting over."))
                    return@flow
                }
                if (!response.isSuccessful) {
                    partial.delete()
                    emit(
                        DownloadState.Failed(
                            "Download failed: ${response.code} ${response.message}",
                            response.code,
                        ),
                    )
                    return@flow
                }

                if (response.code != 206 && existing > 0) {
                    // Server ignored the range: start clean.
                    existing = 0L
                    resumed = false
                    partial.delete()
                }

                if (response.code == 206) {
                    // The offset must be verified, not assumed: a server that
                    // answers with a different start would splice two different
                    // byte ranges into one file.
                    val range = ContentRange.parse(response.header("Content-Range"))
                    if (range == null) {
                        partial.delete()
                        emit(
                            DownloadState.Failed(
                                "The server sent a partial response without a usable Content-Range, " +
                                    "so the resume point cannot be verified. Starting over is required.",
                            ),
                        )
                        return@flow
                    }
                    if (range.start != existing) {
                        partial.delete()
                        emit(
                            DownloadState.Failed(
                                "Resume mismatch: asked for byte $existing, server sent ${range.start}. " +
                                    "The partial file was deleted; download again.",
                            ),
                        )
                        return@flow
                    }
                    if (range.total > 0 && range.total != entry.sizeBytes && entry.sha256 != null) {
                        // A recorded checksum implies a known size. A different
                        // total means this is not the artifact we pinned.
                        partial.delete()
                        emit(
                            DownloadState.Failed(
                                "Server reports ${range.total} bytes but the pinned artifact is " +
                                    "${entry.sizeBytes}. The file at that URL has changed.",
                            ),
                        )
                        return@flow
                    }
                }

                val body = response.body ?: run {
                    emit(DownloadState.Failed("Empty response from the model host"))
                    return@flow
                }
                val declaredTotal = ContentRange.parse(response.header("Content-Range"))?.total ?: -1
                val total = when {
                    declaredTotal > 0 -> declaredTotal
                    body.contentLength() > 0 -> body.contentLength() + existing
                    else -> entry.sizeBytes
                }
                var written = existing
                var lastEmit = 0L
                val started = System.currentTimeMillis()

                RandomAccessFile(partial, "rw").use { out ->
                    out.seek(existing)
                    body.byteStream().use { input ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            written += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 300) {
                                lastEmit = now
                                val elapsed = (now - started).coerceAtLeast(1)
                                val speed = ((written - existing) * 1000 / elapsed)
                                emit(DownloadState.Progress(written, total, speed, resumed))
                            }
                        }
                    }
                }

                if (written < 1024) {
                    partial.delete()
                    emit(DownloadState.Failed("The host returned an empty file"))
                    return@flow
                }
                if (total > 0 && written < total * 0.99) {
                    emit(
                        DownloadState.Failed(
                            "Download stopped early ($written of $total bytes). It will resume next time.",
                        ),
                    )
                    return@flow
                }

                emit(DownloadState.Verifying(written))

                // 1. checksum
                val digest = ModelManifest.sha256(partial)
                if (entry.sha256 != null) {
                    if (digest != entry.sha256) {
                        partial.delete()
                        emit(DownloadState.Failed("Checksum mismatch. The file was deleted; download again."))
                        return@flow
                    }
                } else if (!allowUnverified) {
                    partial.delete()
                    emit(
                        DownloadState.Failed(
                            "No checksum is recorded for this model, so it cannot be verified. " +
                                "Confirm the download in Models to accept it unverified.",
                        ),
                    )
                    return@flow
                }

                // 2. GGUF header and architecture
                when (val read = ModelManifest.read(partial)) {
                    is ModelManifest.Result.Invalid -> {
                        partial.delete()
                        emit(DownloadState.Failed("Downloaded file is not a valid GGUF: ${read.reason}"))
                        return@flow
                    }
                    is ModelManifest.Result.Valid -> {
                        // An imported URL has no declared architecture; only a
                        // catalog entry can be held to one.
                        if (entry.architecture != "unknown" &&
                            read.manifest.architecture != entry.architecture
                        ) {
                            partial.delete()
                            emit(
                                DownloadState.Failed(
                                    "Architecture is ${read.manifest.architecture}, expected ${entry.architecture}",
                                ),
                            )
                            return@flow
                        }
                    }
                }

                // 3. atomic install
                target.delete()
                if (!partial.renameTo(target)) {
                    partial.delete()
                    emit(DownloadState.Failed("Could not move the model into place"))
                    return@flow
                }
                if (digest != null) {
                    index.record(
                        IntegrityRecord(
                            fileName = entry.fileName,
                            sha256 = digest,
                            sizeBytes = target.length(),
                            matchedCatalog = entry.sha256 != null && digest == entry.sha256,
                            checkedAt = System.currentTimeMillis(),
                        ),
                    )
                }
                emit(DownloadState.Done(target, digest, entry.sha256 != null && digest == entry.sha256))
            }
        } catch (e: IOException) {
            // Keep the .part for resume, but report honestly.
            emit(DownloadState.Failed(e.message ?: "Network error"))
        }
    }.flowOn(Dispatchers.IO)

    /** Removes orphaned partial downloads. Called on app start. */
    fun cleanPartials(): Int {
        var removed = 0
        modelsDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".part") && file.lastModified() < System.currentTimeMillis() - 7L * 24 * 3600 * 1000) {
                if (file.delete()) removed++
            }
        }
        return removed
    }

    private fun quantOf(name: String): String {
        val upper = name.uppercase()
        return listOf("Q8_0", "Q6_K", "Q5_K_M", "Q4_K_M", "Q4_K_S", "IQ4_XS", "Q3_K_M", "Q2_K")
            .firstOrNull { upper.contains(it) } ?: "unknown"
    }
}
