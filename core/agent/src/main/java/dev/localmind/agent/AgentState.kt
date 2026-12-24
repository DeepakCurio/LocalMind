package dev.localmind.agent

/**
 * The explicit task state machine from the blueprint.
 *
 * Every transition is emitted as an event, so the UI shows what the agent is
 * doing and a failed task ends in a named failure state rather than a generic
 * error string.
 */
enum class AgentState {
    IDLE,
    UNDERSTAND,
    INSPECT,
    PLAN,
    AWAIT_APPROVAL,
    EXECUTE,
    VERIFY,
    COMPLETE,

    // failure paths
    NEEDS_CLARIFICATION,
    BLOCKED_BY_PERMISSION,
    TOOL_ERROR,
    MODEL_ERROR,
    CANCELLED,
    BUDGET_EXCEEDED,
    ROLLBACK_REQUIRED,
    ;

    val isTerminal: Boolean
        get() = this in setOf(
            COMPLETE, NEEDS_CLARIFICATION, BLOCKED_BY_PERMISSION, TOOL_ERROR,
            MODEL_ERROR, CANCELLED, BUDGET_EXCEEDED, ROLLBACK_REQUIRED,
        )

    val isFailure: Boolean
        get() = this in setOf(
            NEEDS_CLARIFICATION, BLOCKED_BY_PERMISSION, TOOL_ERROR, MODEL_ERROR,
            CANCELLED, BUDGET_EXCEEDED, ROLLBACK_REQUIRED,
        )

    /** Allowed next states. Anything else is a bug, and is refused. */
    fun canMoveTo(next: AgentState): Boolean = when (this) {
        IDLE -> next == UNDERSTAND
        UNDERSTAND -> next == INSPECT || next == PLAN || next == NEEDS_CLARIFICATION
        INSPECT -> next == PLAN || next == NEEDS_CLARIFICATION || next == TOOL_ERROR
        PLAN -> next == AWAIT_APPROVAL || next == EXECUTE || next == COMPLETE ||
            next == BUDGET_EXCEEDED
        AWAIT_APPROVAL -> next == EXECUTE || next == CANCELLED || next == BLOCKED_BY_PERMISSION
        EXECUTE -> next == VERIFY || next == AWAIT_APPROVAL || next == TOOL_ERROR ||
            next == ROLLBACK_REQUIRED || next == CANCELLED || next == BUDGET_EXCEEDED
        VERIFY -> next == COMPLETE || next == EXECUTE || next == PLAN || next == TOOL_ERROR
        COMPLETE, NEEDS_CLARIFICATION, BLOCKED_BY_PERMISSION, TOOL_ERROR, MODEL_ERROR,
        CANCELLED, BUDGET_EXCEEDED, ROLLBACK_REQUIRED -> false
    }
}

/** Why a task ended the way it did. Shown in the task summary. */
data class TaskOutcome(
    val state: AgentState,
    val reason: String,
    val rounds: Int,
    val toolCalls: Int,
    val bytesReturned: Int,
    val elapsedMs: Long,
)
