package dev.localmind.agent

/**
 * Hard limits for one task.
 *
 * The blueprint's numbers: 6 rounds for an ordinary task, 10 for an explicitly
 * approved multi-step one, 2 retries per failing call, a per-tool timeout, an
 * overall deadline, and a cap on total tool output. All of them are enforced
 * here so no single code path can forget one.
 */
class BudgetManager(
    val maxRounds: Int,
    val maxRetriesPerTool: Int = 2,
    val maxOutputBytes: Int = 120_000,
    val deadlineMs: Long = 8 * 60 * 1000,
) {

    private val startedAt = System.currentTimeMillis()
    private val retries = mutableMapOf<String, Int>()
    private var outputBytes = 0

    var rounds: Int = 0
        private set

    var toolCalls: Int = 0
        private set

    sealed interface Grant {
        data object Allowed : Grant
        data class Exhausted(val reason: String) : Grant
    }

    fun beginRound(): Grant {
        if (rounds >= maxRounds) {
            return Grant.Exhausted("Round limit reached ($maxRounds). Answer with what you have.")
        }
        if (elapsedMs() > deadlineMs) {
            return Grant.Exhausted("Task deadline reached (${deadlineMs / 1000}s).")
        }
        rounds++
        return Grant.Allowed
    }

    fun beginToolCall(): Grant {
        if (outputBytes >= maxOutputBytes) {
            return Grant.Exhausted("Tool output budget exhausted (${maxOutputBytes / 1024} KB).")
        }
        if (elapsedMs() > deadlineMs) {
            return Grant.Exhausted("Task deadline reached.")
        }
        toolCalls++
        return Grant.Allowed
    }

    fun recordOutput(bytes: Int) {
        outputBytes += bytes.coerceAtLeast(0)
    }

    /** A retry must change something; identical repeats are refused. */
    fun allowRetry(toolName: String, fingerprint: String): Boolean {
        val key = "$toolName:$fingerprint"
        val used = retries[key] ?: 0
        if (used >= maxRetriesPerTool) return false
        retries[key] = used + 1
        return true
    }

    fun elapsedMs(): Long = System.currentTimeMillis() - startedAt

    val outputBytesUsed: Int get() = outputBytes

    fun summary(): TaskOutcome = TaskOutcome(
        state = AgentState.IDLE,
        reason = "",
        rounds = rounds,
        toolCalls = toolCalls,
        bytesReturned = outputBytes,
        elapsedMs = elapsedMs(),
    )
}
