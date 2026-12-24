package dev.localmind.tools.filesystem

import dev.localmind.data.files.FileStore
import dev.localmind.data.files.PathGuard
import dev.localmind.data.files.TrashStore
import dev.localmind.data.files.UndoStore
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Args
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import dev.localmind.tools.ToolUnavailableException
import dev.localmind.tools.text.TextExtract
import kotlinx.serialization.json.JsonObject

/** Opens the Android share sheet for a file the user approved. */
interface Sharer {
    suspend fun share(path: String, mimeType: String)
}

class FsListTool(private val files: FileStore) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "fs_list",
        description = "List a folder in the workspace. Returns name, type and size.",
        schemaJson = Schema.obj(
            "path" to Schema.str("Folder relative to the workspace root, empty for the root"),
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
            "$kind\t${entry.path}\t${entry.displaySize}"
        }
        return ToolResult(true, "${entries.size} items in ${path.ifBlank { "root" }}", listing)
    }
}

class FsReadTool(
    private val files: FileStore,
    private val extract: TextExtract,
) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "fs_read",
        description = "Read a file or a line range of it. Use start_line/end_line for large files.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the workspace root"),
            "start_line" to Schema.int("First line to return, 1-based", minimum = 1),
            "end_line" to Schema.int("Last line to return", minimum = 1),
            "max_bytes" to Schema.int("Byte limit when reading the whole file", 120_000),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        val startLine = Args.int(args, "start_line", 0)
        val endLine = Args.int(args, "end_line", 0)
        val maxBytes = Args.int(args, "max_bytes", 120_000).coerceIn(2_000, 1_500_000)

        val result = if (startLine > 0 && endLine >= startLine) {
            files.readLines(path, startLine, endLine, maxBytes)
        } else {
            files.read(path, maxBytes)
        }

        val extraction = extract.extract(result.bytes, result.name, result.mimeType)
        if (extraction.kind == TextExtract.Kind.BINARY) {
            return ToolResult(
                ok = false,
                summary = extraction.note ?: "$path is binary",
                content = extraction.note ?: "$path cannot be read as text.",
                code = ErrorCode.UNAVAILABLE,
            )
        }
        if (extraction.text.isBlank()) {
            return ToolResult.error("$path has no extractable text", ErrorCode.NOT_FOUND)
        }

        val header = buildString {
            append("File: ${result.name}")
            val notes = listOfNotNull(extraction.note, if (result.truncated) "truncated" else null)
            if (notes.isNotEmpty()) append(" (${notes.joinToString(", ")})")
            appendLine()
            if (startLine > 0) appendLine("Lines $startLine-$endLine")
            appendLine("---")
        }
        return ToolResult(
            ok = true,
            summary = "${result.name}, ${extraction.text.lines().size} lines",
            content = header + extraction.text,
        )
    }
}

class FsWriteTool(
    private val files: FileStore,
    private val undo: UndoStore,
) : Tool {
    override val tier = Tier.APPROVAL_WRITE
    override val spec = ToolSpec(
        name = "fs_write",
        description = "Create or overwrite a whole file. Prefer patch_preview for editing existing files.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the workspace root"),
            "content" to Schema.str("Full file contents"),
            required = listOf("path", "content"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        val content = Args.requiredString(args, "content")
        PathGuard.relative(path)

        val existed = files.exists(path)
        val previous = if (existed) runCatching { files.read(path, 2_000_000).bytes }.getOrNull() else null
        val outcome = files.write(path, content.toByteArray(Charsets.UTF_8))
        undo.record(path, previous)

        val verb = if (existed) "Overwrote" else "Created"
        return ToolResult(
            ok = outcome.verified,
            summary = "$verb $path, ${outcome.bytesWritten} bytes" +
                if (outcome.verified) "" else " (unverified)",
            content = "$verb $path (${outcome.bytesWritten} bytes, ${outcome.note}). " +
                "The previous contents are kept for a 5 second undo.",
            code = if (outcome.verified) ErrorCode.NONE else ErrorCode.INTERNAL,
        )
    }
}

class FsDeleteTool(
    private val files: FileStore,
    private val trash: TrashStore,
) : Tool {
    override val tier = Tier.HIGH_RISK
    override val spec = ToolSpec(
        name = "fs_delete",
        description = "Move a file to LocalMind's trash. Recoverable for 30 days.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the workspace root"),
            required = listOf("path"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        // Validates the path (no "..") but keeps it as given: an absolute path
        // inside Download/LocalModel is a real target for FileStore, and turning
        // it into "storage/emulated/0/..." made it a relative path that does not
        // exist, so deleting there failed with a wrong "No such file".
        val relative = PathGuard.relative(path)
        if (relative.startsWith(".git/") || relative.contains("/.git/")) {
            return ToolResult.error("The .git folder is not deleted from here", ErrorCode.BLOCKED)
        }
        val bytes = files.read(path, 8_000_000).bytes
        val item = trash.put(PathGuard.displayName(path), path, bytes)
        files.delete(path)
        return ToolResult(
            ok = true,
            summary = "${item.name} moved to trash, ${bytes.size} bytes",
            content = "${item.name} is in the trash (id ${item.id.take(8)}), recoverable for 30 days.",
        )
    }
}

