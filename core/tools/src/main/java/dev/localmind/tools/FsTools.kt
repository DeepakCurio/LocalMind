package dev.localmind.tools

import android.content.Context
import dev.localmind.data.audit.AuditRepository
import dev.localmind.data.files.FileStore
import dev.localmind.data.files.PathGuard
import dev.localmind.data.files.TrashStore
import dev.localmind.data.files.UndoStore
import dev.localmind.data.settings.SettingsRepository
import dev.localmind.inference.ToolSpec
import kotlinx.serialization.json.JsonObject

/** Opens the Android share sheet for a file the user approved. */
interface Sharer {
    suspend fun share(path: String, mimeType: String)
}

class FsListTool(private val files: FileStore) : Tool {
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "fs_list",
        description = "List a folder inside the user's approved folder. Returns name, size and type.",
        schemaJson = Schema.obj(
            "path" to Schema.str("Folder path relative to the approved root, e.g. \"Documents\" or \"\" for the root"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.string(args, "path", "") ?: ""
        val entries = files.list(path)
        if (entries.isEmpty()) {
            return ToolResult(true, "Empty folder: ${path.ifBlank { "root" }}", "The folder is empty.")
        }
        val listing = entries.joinToString("\n") { entry ->
            val kind = if (entry.isDirectory) "dir " else "file"
            "$kind  ${entry.name}  ${entry.displaySize}"
        }
        return ToolResult(true, "${entries.size} items in ${path.ifBlank { "root" }}", listing)
    }
}

class FsReadTool(
    private val files: FileStore,
    private val extract: TextExtract,
) : Tool {
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "fs_read",
        description = "Read a text or PDF file from the approved folder and return its contents as text.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the approved root"),
            "max_bytes" to Schema.int("Truncate after this many bytes", 200_000),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        val maxBytes = Args.int(args, "max_bytes", 200_000).coerceIn(1_000, 2_000_000)
        val result = files.read(path, maxBytes)
        val extraction = extract.extract(result.bytes, result.name, result.mimeType)

        if (extraction.kind == TextExtract.Kind.BINARY) {
            return ToolResult(
                ok = false,
                summary = extraction.note ?: "$path is binary",
                content = extraction.note ?: "$path cannot be read as text.",
            )
        }
        if (extraction.text.isBlank()) {
            return ToolResult(false, "$path has no extractable text", "No text found in $path.")
        }

        val notes = buildList {
            extraction.note?.let { add(it) }
            if (result.truncated) add("Read stopped at the byte limit.")
        }
        val header = buildString {
            append("File: ${result.name}")
            if (notes.isNotEmpty()) append(" (${notes.joinToString(" ")})")
            appendLine()
            appendLine("---")
        }
        return ToolResult(
            ok = true,
            summary = "${result.name}, ${result.bytes.size / 1024} KB" +
                if (extraction.kind == TextExtract.Kind.PDF) ", PDF" else "",
            content = header + extraction.text,
        )
    }
}

class FsWriteTool(
    private val files: FileStore,
    private val undo: UndoStore,
    private val settings: SettingsRepository,
) : Tool {
    override val tier = Tier.AUTO_WITH_UNDO
    override val spec = ToolSpec(
        name = "fs_write",
        description = "Create a file or overwrite an existing one inside the approved folder. " +
            "The previous contents are kept for a 5 second undo.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the approved root, e.g. \"notes/q3.md\""),
            "content" to Schema.str("Full text of the file"),
            "mode" to Schema.str("write overwrites, append adds to the end", listOf("write", "append")),
            required = listOf("path", "content"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        val content = Args.requiredString(args, "content")
        val mode = Args.string(args, "mode", "write") ?: "write"
        PathGuard.relative(path) // validates before any IO

        val existed = files.exists(path)
        val previous = if (existed) runCatching { files.read(path, 2_000_000).bytes }.getOrNull() else null
        val payload = if (mode == "append" && previous != null) {
            previous + content.toByteArray(Charsets.UTF_8)
        } else {
            content.toByteArray(Charsets.UTF_8)
        }

        files.write(path, payload)
        undo.record(path, previous)

        val verb = when {
            !existed -> "Created"
            mode == "append" -> "Appended to"
            else -> "Updated"
        }
        return ToolResult(
            ok = true,
            summary = "$verb $path, ${payload.size} bytes",
            content = "$verb $path (${payload.size} bytes). The user can undo this for 5 seconds.",
        )
    }
}

class FsDeleteTool(
    private val files: FileStore,
    private val trash: TrashStore,
) : Tool {
    override val tier = Tier.CONFIRM
    override val spec = ToolSpec(
        name = "fs_delete",
        description = "Move a file to LocalMind's trash. Recoverable for 30 days.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the approved root"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        val bytes = files.read(path, 8_000_000).bytes
        val name = PathGuard.displayName(path)
        val item = trash.put(name = name, originalPath = path, bytes = bytes)
        files.delete(path)
        return ToolResult(
            ok = true,
            summary = "$name moved to trash, ${bytes.size} bytes",
            content = "$name was moved to the trash (id ${item.id.take(8)}). It can be restored for 30 days.",
        )
    }
}

class FsShareTool(
    private val files: FileStore,
    private val sharer: Sharer,
) : Tool {
    override val tier = Tier.CONFIRM
    override val spec = ToolSpec(
        name = "fs_share",
        description = "Open the Android share sheet for a file so the user picks where it goes.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the approved root"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        if (!files.exists(path)) return ToolResult.error("No such file: $path")
        sharer.share(path, mimeFor(path))
        return ToolResult(true, "Share sheet opened for ${PathGuard.displayName(path)}", "The share sheet is open. Nothing has been sent yet — the user chooses.")
    }

    private fun mimeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "txt", "md", "csv" -> "text/plain"
        else -> "application/octet-stream"
    }
}

class FsSearchTool(private val files: FileStore) : Tool {
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "fs_search",
        description = "Search file names and text contents inside the approved folder.",
        schemaJson = Schema.obj(
            "query" to Schema.str("Text to look for, case insensitive"),
            "root" to Schema.str("Folder to search in, relative to the approved root. Empty means the root"),
            required = listOf("query"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val query = Args.requiredString(args, "query")
        val root = Args.string(args, "root", "") ?: ""
        val (hits, capped) = files.search(root, query)
        if (hits.isEmpty()) {
            return ToolResult(true, "No matches for \"$query\"", "No file name or content matched \"$query\".")
        }
        val listing = hits.take(40).joinToString("\n") { "${it.path}  (${it.displaySize})" }
        val note = if (capped) "\n(stopped at the file limit; narrow the folder to search further)" else ""
        return ToolResult(true, "${hits.size} matches for \"$query\"", listing + note)
    }
}
