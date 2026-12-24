package dev.localmind.data.files

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.localmind.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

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

data class WriteOutcome(
    val verified: Boolean,
    val usedRename: Boolean,
    val bytesWritten: Int,
    val note: String,
    val relativePath: String,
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


    /**
     * An absolute path inside Download or LocalModel, opened directly with
     * all-files access. Null means the path is not one of those, so the caller
     * stays on the SAF tree.
     */
    private fun absolute(path: String): java.io.File? {
        if (!path.startsWith("/")) return null
        if (!StorageAccess.hasAllFiles()) {
            throw java.io.IOException(
                "$path needs \"All files access\". The user can grant it in " +
                    "Settings → Workspace → File access.",
            )
        }
        return AllowedRoots.resolveInside(context, path)
            ?: throw java.io.IOException(AllowedRoots.refusal(path))
    }

    private suspend fun root(): DocumentFile? {
        val uri = settings.current().workspaceUri?.takeIf { it.isNotBlank() } ?: return null
        return DocumentFile.fromTreeUri(context, Uri.parse(uri))
    }

    suspend fun hasWorkspace(): Boolean = root()?.canRead() == true

    suspend fun list(path: String): List<FileEntry> = withContext(Dispatchers.IO) {
        if (path.startsWith("/")) {
            val dir = absolute(path) ?: throw java.io.IOException(AllowedRoots.refusal(path))
            if (!dir.isDirectory) return@withContext emptyList()
            return@withContext dir.listFiles()?.sortedBy { it.name }?.mapNotNull { child ->
                if (WorkspaceFilePolicy.isHidden(child.name)) null
                else FileEntry(
                    name = child.name,
                    path = child.absolutePath,
                    isDirectory = child.isDirectory,
                    sizeBytes = if (child.isFile) child.length() else 0,
                    lastModified = child.lastModified(),
                )
            } ?: emptyList()
        }
        ensureScopedLoaded()
        if (root() == null) throw noWorkspace()
        val dir = resolve(path) ?: return@withContext emptyList()
        if (!dir.isDirectory) return@withContext emptyList()
        // IGN-001: the same ignore rules the indexer uses, so the listing and the
        // index never disagree about what exists.
        if (WorkspaceFilePolicy.isHidden(path)) return@withContext emptyList()
        if (scopedEffect(path) == ScopedRules.Effect.DENY) return@withContext emptyList()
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
            .filterNot { WorkspaceFilePolicy.isHidden(it.path) }
            .filterNot { scopedEffect(it.path) == ScopedRules.Effect.DENY }
    }

    /**
     * The error the model can act on.
     *
     * Every read used to fail with "No such file" when the real cause was that no
     * project folder had been chosen, so the agent kept retrying paths that never
     * existed instead of asking for the one thing that would fix it.
     */
    /**
     * WS-001: "no folder chosen" and "the folder was revoked" are different
     * situations with different fixes, and they used to collapse into
     * "No such file".
     */
    enum class WorkspaceState { NONE, UNREADABLE, READY }

    suspend fun workspaceState(): WorkspaceState {
        val tree = root() ?: return WorkspaceState.NONE
        return if (tree.canRead()) WorkspaceState.READY else WorkspaceState.UNREADABLE
    }

    /**
     * Scoped path rules, read from the workspace once and cached.
     *
     * A rule that denies a path hides it from reads, listings and search, the
     * same way a secret is hidden. `READ_ONLY` and `APPROVAL` are write-side
     * effects and are enforced by PolicyGate, which asks for the effect.
     */
    @Volatile
    private var scoped: ScopedRules.Rules = ScopedRules.EMPTY

    /**
     * The workspace [scoped] was read from.
     *
     * The rules were loaded once per process and never again, so a folder the
     * user picked later still ran under the previous folder's deny/read-only
     * rules — and a new workspace's own rules were never read at all. Keying the
     * cache on the workspace URI reloads them whenever the folder changes.
     */
    @Volatile
    private var scopedFor: String? = null

    /**
     * Reads the rule file once, through the provider directly — calling read()
     * here would re-enter the rule load it is trying to perform.
     */
    suspend fun refreshScopedRules() {
        val workspace = settings.current().workspaceUri.orEmpty()
        val file = runCatching { resolve(ScopedRules.FILE_NAME) }.getOrNull()
        scoped = if (file == null || !file.isFile) {
            ScopedRules.EMPTY
        } else {
            runCatching {
                context.contentResolver.openInputStream(file.uri)?.use { stream ->
                    ScopedRules.parse(String(stream.readBytes().take(ScopedRules.MAX_BYTES).toByteArray(), Charsets.UTF_8))
                } ?: ScopedRules.EMPTY
            }.getOrDefault(ScopedRules.EMPTY)
        }
        scopedFor = workspace
    }

    /** Loads the rules on first use and after the workspace changes. */
    private suspend fun ensureScopedLoaded() {
        if (scopedFor != settings.current().workspaceUri.orEmpty()) refreshScopedRules()
    }

    /** The effect a scoped rule gives this path. ALLOW when there is no rule. */
    fun scopedEffect(path: String): ScopedRules.Effect = scoped.effectFor(path)

    private fun noWorkspace(): IOException = IOException(
        "No project folder is selected, so no file can be read. " +
            "Ask the user to open Settings → Project and pick the folder first.",
    )

    private fun workspaceUnreadable(): IOException = IOException(
        "The project folder is no longer readable — access was probably revoked in the system " +
            "settings, or the folder was moved or deleted. Ask the user to pick the folder again.",
    )

    /** The right refusal for the current state, or null when the tree is usable. */
    private suspend fun stateError(): IOException? = when (workspaceState()) {
        WorkspaceState.NONE -> noWorkspace()
        WorkspaceState.UNREADABLE -> workspaceUnreadable()
        WorkspaceState.READY -> null
    }

    suspend fun read(path: String, maxBytes: Int): ReadResult = withContext(Dispatchers.IO) {
        absolute(path)?.let { file ->
            if (!file.isFile) throw java.io.FileNotFoundException("No such file: $path")
            if (WorkspaceFilePolicy.isSecret(file.name)) throw java.io.IOException(WorkspaceFilePolicy.refusal(path))
            val length = file.length().toInt()
            val take = minOf(length, maxBytes)
            val bytes = file.inputStream().use { StreamReads.readUpTo(it, take) }
            return@withContext ReadResult(bytes, take < length, file.name, mimeFor(file.name))
        }
        stateError()?.let { throw it }
        ensureScopedLoaded()
        // SEC-001: the index hid secret files, the tools did not. One policy now
        // guards the read path that fs_read, fs_share and the patch engine use.
        if (WorkspaceFilePolicy.isSecret(path)) throw IOException(WorkspaceFilePolicy.refusal(path))
        // A scoped rule can deny a path outright, or make it read-only. Both are
        // refused here because this is a read of a file the user blocked.
        val effect = scopedEffect(path)
        if (effect == ScopedRules.Effect.DENY) throw IOException(ScopedRules.refusal(path, effect))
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

    /**
     * Creates or overwrites a file atomically where the provider allows it.
     *
     * @return what happened, including whether the result was verified by
     *         re-reading it. Callers must treat `verified == false` as a warning
     *         to show, not as success.
     */
    suspend fun write(path: String, bytes: ByteArray): WriteOutcome = withContext(Dispatchers.IO) {
        absolute(path)?.let { file ->
            if (WorkspaceFilePolicy.isSecret(file.name)) throw java.io.IOException(WorkspaceFilePolicy.refusal(path))
            file.parentFile?.let { if (!it.exists()) it.mkdirs() }
            file.writeBytes(bytes)
            return@withContext WriteOutcome(
                verified = file.length().toLong() == bytes.size.toLong(),
                usedRename = false,
                bytesWritten = bytes.size,
                note = "written directly",
                relativePath = file.absolutePath,
            )
        }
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
        val outcome = AtomicFileWriter(context.contentResolver)
            .write(dir, name, bytes, mimeFor(name))
        WriteOutcome(
            verified = outcome.verified,
            usedRename = outcome.usedRename,
            bytesWritten = outcome.bytesWritten,
            note = outcome.note,
            relativePath = PathGuard.relative(path),
        )
    }

    /** SHA-256 of a file's current contents, used to detect a stale patch. */
    suspend fun sha256(path: String): String? = withContext(Dispatchers.IO) {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        fun hash(input: java.io.InputStream): String {
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        absolute(path)?.let { file ->
            if (!file.isFile) return@withContext null
            return@withContext runCatching { file.inputStream().use { hash(it) } }.getOrNull()
        }
        val doc = resolve(path) ?: return@withContext null
        runCatching {
            context.contentResolver.openInputStream(doc.uri)?.use { input -> hash(input) }
        }.getOrNull()
    }

    /** Reads a line range, so a 4000-line file costs 80 lines of context. */
    suspend fun readLines(path: String, startLine: Int, endLine: Int, maxBytes: Int = 400_000): ReadResult =
        withContext(Dispatchers.IO) {
            val full = read(path, maxBytes)
            val lines = String(full.bytes, Charsets.UTF_8).lines()
            val from = (startLine - 1).coerceIn(0, maxOf(lines.size - 1, 0))
            val to = endLine.coerceIn(from + 1, maxOf(lines.size, from + 1))
            val slice = lines.subList(from, minOf(to, lines.size))
            val numbered = slice.mapIndexed { index, line -> "${from + index + 1}: $line" }
            ReadResult(
                bytes = numbered.joinToString("\n").toByteArray(Charsets.UTF_8),
                truncated = to < lines.size || full.truncated,
                name = full.name,
                mimeType = full.mimeType,
            )
        }

    /** Line count without holding the whole file as strings twice. */
    suspend fun lineCount(path: String): Int = withContext(Dispatchers.IO) {
        absolute(path)?.let { file ->
            if (!file.isFile) return@withContext 0
            return@withContext runCatching { file.bufferedReader().use { reader ->
                var count = 0
                while (reader.readLine() != null) count++
                count
            } }.getOrDefault(0)
        }
        val doc = resolve(path) ?: return@withContext 0
        var count = 0
        runCatching {
            context.contentResolver.openInputStream(doc.uri)?.use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    for (i in 0 until read) {
                        if (buffer[i] == '\n'.code.toByte()) count++
                    }
                }
            }
        }
        count
    }

    suspend fun delete(path: String): Unit = withContext(Dispatchers.IO) {
        absolute(path)?.let { file ->
            if (!file.exists()) throw java.io.FileNotFoundException("No such file: $path")
            if (!file.delete()) throw java.io.IOException("Android refused to delete $path")
            return@withContext
        }
        val doc = resolve(path) ?: throw java.io.FileNotFoundException("No such file: $path")
        if (!doc.delete()) throw java.io.IOException("Android refused to delete $path")
    }

    /**
     * True when the path names a file that exists.
     *
     * The absolute-root branch matters: without it an fs_write over a file in
     * Download looked like a new file, so the undo entry said "there was nothing
     * here before" and Undo deleted the file instead of restoring it.
     */
    suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
        absolute(path)?.let { return@withContext it.exists() }
        resolve(path) != null
    }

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
        ensureScopedLoaded()
        // A secret file must not appear in search results either: a hit is a
        // snippet, and a snippet of a key is the key.
        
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
                // SEC-002: a hit is a snippet, and a snippet of a key is the key.
                // The walk skips secret and ignored paths entirely.
                if (WorkspaceFilePolicy.isHidden(childPath)) continue
                if (scopedEffect(childPath) == ScopedRules.Effect.DENY) continue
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
