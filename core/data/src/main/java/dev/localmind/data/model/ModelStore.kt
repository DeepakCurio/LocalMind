package dev.localmind.data.model

import android.content.Context
import android.net.Uri
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class InstalledModel(
    val file: File,
    val sizeBytes: Long,
    val quant: String,
) {
    val name: String get() = file.name
    val sizeGb: Double get() = sizeBytes / 1024.0 / 1024.0 / 1024.0
}

sealed interface DownloadState {
    data class Progress(val bytes: Long, val total: Long, val bytesPerSecond: Long) : DownloadState {
        val fraction: Float get() = if (total > 0) (bytes.toFloat() / total) else 0f
    }
    data class Done(val file: File) : DownloadState
    data class Failed(val message: String, val httpCode: Int? = null) : DownloadState
}

/**
 * Owns `filesDir/models`. Models live in app-private storage: no permission,
 * no SAF grant, and the file cannot be read by another app.
 */
class ModelStore(private val context: Context) {

    private val modelsDir: File = File(context.filesDir, "models").apply { mkdirs() }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun installed(): List<InstalledModel> =
        modelsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
            ?.sortedByDescending { it.length() }
            ?.map { InstalledModel(it, it.length(), quantOf(it.name)) }
            ?: emptyList()

    fun file(fileName: String): File = File(modelsDir, fileName)

    fun exists(fileName: String): Boolean = file(fileName).let { it.isFile && it.length() > 0 }

    fun delete(fileName: String): Boolean = file(fileName).delete()

    fun freeSpaceBytes(): Long = runCatching {
        val stat = StatFs(modelsDir.absolutePath)
        stat.availableBytes
    }.getOrDefault(0L)

    /** Copies a GGUF the user picked from storage into the models folder. */
    suspend fun importFromUri(uri: Uri, targetName: String, onProgress: (Long) -> Unit = {}): Result<File> =
        runCatching {
            val target = file(targetName)
            val partial = File(modelsDir, "$targetName.part")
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

            if (partial.length() == 0L) throw IOException("The selected file is empty")
            if (!target.delete() && target.exists()) throw IOException("Could not replace ${target.name}")
            if (!partial.renameTo(target)) throw IOException("Could not move the file into place")
            target
        }

    /**
     * Streams a model from Hugging Face. Downloads to `<name>.part` and only
     * renames on success, so a dropped connection never leaves a half file that
     * looks loadable.
     */
    fun download(entry: ModelEntry): Flow<DownloadState> = flow {
        if (entry.sizeBytes > 0 && freeSpaceBytes() < entry.sizeBytes * 1.15) {
            emit(DownloadState.Failed("Not enough free space for ${entry.label}"))
            return@flow
        }

        val target = file(entry.fileName)
        val partial = File(modelsDir, "${entry.fileName}.part")
        if (partial.exists()) partial.delete()

        val request = Request.Builder().url(ModelCatalog.downloadUrl(entry)).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    emit(
                        DownloadState.Failed(
                            "Download failed: ${response.code} ${response.message}",
                            response.code,
                        ),
                    )
                    return@flow
                }
                val body = response.body ?: run {
                    emit(DownloadState.Failed("Empty response from the model host"))
                    return@flow
                }
                val total = if (body.contentLength() > 0) body.contentLength() else entry.sizeBytes
                var written = 0L
                var lastEmit = 0L
                val started = System.currentTimeMillis()

                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            written += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 250) {
                                lastEmit = now
                                val elapsed = (now - started).coerceAtLeast(1)
                                emit(DownloadState.Progress(written, total, written * 1000 / elapsed))
                            }
                        }
                    }
                }

                if (written == 0L) {
                    partial.delete()
                    emit(DownloadState.Failed("The host returned an empty file"))
                    return@flow
                }
                if (total > 0 && written < total * 0.99) {
                    partial.delete()
                    emit(DownloadState.Failed("Download stopped early ($written of $total bytes)"))
                    return@flow
                }

                target.delete()
                if (!partial.renameTo(target)) {
                    emit(DownloadState.Failed("Could not move the model into place"))
                    return@flow
                }
                emit(DownloadState.Done(target))
            }
        } catch (e: IOException) {
            partial.delete()
            emit(DownloadState.Failed(e.message ?: "Network error"))
        }
    }.flowOn(Dispatchers.IO)

    private fun quantOf(name: String): String {
        val upper = name.uppercase()
        return listOf("Q8_0", "Q6_K", "Q5_K_M", "Q4_K_M", "Q4_K_S", "IQ4_XS", "Q3_K_M", "Q2_K", "F16")
            .firstOrNull { upper.contains(it) } ?: "unknown"
    }
}
