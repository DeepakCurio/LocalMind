package dev.localmind.agent

import dev.localmind.inference.Stats

/** Everything the chat screen needs to draw, in the order it happened. */
sealed interface AgentEvent {

    /** A new model round starts. The UI shows "step 3 of 8". */
    data class RoundStarted(val index: Int, val total: Int) : AgentEvent

    data class Token(val text: String) : AgentEvent

    data class Reasoning(val text: String) : AgentEvent

    /** The model asked for a tool; the card appears now, still pending. */
    data class ToolRequested(val name: String, val args: String) : AgentEvent

    /** A write or delete needs a tap. The loop is suspended until [Approver] answers. */
    data class ConfirmRequested(val call: ToolCall, val reason: String) : AgentEvent

    /** A diff is ready for review before it is written. */
    data class PreviewRequested(
        val call: ToolCall,
        val path: String,
        val preview: String,
    ) : AgentEvent

    data class ToolFinished(
        val name: String,
        val ok: Boolean,
        val summary: String,
        val durationMs: Long,
        val undoable: Boolean = false,
    ) : AgentEvent

    /** The first answer was a refusal; the UI should clear and start again. */
    data class Retrying(val reason: String) : AgentEvent

    data class Answer(val text: String, val stats: Stats) : AgentEvent

    data class Failure(val message: String) : AgentEvent
}

/** Answers the two questions the loop cannot answer for itself. */
interface Approver {
    suspend fun confirm(call: ToolCall, reason: String): Boolean
    suspend fun approvePreview(call: ToolCall, preview: String): Boolean
}

/** Approver for headless runs (tests, benchmark screen): refuses everything. */
object DenyAllApprover : Approver {
    override suspend fun confirm(call: ToolCall, reason: String) = false
    override suspend fun approvePreview(call: ToolCall, preview: String) = false
}
