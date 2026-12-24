package dev.localmind.agent

import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import dev.localmind.tools.ToolUnavailableException
import kotlinx.serialization.json.JsonObject

/** A tool call as the model emitted it. */
data class ToolCall(val name: String, val argumentsJson: String) {
    val fingerprint: String get() = "$name|${argumentsJson.trim()}"
}

/**
 * Every tool the app offers, plus a per-task scope.
 *
 * Name matching is forgiving (`fs.read`, `fs-read`, `fs_read` are one tool)
 * because burning a round on punctuation is a waste of a 2B model's budget.
 */
class ToolRegistry(tools: List<Tool>) {

    private val byKey: Map<String, Tool> = tools.associateBy { normalize(it.spec.name) }

    val all: List<Tool> get() = byKey.values.toList()

    fun specs(allowed: Set<String>? = null): List<ToolSpec> = all
        .filter { allowed == null || it.spec.name in allowed }
        .map { it.spec }

    fun known(name: String): Boolean = byKey.containsKey(normalize(name))

    fun find(name: String): Tool? = byKey[normalize(name)]

    fun tierOf(name: String): Tier = find(name)?.tier ?: Tier.BLOCKED

    fun names(): List<String> = all.map { it.spec.name }.sorted()

    companion object {
        fun normalize(name: String): String =
            name.trim().lowercase().replace('.', '_').replace('-', '_')
    }
}

/**
 * Runs a tool, turning expected failures into results.
 *
 * Nothing here catches CancellationException: cancellation must propagate so the
 * coroutine actually stops.
 */
suspend fun Tool.runGuarded(args: JsonObject): ToolResult = try {
    run(args)
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: ToolUnavailableException) {
    ToolResult.error(e.message ?: "Tool unavailable", dev.localmind.tools.ErrorCode.UNAVAILABLE)
} catch (e: SecurityException) {
    ToolResult.error(e.message ?: "Blocked for safety", dev.localmind.tools.ErrorCode.BLOCKED)
} catch (e: IllegalArgumentException) {
    ToolResult.error(e.message ?: "Bad arguments", dev.localmind.tools.ErrorCode.INVALID_ARGS)
} catch (e: Exception) {
    ToolResult.error(e.message ?: "Tool failed", dev.localmind.tools.ErrorCode.INTERNAL)
}
