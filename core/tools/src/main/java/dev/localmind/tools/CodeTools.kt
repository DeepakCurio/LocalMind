package dev.localmind.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.localmind.data.files.FileStore
import dev.localmind.data.files.PathGuard
import dev.localmind.data.files.UndoStore
import dev.localmind.inference.ToolSpec
import kotlinx.serialization.json.JsonObject

/** A tool that can show what it would do before doing it. */
interface Previewable {
    suspend fun preview(args: JsonObject): String
}

/**
 * One file, one diff. Not a project-wide refactor: a 4B model that is asked for
 * a 400-line rewrite will produce something plausible and wrong.
 */
class CodeApplyTool(
    private val files: FileStore,
    private val undo: UndoStore,
) : Tool, Previewable {

    override val tier = Tier.PREVIEW
    override val spec = ToolSpec(
        name = "code_apply",
        description = "Apply a unified diff to one file inside the approved folder. The user sees the diff before it is written.",
        schemaJson = Schema.obj(
            "path" to Schema.str("File path relative to the approved root"),
            "diff" to Schema.str("Unified diff with @@ headers, context lines starting with a space, removals with -, additions with +"),
            required = listOf("path", "diff"),
        ),
    )

    override suspend fun preview(args: JsonObject): String {
        val path = Args.requiredString(args, "path")
        val diff = Args.requiredString(args, "diff")
        val original = String(files.read(path, 2_000_000).bytes, Charsets.UTF_8)
        return when (val result = DiffApplier.apply(original, diff)) {
            is DiffApplier.Result.Applied -> buildString {
                appendLine("${PathGuard.displayName(path)}: +${result.added} -${result.removed}")
                appendLine()
                append(diff)
            }
            is DiffApplier.Result.Failed -> "Cannot apply: ${result.reason}"
        }
    }

    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        val diff = Args.requiredString(args, "diff")
        val originalBytes = files.read(path, 2_000_000).bytes
        val original = String(originalBytes, Charsets.UTF_8)

        return when (val result = DiffApplier.apply(original, diff)) {
            is DiffApplier.Result.Failed -> ToolResult.error(result.reason)
            is DiffApplier.Result.Applied -> {
                files.write(path, result.text.toByteArray(Charsets.UTF_8))
                undo.record(path, originalBytes)
                ToolResult(
                    ok = true,
                    summary = "${PathGuard.displayName(path)}: +${result.added} -${result.removed}",
                    content = "Applied to $path: ${result.added} lines added, ${result.removed} removed.",
                )
            }
        }
    }
}

/**
 * Runs a shell script through Termux. Optional, and confirmed every time: the
 * app itself never executes anything.
 */
class CodeRunTool(private val context: Context) : Tool {

    override val tier = Tier.CONFIRM
    override val spec = ToolSpec(
        name = "code_run",
        description = "Send a shell command to Termux. Requires Termux with RUN_COMMAND permission. The user confirms every run.",
        schemaJson = Schema.obj(
            "cmd" to Schema.str("Shell command to run inside Termux"),
            required = listOf("cmd"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val cmd = Args.requiredString(args, "cmd")
        val intent = Intent().apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            action = "com.termux.RUN_COMMAND"
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", cmd))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        return try {
            context.startService(intent)
            ToolResult(
                ok = true,
                summary = "Sent to Termux: ${cmd.take(40)}",
                content = "The command was handed to Termux in the background. Output is in Termux, not here.",
            )
        } catch (e: Exception) {
            ToolResult.error(
                "Termux is not installed or does not allow RUN_COMMAND. " +
                    "Install Termux and enable its run-command permission, then try again.",
            )
        }
    }
}
