package dev.localmind.data.files

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.localmind.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class FileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
) {
    val displaySize: String
        get() = when {
            isDirectory -> "folder"
            sizeBytes < 1024 -> "$sizeBytes B"
            sizeBytes < 1024 * 1024 -> "${sizeBytes / 1024} KB"
            else -> String.format("%.1f MB", sizeBytes / 1024.0 / 1024.0)
        }
}

data class ReadResult(
    val bytes: ByteArray,
    val truncated: Boolean,
    val name: String,
    val mimeType: String?,
)

/**
 * All file access goes through here, and all of it is inside the single folder
 * tree the user picked with ACTION_OPEN_DOCUMENT_TREE.
 *
 * Why SAF and not MANAGE_EXTERNAL_STORAGE: the Play policy grants all-files
 * access only to apps whose core purpose is file management, which this is not.
 * A persisted tree grant gives the same read/write power over one folder with
 * no declaration to defend.
 */
class FileStore(
    private val context: Context,
    private val settings: SettingsRepository,
) {

    private suspend fun root(): DocumentFile? {
        val uri = settings.current().workspaceUri?.takeIf { it.isNotBlank() } ?: return null
        return DocumentFile.fromTreeUri(context, Uri.parse(uri))
    }

    suspend fun hasWorkspace(): Boolean = root()?.canRead() == true

    suspend fun list(path: String): List<FileEntry> = withContext(Dispatchers.IO) {
        val dir = resolve(path) ?: return@withContext emptyList()
        if (!dir.isDirectory) return@withContext emptyList()
        val base = PathGuard.relative(path)
        dir.listFiles()
            .sortedWith(compareByDescending<DocumentFile> { it.isDirectory }.thenBy { it.name?.lowercase() })
            .map { child ->
                val name = child.name ?: "(unnamed)"
                FileEntry(
                    name = name,
                    path = if (base.isEmpty()) name else "$base/$name",
                    isDirectory = child.isDirectory,
                    sizeBytes = if (child.isDirectory) 0 else child.length(),
                    lastModified = child.lastModified(),
                )
            }
    }

    suspend fun read(path: String, maxBytes: Int): ReadResult = withContext(Dispatchers.IO) {
        val doc = resolve(path) ?: throw java.io.FileNotFoundException("No such file: $path")
        if (doc.isDirectory) throw java.io.IOException("$path is a folder, not a file")
        val declared = doc.length()
        val stream = context.contentResolver.openInputStream(doc.uri)
            ?: throw java.io.IOException("Could not open $path")
        val bytes = stream.use { input ->
            if (declared in 1..maxBytes.toLong()) {
                input.readBytes()
            } else {
                val buffer = ByteArray(maxBytes)
                var total = 0
                while (total < maxBytes) {
                    val read = input.read(buffer, total, maxBytes - total)
                    if (read <= 0) break
                    total += read
                }
                buffer.copyOf(total)
            }
        }
        ReadResult(
            bytes = bytes,
            truncated = declared > maxBytes || (declared <= 0 && bytes.size == maxBytes),
            name = doc.name ?: PathGuard.displayName(path),
            mimeType = doc.type ?: context.contentResolver.getType(doc.uri),
        )
    }

    /** Creates or overwrites a file. Parent folders are created as needed. */
    suspend fun write(path: String, bytes: ByteArray): Unit = withContext(Dispatchers.IO) {
        val segments = PathGuard.segments(path)
        if (segments.isEmpty()) throw java.io.IOException("A file name is required")
        var dir = root() ?: throw java.io.IOException("No folder has been approved yet")

        for (segment in segments.dropLast(1)) {
            val existing = dir.findFile(segment)
            dir = when {
                existing == null -> dir.createDirectory(segment)
                    ?: throw java.io.IOException("Could not create folder $segment")
                existing.isDirectory -> existing
                else -> throw java.io.IOException("$segment is a file, not a folder")
            }
        }

        val name = segments.last()
        val existing = dir.findFile(name)
        val target = when {
            existing == null -> dir.createFile(mimeFor(name), name)
                ?: throw java.io.IOException("Could not create $name")
            existing.isDirectory -> throw java.io.IOException("$name is a folder")
            else -> existing
        }

        context.contentResolver.openOutputStream(target.uri, "wt")?.use { output ->
            output.write(bytes)
            output.flush()
        } ?: throw java.io.IOException("Could not write $name")
    }

    suspend fun delete(path: String): Unit = withContext(Dispatchers.IO) {
        val doc = resolve(path) ?: throw java.io.FileNotFoundException("No such file: $path")
        if (!doc.delete()) throw java.io.IOException("Android refused to delete $path")
    }

    suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) { resolve(path) != null }

    suspend fun resolve(path: String): DocumentFile? = withContext(Dispatchers.IO) {
        val segments = runCatching { PathGuard.segments(path) }.getOrNull() ?: return@withContext null
        var current = root() ?: return@withContext null
        if (!current.canRead()) return@withContext null
        for (segment in segments) {
            current = current.findFile(segment) ?: return@withContext null
        }
        current
    }

    /**
     * Name and content search. Walks at most [maxFiles] entries so a 5000-file
     * folder cannot stall the UI; the tool reports when it hit the cap.
     */
    suspend fun search(
        root: String,
        query: String,
        maxFiles: Int = 400,
        maxContentBytes: Int = 200_000,
    ): Pair<List<FileEntry>, Boolean> = withContext(Dispatchers.IO) {
        val needle = query.lowercase()
        val hits = mutableListOf<FileEntry>()
        var visited = 0
        var capped = false

        val start = resolve(root) ?: return@withContext emptyList<FileEntry>() to false
        val basePath = PathGuard.relative(root)

        suspend fun walk(dir: DocumentFile, prefix: String, depth: Int) {
            if (depth > 6 || capped) return
            for (child in dir.listFiles()) {
                if (visited >= maxFiles) {
                    capped = true
                    return
                }
                visited++
                val name = child.name ?: continue
                val childPath = if (prefix.isEmpty()) name else "$prefix/$name"
                if (name.lowercase().contains(needle)) {
                    hits += FileEntry(name, childPath, child.isDirectory, child.length(), child.lastModified())
                }
                if (child.isDirectory) {
                    walk(child, childPath, depth + 1)
                } else if (!child.isDirectory && child.length() in 1..maxContentBytes.toLong()) {
                    val text = runCatching {
                        context.contentResolver.openInputStream(child.uri)?.use { stream ->
                            String(stream.readBytes(), Charsets.UTF_8)
                        }
                    }.getOrNull()
                    if (text != null && text.lowercase().contains(needle) && hits.none { it.path == childPath }) {
                        hits += FileEntry(name, childPath, false, child.length(), child.lastModified())
                    }
                }
            }
        }

        walk(start, basePath, 0)
        hits to capped
    }

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "txt", "md", "log", "csv", "json", "kt", "java", "py", "js", "ts", "html", "css", "xml", "yml", "yaml" -> "text/plain"
        "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }
}