class FsShareTool(
    private val files: FileStore,
    private val sharer: Sharer,
) : Tool {
    override val tier = Tier.HIGH_RISK
    override val spec = ToolSpec(
        name = "fs_share",
        description = "Open the Android share sheet for a file so the user picks the destination.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the workspace root"),
            required = listOf("path"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        if (!files.exists(path)) return ToolResult.error("No such file: $path", ErrorCode.NOT_FOUND)
        sharer.share(path, mimeFor(path))
        return ToolResult(
            ok = true,
            summary = "Share sheet opened for ${PathGuard.displayName(path)}",
            content = "The share sheet is open. Nothing has been sent; the user chooses.",
        )
    }

    private fun mimeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "txt", "md", "csv", "kt", "java", "py", "js", "ts" -> "text/plain"
        else -> "application/octet-stream"
    }
}

class FsSearchTool(private val files: FileStore) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "fs_search",
        description = "Search file names and text contents in the workspace.",
        schemaJson = Schema.obj(
            "query" to Schema.str("Text to look for, case insensitive"),
            "root" to Schema.str("Folder to search, relative to the workspace root"),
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
        val listing = hits.take(60).joinToString("\n") { "${it.path}\t${it.displaySize}" }
        val note = if (capped) "\n(stopped at the scan limit; narrow the folder)" else ""
        return ToolResult(true, "${hits.size} matches for \"$query\"", listing + note)
    }
}

/** Generates a reviewable diff. Never writes. */
class PatchPreviewTool(
    private val engine: PatchEngine,
    private val proposals: ProposalStore,
) : Tool, dev.localmind.tools.Previewable {

    override val tier = Tier.PREVIEW
    override val spec = ToolSpec(
        name = "patch_preview",
        description = "Produce a unified diff for one file and show it to the user for approval. " +
            "Nothing is written until the user approves and patch_apply runs.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File to change, relative to the workspace root"),
            "diff" to Schema.str(
                "Unified diff with @@ headers: context lines start with a space, removals with -, additions with +",
            ),
            required = listOf("path", "diff"),
        ),
    )

    override suspend fun preview(args: JsonObject): String {
        val path = Args.requiredString(args, "path")
        val diff = Args.requiredString(args, "diff")
        return when (val result = engine.propose(path, diff)) {
            is PatchEngine.ProposalResult.Ready -> result.proposal.preview
            is PatchEngine.ProposalResult.Rejected -> "Cannot apply: ${result.reason}"
        }
    }

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        val diff = Args.requiredString(args, "diff")
        return when (val result = engine.propose(path, diff)) {
            is PatchEngine.ProposalResult.Rejected ->
                ToolResult.error(result.reason, result.code)

            is PatchEngine.ProposalResult.Ready -> {
                proposals.put(result.proposal)
                ToolResult(
                    ok = true,
                    summary = "${result.proposal.path} +${result.proposal.added} -${result.proposal.removed} (not applied)",
                    content = "Proposal ${result.proposal.id} for ${result.proposal.path}: " +
                        "+${result.proposal.added} -${result.proposal.removed}. " +
                        "Waiting for the user to approve it. Nothing has been written.",
                    preview = result.proposal.preview,
                    artifactId = result.proposal.id,
                )
            }
        }
    }
}

/**
 * Applies an approved proposal. Reachable only with a one-time approval token
 * that the UI issued for this exact proposal after showing the diff.
 */
class PatchApplyTool(
    private val engine: PatchEngine,
    private val proposals: ProposalStore,
    private val approval: dev.localmind.tools.ApprovalContext,
) : Tool {

    override val tier = Tier.APPROVAL_WRITE
    override val spec = ToolSpec(
        name = "patch_apply",
        description = "Apply a proposal created by patch_preview. Requires the user's approval.",
        schemaJson = Schema.obj(
            "proposal_id" to Schema.str("The id returned by patch_preview"),
            required = listOf("proposal_id"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val id = Args.requiredString(args, "proposal_id")
        val proposal = proposals.get(id)
            ?: return ToolResult.error("No proposal $id in this session", ErrorCode.NOT_FOUND)
        val approvalId = approval.current
            ?: return ToolResult.error(
                "This patch has no approval. Show it with patch_preview and let the user approve it.",
                ErrorCode.PERMISSION,
            )

        return when (val result = engine.apply(proposal, approvalId, engine.argsHashFor(id))) {
            is PatchEngine.ApplyResult.Applied -> {
                proposals.remove(id)
                ToolResult(
                    ok = true,
                    summary = "Applied ${result.path} +${result.added} -${result.removed}",
                    content = "Applied to ${result.path}: +${result.added} -${result.removed}, " +
                        "verified by re-reading the file.",
                )
            }

            is PatchEngine.ApplyResult.Rejected ->
                ToolResult.error(result.reason, result.code)
        }
    }
}

class UndoPatchTool(private val undo: UndoStore, private val files: FileStore) : Tool {
    override val tier = Tier.APPROVAL_WRITE
    override val spec = ToolSpec(
        name = "undo_patch",
        description = "Restore the previous contents of the last file the agent wrote.",
        schemaJson = Schema.obj(),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val entry = undo.pop()
            ?: return ToolResult.error("There is nothing to undo", ErrorCode.NOT_FOUND)
        val previous = entry.previous
        val restored = runCatching {
            if (previous == null) {
                files.delete(entry.path)
            } else {
                files.write(entry.path, previous)
            }
        }.isSuccess

        return if (restored) {
            ToolResult(true, "Restored ${entry.path}", "Restored the previous contents of ${entry.path}.")
        } else {
            ToolResult.error("Could not restore ${entry.path}", ErrorCode.INTERNAL)
        }
    }
}
