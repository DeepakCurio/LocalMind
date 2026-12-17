package dev.localmind.tools.git

import dev.localmind.data.files.FileStore
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Args
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import kotlinx.serialization.json.JsonObject

class GitStatusTool(private val git: GitRepository) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "git_status",
        description = "Show the branch, HEAD commit and which files are added, modified or deleted.",
        schemaJson = Schema.obj(),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val status = git.status()
        if (!status.available) {
            return ToolResult(
                ok = false,
                summary = "Not a Git repository",
                content = status.degraded ?: "No .git folder found.",
                code = ErrorCode.NOT_FOUND,
            )
        }
        val body = buildString {
            val head = status.head
            if (head != null) {
                appendLine("Branch: ${head.branch ?: "(detached)"}")
                appendLine("HEAD: ${head.sha.take(10)}")
            }
            if (status.degraded != null) appendLine("Note: ${status.degraded}")
            if (status.clean) {
                appendLine("Working tree clean.")
            } else {
                if (status.added.isNotEmpty()) appendLine("Added:\n" + status.added.joinToString("\n") { "  $it" })
                if (status.modified.isNotEmpty()) appendLine("Modified:\n" + status.modified.joinToString("\n") { "  $it" })
                if (status.deleted.isNotEmpty()) appendLine("Deleted:\n" + status.deleted.joinToString("\n") { "  $it" })
            }
        }
        return ToolResult(
            ok = true,
            summary = if (status.clean) "Clean" else "${status.changeCount} changed files",
            content = body,
        )
    }
}

class GitDiffTool(private val git: GitRepository, private val files: FileStore) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "git_diff",
        description = "Show the diff of one file against HEAD.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File relative to the workspace root"),
            required = listOf("path"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        val tree = when (val result = git.headTree()) {
            is GitRepository.ReadResult.Ok -> result.value
            is GitRepository.ReadResult.Missing -> return ToolResult.error(result.reason, ErrorCode.UNAVAILABLE)
        }
        val headSha = tree[path]
            ?: return ToolResult.error("$path is not tracked in HEAD", ErrorCode.NOT_FOUND)
        val headBlob = git.blob(headSha)
            ?: return ToolResult.error("Blob for $path is not a loose object", ErrorCode.UNAVAILABLE)
        val working = runCatching { files.read(path, 2_000_000).bytes }.getOrNull()
            ?: return ToolResult.error("$path is not in the working tree", ErrorCode.NOT_FOUND)

        val diff = LineDiff.diff(
            oldText = String(headBlob, Charsets.UTF_8),
            newText = String(working, Charsets.UTF_8),
            oldLabel = "HEAD:$path",
            newLabel = path,
        )
        return ToolResult(
            ok = true,
            summary = "$path +${diff.added} -${diff.removed}",
            content = diff.unified,
        )
    }
}

class GitLogTool(private val git: GitRepository) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "git_log",
        description = "Recent commits: sha, author and message.",
        schemaJson = Schema.obj(
            "limit" to Schema.int("How many commits", 8, minimum = 1, maximum = 30),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val limit = Args.int(args, "limit", 8).coerceIn(1, 30)
        return when (val result = git.log(limit)) {
            is GitRepository.ReadResult.Missing ->
                ToolResult.error(result.reason, ErrorCode.UNAVAILABLE)

            is GitRepository.ReadResult.Ok -> ToolResult(
                ok = true,
                summary = "${result.value.size} commits",
                content = result.value.joinToString("\n\n") { commit ->
                    "${commit.sha.take(8)}  ${commit.author}\n  ${commit.message.lineSequence().firstOrNull().orEmpty()}"
                },
            )
        }
    }
}
