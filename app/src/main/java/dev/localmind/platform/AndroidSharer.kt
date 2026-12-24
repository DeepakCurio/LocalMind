package dev.localmind.platform

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.localmind.data.files.FileStore
import dev.localmind.tools.filesystem.Sharer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Copies the file into our cache, then shares that copy.
 *
 * A SAF document URI is not readable by every receiving app, and handing an
 * unknown app permanent read access to the user's real file is worse than a
 * temporary copy that dies with the cache.
 */
class AndroidSharer(
    private val context: Context,
    private val files: FileStore,
) : Sharer {

    override suspend fun share(path: String, mimeType: String) = withContext(Dispatchers.IO) {
        val bytes = files.read(path, 8_000_000).bytes
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val target = File(dir, path.substringAfterLast('/'))
        target.writeBytes(bytes)

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", target)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, "Share ${target.name}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
