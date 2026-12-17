package dev.localmind.tools

import dev.localmind.inference.ToolSpec
import kotlinx.serialization.json.JsonObject

/**
 * How much the policy gate should trust a tool.
 *
 * AUTO          runs immediately.
 * AUTO_WITH_UNDO runs immediately but leaves an undo entry.
 * PREVIEW       shows a diff and waits for a tap before running.
 * CONFIRM       asks the user every time.
 * BLOCKED       never runs. Reserved for the three things the blueprint says
 *               must be impossible at code level: payments, OTP and passwords.
 */
enum class Tier { AUTO, AUTO_WITH_UNDO, PREVIEW, CONFIRM, BLOCKED }

data class ToolResult(
    val ok: Boolean,
    /** One line for the timeline card. */
    val summary: String,
    /** Full text handed back to the model. Wrapped as untrusted by the loop. */
    val content: String,
    /** Set when a preview was produced but not applied. */
    val preview: String? = null,
) {
    companion object {
        fun error(message: String) = ToolResult(false, message, "Error: $message")
    }
}

interface Tool {
    val spec: ToolSpec
    val tier: Tier
    suspend fun run(args: JsonObject): ToolResult
}

/** Thrown by a tool when the user has not granted something it needs. */
class ToolUnavailableException(message: String) : IllegalStateException(message)
