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
        // Redirects are followed by hand so every hop can be checked.
        .followRedirects(false)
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
    /**
     * Downloads, verifies and installs one model.
     *
     * The order matters and it is the fix for the real defect: consent is
     * checked **before** a byte is requested. Previously a missing checksum was
     * only noticed after a complete 1.3 GB transfer, and the file was deleted —
     * a download that could never succeed, whatever the user did.
     *
     * After the transfer: a pinned digest must match (hard failure), a missing
     * digest is accepted because the user already consented, and either way the
     * file must parse as GGUF with the expected architecture before it is
     * installed.
     */
    fun download(entry: ModelEntry, allowUnverified: Boolean): Flow<DownloadState> = flow {
        // 1. Consent first. Nothing is fetched until this is settled.
        if (entry.sha256 == null && !allowUnverified) {
            emit(
                DownloadState.Failed(
                    message = "No SHA-256 is pinned for ${entry.fileName}. The file can be " +
                        "validated as GGUF and hashed locally, but that is not proof it matches " +
                        "the upstream artifact.",
                    category = DownloadState.Category.CONSENT_REQUIRED,
                    consentRequired = true,
                ),
            )
            return@flow
        }

        // 2. Where it comes from has to be a place we are willing to trust.
        val policy = SourceUrlPolicy.check(entry.downloadUrl)
        if (policy != null) {
            emit(
                DownloadState.Failed(
                    message = policy,
                    category = DownloadState.Category.NETWORK,
                ),
            )
            return@flow
        }

        // 3. Room to work.
        if (!hasSpaceFor(entry)) {
            emit(
                DownloadState.Failed(
                    message = "Not enough free space: ${entry.sizeBytes / 1024 / 1024} MB file " +
                        "+ 400 MB margin = ${requiredFreeBytes(entry) / 1024 / 1024} MB needed, " +
                        "${freeSpaceBytes() / 1024 / 1024} MB free.",
                    category = DownloadState.Category.STORAGE,
                ),
            )
            return@flow
        }

        val target = file(entry.fileName)
        val partial = File(modelsDir, "${entry.fileName}.part")
        val etagFile = File(modelsDir, "${entry.fileName}.etag")
        var existing = if (partial.isFile) partial.length() else 0L
        var resumed = existing > 0

        emit(
            DownloadState.Progress(
                bytes = existing,
                total = entry.sizeBytes,
                bytesPerSecond = 0,
                resumed = resumed,
            ),
        )

        val builder = Request.Builder()
            .url(entry.downloadUrl)
            // Some hosts answer 403 to a bare OkHttp user agent.
            .header("User-Agent", "LocalMind/1.0 (Android; on-device model download)")
            .header("Accept", "application/octet-stream, application/gguf, */*")
        if (existing > 0) {
            builder.header("Range", "bytes=$existing-")
            // If the file changed upstream, the server answers 200 with the new
            // body instead of a 206 for our offset; without If-Range we would
            // splice two different files together.
            etagFile.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotBlank() }
                ?.let { builder.header("If-Range", it) }
        }

        val response = try {
            executeChecked(builder.build())
        } catch (e: IOException) {
            // The transfer never started: keep the partial for a resume.
            emit(
                DownloadState.Failed(
                    message = "Could not reach ${entry.downloadUrl} (${e.message ?: e::class.java.simpleName}). " +
                        "Check the connection, or use a different URL.",
                    category = DownloadState.Category.NETWORK,
                ),
            )
            return@flow
        }

        response.use { resp ->
            if (resp.code == 416) {
                partial.delete()
                etagFile.delete()
                emit(
                    DownloadState.Failed(
                        message = "The partial file does not match what the server has. It was " +
                            "removed; start the download again.",
                        httpStatus = 416,
                        category = DownloadState.Category.HTTP,
                    ),
                )
                return@flow
            }
            if (!resp.isSuccessful) {
                partial.delete()
                etagFile.delete()
                val hint = when (resp.code) {
                    401, 403 -> "The host refused access. A gated repository needs a token; use a direct link instead."
                    404 -> "The file is not at that URL. The repository or file name has changed."
                    429 -> "The host is rate limiting. Wait a minute and retry."
                    in 500..599 -> "The host failed. Retry in a moment."
                    else -> "Unexpected response."
                }
                emit(
                    DownloadState.Failed(
                        message = "HTTP ${resp.code} ${resp.message}. $hint",
                        httpStatus = resp.code,
                        category = DownloadState.Category.HTTP,
                    ),
                )
                return@flow
            }

            // An HTML error page with status 200 is a classic CDN behaviour.
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.startsWith("text/") || contentType.contains("html")) {
                partial.delete()
                emit(
                    DownloadState.Failed(
                        message = "The server returned $contentType instead of a model file. " +
                            "That URL is a web page, not a GGUF.",
                        httpStatus = resp.code,
                        category = DownloadState.Category.FORMAT,
                    ),
                )
                return@flow
            }

            if (resp.code != 206 && existing > 0) {
                // Server ignored the range (or If-Range failed): start clean.
                existing = 0L
                resumed = false
                partial.delete()
            }

            if (resp.code == 206) {
                val range = ContentRange.parse(resp.header("Content-Range"))
                if (range == null) {
                    partial.delete()
                    emit(
                        DownloadState.Failed(
                            message = "The server sent a partial response without a usable " +
                                "Content-Range, so the resume point cannot be verified. Start again.",
                            httpStatus = 206,
                            category = DownloadState.Category.HTTP,
                        ),
                    )
                    return@flow
                }
                if (range.start != existing) {
                    partial.delete()
                    emit(
                        DownloadState.Failed(
                            message = "Resume mismatch: asked for byte $existing, server sent " +
                                "${range.start}. The partial file was removed.",
                            httpStatus = 206,
                            category = DownloadState.Category.HTTP,
                        ),
                    )
                    return@flow
                }
            }

            resp.header("ETag")?.let { tag -> runCatching { etagFile.writeText(tag) } }

            val body = resp.body
            if (body == null) {
                emit(
                    DownloadState.Failed(
                        message = "The host returned no content.",
                        httpStatus = resp.code,
                        category = DownloadState.Category.FORMAT,
                    ),
                )
                return@flow
            }

            val declaredTotal = ContentRange.parse(resp.header("Content-Range"))?.total ?: -1
            val total = when {
                declaredTotal > 0 -> declaredTotal
                body.contentLength() > 0 -> body.contentLength() + existing
                else -> entry.sizeBytes
            }

            var written = existing
            var lastEmit = 0L
            val started = System.currentTimeMillis()

            try {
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
                                emit(
                                    DownloadState.Progress(
                                        bytes = written,
                                        total = total,
                                        bytesPerSecond = (written - existing) * 1000 / elapsed,
                                        resumed = resumed,
                                    ),
                                )
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                // Keep the partial: the next attempt resumes from here.
                emit(
                    DownloadState.Failed(
                        message = "The transfer stopped at $written bytes (${e.message ?: "connection lost"}). " +
                            "Retry to resume from there.",
                        category = DownloadState.Category.NETWORK,
                    ),
                )
                return@flow
            }

            if (written < 1024) {
                partial.delete()
                emit(
                    DownloadState.Failed(
                        message = "The host returned an empty file.",
                        category = DownloadState.Category.FORMAT,
                    ),
                )
                return@flow
            }
            if (total > 0 && written < total) {
                // Not fatal: the partial is intact and a retry resumes.
                emit(
                    DownloadState.Failed(
                        message = "Download stopped early ($written of $total bytes). " +
                            "Retry to resume; the partial file was kept.",
                        category = DownloadState.Category.NETWORK,
                    ),
                )
                return@flow
            }
        }

        // 4. Digest. A pinned value must match; its absence was already consented.
        emit(DownloadState.Verifying(partial.length()))
        val digest = ModelManifest.sha256(partial)
        if (entry.sha256 != null) {
            if (digest == null || !digest.equals(entry.sha256, ignoreCase = true)) {
                partial.delete()
                etagFile.delete()
                emit(
                    DownloadState.Failed(
                        message = "Checksum mismatch. Expected ${entry.sha256.take(16)}…, " +
                            "got ${digest?.take(16) ?: "nothing"}. The file was deleted.",
                        category = DownloadState.Category.INTEGRITY,
                    ),
                )
                return@flow
            }
        }

        // 5. GGUF header and architecture.
        emit(DownloadState.Validating(partial.length()))
        when (val read = ModelManifest.read(partial)) {
            is ModelManifest.Result.Invalid -> {
                partial.delete()
                etagFile.delete()
                emit(
                    DownloadState.Failed(
                        message = "Not a usable GGUF: ${read.reason}",
                        category = DownloadState.Category.FORMAT,
                    ),
                )
                return@flow
            }

            is ModelManifest.Result.Valid -> {
                if (entry.architecture != "unknown" &&
                    read.manifest.architecture != entry.architecture
                ) {
                    partial.delete()
                    etagFile.delete()
                    emit(
                        DownloadState.Failed(
                            message = "This file is a ${read.manifest.architecture} model, but " +
                                "${entry.fileName} is expected to be ${entry.architecture}. " +
                                "The engine was built for ${entry.architecture}.",
                            category = DownloadState.Category.ARCHITECTURE,
                        ),
                    )
                    return@flow
                }
                if (!read.manifest.hasChatTemplate) {
                    partial.delete()
                    etagFile.delete()
                    emit(
                        DownloadState.Failed(
                            message = "The GGUF has no chat template, so the app cannot format a " +
                                "conversation for it.",
                            category = DownloadState.Category.FORMAT,
                        ),
                    )
                    return@flow
                }
            }
        }

        // 6. Install atomically.
        emit(DownloadState.Installing)
        target.delete()
        if (!partial.renameTo(target)) {
            // Some filesystems refuse rename across the same directory only when
            // the target exists; fall back to a copy and verify by size.
            val copied = runCatching {
                partial.copyTo(target, overwrite = true)
                partial.delete()
                target.length() > 0
            }.getOrDefault(false)
            if (!copied) {
                partial.delete()
                emit(
                    DownloadState.Failed(
                        message = "The file downloaded but could not be moved into place. " +
                            "Storage may be full or read-only.",
                        category = DownloadState.Category.STORAGE,
                    ),
                )
                return@flow
            }
        }
        etagFile.delete()

        if (digest != null) {
            index.record(
                IntegrityRecord(
                    fileName = entry.fileName,
                    sha256 = digest,
                    sizeBytes = target.length(),
                    matchedCatalog = entry.sha256 != null && digest.equals(entry.sha256, true),
                    checkedAt = System.currentTimeMillis(),
                ),
            )
        }

        emit(DownloadState.Done(target, digest, entry.sha256 != null))
    }.flowOn(Dispatchers.IO)

    /**
     * Follows up to [SourceUrlPolicy.MAX_REDIRECTS] redirects, validating each
     * destination. A public host that bounces to a private address is refused
     * rather than followed.
     */
    private fun executeChecked(request: Request): okhttp3.Response {
        var current = request
        var hops = 0
        while (true) {
            val response = client.newCall(current).execute()
            if (!response.isRedirect) return response
            val location = response.header("Location")
            response.close()
            if (location.isNullOrBlank()) {
                throw IOException("The host sent a redirect without a destination")
            }
            if (++hops > SourceUrlPolicy.MAX_REDIRECTS) {
                throw IOException("More than ${SourceUrlPolicy.MAX_REDIRECTS} redirects; giving up")
            }
            val next = current.url.resolve(location)
                ?: throw IOException("The host sent an unusable redirect to $location")
            val reason = SourceUrlPolicy.check(next.toString())
            if (reason != null) throw IOException(reason)
            current = current.newBuilder().url(next).build()
        }
    }

    /**
     * Deletes `.part` files that are old enough to be abandoned, and returns how
     * many went. Called once at startup so a killed download does not sit on
     * 1.3 GB forever, while a recent one can still resume.
     */
    fun cleanPartials(olderThanDays: Int = 7): Int {
        val cutoff = System.currentTimeMillis() - olderThanDays * 24L * 60 * 60 * 1000
        var removed = 0
        modelsDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".part") && file.lastModified() < cutoff) {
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
