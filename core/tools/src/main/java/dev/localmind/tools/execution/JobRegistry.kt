package dev.localmind.tools.execution

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class JobRecord(
    val job: ExecutionJob,
    val state: JobState,
    val result: ExecutionResult? = null,
)

/** Every job this session, for the Jobs screen and for `test_result_read`. */
class JobRegistry(private val maxEntries: Int = 30) {

    private val _jobs = MutableStateFlow<List<JobRecord>>(emptyList())
    val jobs: StateFlow<List<JobRecord>> = _jobs.asStateFlow()

    fun newJob(kind: TaskKind, command: List<String>, workingDirectory: String, timeoutMs: Long): ExecutionJob =
        ExecutionJob(
            id = UUID.randomUUID().toString().take(8),
            kind = kind,
            command = command,
            workingDirectory = workingDirectory,
            timeoutMs = timeoutMs,
            requestedAt = System.currentTimeMillis(),
        )

    fun markRunning(job: ExecutionJob) {
        _jobs.update { current ->
            (current.filterNot { it.job.id == job.id } + JobRecord(job, JobState.RUNNING))
                .takeLast(maxEntries)
        }
    }

    fun complete(job: ExecutionJob, result: ExecutionResult) {
        _jobs.update { current ->
            (current.filterNot { it.job.id == job.id } + JobRecord(job, result.state, result))
                .takeLast(maxEntries)
        }
    }

    fun latest(): JobRecord? = _jobs.value.lastOrNull { it.result != null }

    fun byId(id: String): JobRecord? = _jobs.value.firstOrNull { it.job.id == id }

    fun clear() = _jobs.update { emptyList() }

    /**
     * Called once at startup. A job that was RUNNING when the process died has
     * no result and never will; it is reported as UNKNOWN rather than left
     * spinning in the UI or, worse, read as success.
     */
    fun reconcileOnStart(): Int {
        var reconciled = 0
        _jobs.update { current ->
            current.map { record ->
                if (record.state == JobState.RUNNING || record.state == JobState.QUEUED) {
                    reconciled++
                    record.copy(
                        state = JobState.UNKNOWN,
                        result = ExecutionResult(
                            jobId = record.job.id,
                            state = JobState.UNKNOWN,
                            exitCode = null,
                            stdout = "",
                            stderr = "The app restarted before this job reported a result.",
                            timedOut = false,
                            cancelled = false,
                            backend = "none",
                            durationMs = 0,
                            command = record.job.command,
                            terminated = false,
                        ),
                    )
                } else {
                    record
                }
            }
        }
        return reconciled
    }
}
