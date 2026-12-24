package dev.localmind.data.model

import android.content.Context
import android.net.Uri
import android.os.StatFs
import dev.localmind.inference.DigestStatus
import dev.localmind.inference.ModelFileSource
import dev.localmind.inference.ModelManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Owns `filesDir/models` and is the only place a model file is written.
 *
 * Download is not "finished when the last byte arrives". In order: resumable
 * transfer into `<name>.part`, SHA-256 against the catalog, GGUF header and
 * architecture check, then an atomic rename. A `.part` file is deleted on any
 * failure so a half file can never look like a model.
 */
class ModelStore(private val context: Context) : ModelFileSource {

    private val modelsDir: File = File(context.filesDir, "models").apply { mkdirs() }

    private val index = ModelIntegrityIndex(modelsDir)

    private val downloader = ModelDownloader(modelsDir, ::freeSpaceBytes)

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

    // ---------------------------------------------------------- ModelFileSource
    //
    // The lifecycle coordinator asks these questions instead of reading the
    // filesystem and the catalog itself, so `core:inference` stays free of both.

    override fun absolutePath(fileName: String): String = file(fileName).absolutePath

    override fun sizeBytes(fileName: String): Long = file(fileName).length()

    override fun manifest(fileName: String): ModelManifest.Manifest? =
        (ModelManifest.read(file(fileName)) as? ModelManifest.Result.Valid)?.manifest

    override fun recordedSha256(fileName: String): String? = index.get(fileName)?.sha256

    /**
     * What we can say without rehashing 1.2 GB: the digest recorded at install
     * time against the digest pinned in the catalog. No recorded digest is
     * missing evidence, never a mismatch.
     */
    override fun digestStatus(fileName: String): DigestStatus {
        val pinned = ModelCatalog.byFileName(fileName)?.sha256 ?: return DigestStatus.UNVERIFIED
        val recorded = index.get(fileName)?.sha256 ?: return DigestStatus.UNVERIFIED
        return if (recorded.equals(pinned, ignoreCase = true)) {
            DigestStatus.VERIFIED
        } else {
            DigestStatus.MISMATCH
        }
    }

    override fun expectedArchitecture(fileName: String): String? =
        ModelCatalog.byFileName(fileName)?.architecture

    override fun exists(fileName: String): Boolean = file(fileName).let { it.isFile && it.length() > 0 }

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
    fun requiredFreeBytes(entry: ModelEntry): Long = ModelDownloader.requiredFreeBytes(entry)

    fun hasSpaceFor(entry: ModelEntry): Boolean = freeSpaceBytes() >= requiredFreeBytes(entry)

    /**
     * Verifies an installed file end to end.
     *
     * Slow on purpose — it hashes the whole file — so it moves itself to IO
     * instead of trusting every caller to remember. It did not, and a Verify tap
     * hashed 1.2 GB on the main thread.
     */
    suspend fun verify(fileName: String, entry: ModelEntry? = null): Pair<Integrity, String?> =
        withContext(Dispatchers.IO) {
        val target = file(fileName)
        if (!target.isFile) return@withContext Integrity.UNREADABLE to null
        val manifest = (ModelManifest.read(target) as? ModelManifest.Result.Valid)?.manifest
            ?: return@withContext Integrity.UNREADABLE to null
        if (entry?.sha256 == null) {
            return@withContext Integrity.UNVERIFIED to ModelManifest.sha256(target)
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
        if (manifest.blockCount == null) return@withContext Integrity.UNREADABLE to digest
        integrity to digest
    }

    suspend fun importFromUri(uri: Uri, targetName: String, onProgress: (Long) -> Unit = {}): Result<File> =
        withContext(Dispatchers.IO) {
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
        }

    /**
     * Downloads, verifies and installs one model, and records the digest so the
     * integrity state survives a restart.
     *
     * The transfer itself lives in [ModelDownloader], which has no Android
     * dependency and is therefore driven end to end by
     * `ModelDownloadIntegrationTest` against a real local HTTP server.
     */
    fun download(entry: ModelEntry, allowUnverified: Boolean): Flow<DownloadState> =
        downloader.download(entry, allowUnverified).onEach { state ->
            if (state is DownloadState.Done && state.sha256 != null) {
                index.record(
                    IntegrityRecord(
                        fileName = entry.fileName,
                        sha256 = state.sha256,
                        sizeBytes = state.file.length(),
                        matchedCatalog = entry.sha256 != null &&
                            state.sha256.equals(entry.sha256, ignoreCase = true),
                        checkedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }

    /** Stops a transfer in flight. Safe to call when nothing is downloading. */
    fun cancelDownload(fileName: String) = downloader.cancel(fileName)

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
