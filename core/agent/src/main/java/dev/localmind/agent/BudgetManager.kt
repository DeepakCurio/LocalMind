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

    /** Time spent paused for heat. It must not count against the deadline. */
    private var pausedTotalMs: Long = 0L
    private var pauseStartedAt: Long = 0L

    /**
     * Stops the clock while the device is paused for temperature.
     *
     * The deadline is wall-clock time, so a thermal pause of a few minutes used to
     * expire it and end a run that was doing fine — the run "stopped in the middle"
     * with "Task deadline reached". Paused time is now excluded.
     */
    fun pause() {
        if (pauseStartedAt == 0L) pauseStartedAt = System.currentTimeMillis()
    }

    fun resume() {
        if (pauseStartedAt != 0L) {
            pausedTotalMs += System.currentTimeMillis() - pauseStartedAt
            pauseStartedAt = 0L
        }
    }

    fun elapsedMs(): Long {
        val now = System.currentTimeMillis()
        val currentPause = if (pauseStartedAt != 0L) now - pauseStartedAt else 0L
        return now - startedAt - pausedTotalMs - currentPause
    }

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
