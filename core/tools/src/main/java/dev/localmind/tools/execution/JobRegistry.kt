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
}
