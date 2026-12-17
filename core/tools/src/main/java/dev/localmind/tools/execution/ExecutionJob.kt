package dev.localmind.tools.execution

/** What kind of work a job is, which decides its policy and its default command. */
enum class TaskKind { BUILD, TEST, LINT, CUSTOM }

enum class JobState {
    QUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    TIMED_OUT,
    CANCELLED,

    /** No backend could run it. Never reported as success. */
    UNAVAILABLE,

    /** The process died before a result arrived; state is unknown. */
    UNKNOWN,
}

/**
 * One execution request. [command] is a list, never a shell string: the agent
 * cannot smuggle a pipe or a second command into an argument.
 */
data class ExecutionJob(
    val id: String,
    val kind: TaskKind,
    val command: List<String>,
    val workingDirectory: String,
    val timeoutMs: Long,
    val requestedAt: Long,
)

/**
 * What actually happened. `exitCode == null` means we never got one — which is
 * why [state] exists separately: an agent must not read "no output" as "passed".
 */
data class ExecutionResult(
    val jobId: String,
    val state: JobState,
    val exitCode: Int?,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
    val cancelled: Boolean,
    val backend: String,
    val durationMs: Long,
    /** Echo of the command, so a stored result is readable on its own. */
    val command: List<String> = emptyList(),
    /**
     * True only when the work actually stopped. A Termux job cannot be killed
     * by this app, so a cancelled Termux job reports false and says so.
     */
    val terminated: Boolean = false,
) {
    val passed: Boolean get() = state == JobState.SUCCEEDED && exitCode == 0

    /** One line the orchestrator can put in a tool result without lying. */
    val summary: String
        get() = when (state) {
            JobState.SUCCEEDED -> "exit 0"
            JobState.FAILED -> "exit ${exitCode ?: "unknown"}"
            JobState.TIMED_OUT -> "timed out"
            JobState.CANCELLED -> if (terminated) "cancelled" else "cancelled (process may still run)"
            JobState.UNKNOWN -> "unknown (app restarted)"
            JobState.UNAVAILABLE -> "no execution backend"
            JobState.QUEUED, JobState.RUNNING -> "still running"
        }

    fun forModel(maxBytes: Int = 6000): String = buildString {
        appendLine("Command: ${'$'} ${commandLine()}")
        appendLine("Backend: $backend")
        appendLine("State: $state (${summary})")
        appendLine("Exit code: ${exitCode ?: "not received"}")
        if (timedOut) appendLine("Timed out after the limit.")
        if (cancelled) {
            appendLine(
                if (terminated) "Cancelled; the process was stopped."
                else "Cancellation requested, but the backend owns the process and may keep running.",
            )
        }
        if (stdout.isNotBlank()) {
            appendLine("--- stdout ---")
            appendLine(stdout.take(maxBytes))
        }
        if (stderr.isNotBlank()) {
            appendLine("--- stderr ---")
            appendLine(stderr.take(maxBytes))
        }
        if (stdout.isBlank() && stderr.isBlank()) appendLine("(no output was returned)")
    }

    private fun commandLine(): String = command.joinToString(" ")

    companion object {
        fun unavailable(job: ExecutionJob, reason: String, backend: String = "none") = ExecutionResult(
            jobId = job.id,
            state = JobState.UNAVAILABLE,
            exitCode = null,
            stdout = "",
            stderr = reason,
            timedOut = false,
            cancelled = false,
            backend = backend,
            durationMs = 0,
            command = job.command,
        )
    }
}
