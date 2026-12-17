package dev.localmind.agent

import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolUnavailableException

/** A tool call as the model emitted it, before anything has run. */
data class ToolCall(val name: String, val argumentsJson: String)

/**
 * Holds every tool the app offers and answers "do you have this?".
 *
 * Name matching is forgiving on purpose: models write `fs.read`, `fs-read` and
 * `fs_read` for the same thing, and rejecting the first two would burn a round
 * for no reason.
 */
class ToolRegistry(tools: List<Tool>) {

    private val byKey: Map<String, Tool> = tools.associateBy { normalize(it.spec.name) }

    val all: List<Tool> get() = byKey.values.toList()

    fun specs(): List<ToolSpec> = all.map { it.spec }

    fun known(name: String): Boolean = byKey.containsKey(normalize(name))

    fun find(name: String): Tool? = byKey[normalize(name)]

    fun tierOf(name: String): Tier = find(name)?.tier ?: Tier.BLOCKED

    companion object {
        fun normalize(name: String): String =
            name.trim().lowercase().replace('.', '_').replace('-', '_')
    }
}

/** Wraps a tool so a missing permission becomes a message instead of a crash. */
suspend fun Tool.runGuarded(args: kotlinx.serialization.json.JsonObject) =
    try {
        run(args)
    } catch (e: ToolUnavailableException) {
        dev.localmind.tools.ToolResult.error(e.message ?: "Tool unavailable")
    } catch (e: SecurityException) {
        dev.localmind.tools.ToolResult.error(e.message ?: "Blocked for safety")
    }
