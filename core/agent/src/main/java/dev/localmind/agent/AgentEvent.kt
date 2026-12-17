package dev.localmind.agent

import dev.localmind.inference.Stats
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Tier

/** Everything the chat and task UI needs to draw, in order. */
sealed interface AgentEvent {

    data class StateChanged(val state: AgentState, val detail: String = "") : AgentEvent

    data class PlanReady(val plan: TaskPlanner.Plan) : AgentEvent

    data class RoundStarted(val index: Int, val total: Int) : AgentEvent

    data class Token(val text: String) : AgentEvent

    data class Reasoning(val text: String) : AgentEvent

    data class ToolRequested(val name: String, val args: String) : AgentEvent

    /** A write or a risky action needs a tap. The loop is suspended until [Approver] answers. */
    data class ConfirmRequested(val call: ToolCall, val reason: String, val risk: Tier) : AgentEvent

    /** A diff is ready for review. Nothing has been written. */
    data class PreviewRequested(
        val proposalId: String,
        val path: String,
        val preview: String,
    ) : AgentEvent

    data class ToolFinished(
        val name: String,
        val ok: Boolean,
        val summary: String,
        val durationMs: Long,
        val code: ErrorCode = ErrorCode.NONE,
    ) : AgentEvent

    /** The first answer was a refusal; the UI should clear and restart the bubble. */
    data class Retrying(val reason: String) : AgentEvent

    data class Answer(
        val text: String,
        val stats: Stats,
        val verification: String,
        val verified: Boolean,
    ) : AgentEvent

    data class Failure(val message: String, val state: AgentState) : AgentEvent

    data class Finished(val outcome: TaskOutcome) : AgentEvent
}

/** Answers the questions the loop cannot answer for itself. */
interface Approver {
    suspend fun confirm(call: ToolCall, reason: String, risk: Tier): Boolean
    suspend fun approvePatch(proposalId: String, path: String, preview: String): Boolean
}

/** Refuses everything: used by headless runs such as the benchmark screen. */
object DenyAllApprover : Approver {
    override suspend fun confirm(call: ToolCall, reason: String, risk: Tier) = false
    override suspend fun approvePatch(proposalId: String, path: String, preview: String) = false
}
