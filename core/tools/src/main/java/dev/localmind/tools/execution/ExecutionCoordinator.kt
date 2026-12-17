package dev.localmind.tools.execution

import android.content.Context
import dev.localmind.data.files.FileStore
import dev.localmind.tools.project.ProjectIndexer

/**
 * Picks a backend and records the job.
 *
 * Order: Termux (real toolchains) then local (deterministic, no shell). If
 * neither can do the work, the job is recorded as UNAVAILABLE so the UI can show
 * "not run" rather than an empty green tick.
 */
class ExecutionCoordinator(
    context: Context,
    private val registry: JobRegistry,
    private val files: FileStore,
    indexer: ProjectIndexer,
) {

    val cancellations = CancellationRegistry()
    private val termux = TermuxBackend(context, cancellations)
    private val local = LocalBackend(files, indexer, cancellations)

    fun backends(): List<ExecutionBackend> = listOf(termux, local)

    fun availableBackendNames(): List<String> = backends().filter { it.available() }.map { it.name }

    suspend fun run(kind: TaskKind, command: List<String>, workingDirectory: String = ""): ExecutionResult {
        val job = registry.newJob(
            kind = kind,
            command = command,
            workingDirectory = workingDirectory,
            timeoutMs = when (kind) {
                TaskKind.TEST -> 300_000
                TaskKind.BUILD -> 420_000
                TaskKind.LINT -> 180_000
                TaskKind.CUSTOM -> 120_000
            },
        )
        cancellations.track(job.id)
        registry.markRunning(job)

        val backend = when {
            // Anything that looks like a real toolchain goes to Termux.
            isShellTask(command) && termux.available() -> termux
            !isShellTask(command) -> local
            else -> null
        }

        val result = backend?.run(job)
            ?: ExecutionResult.unavailable(
                job,
                "No backend can run this. Install Termux (with allow-external-apps) for builds and tests.",
            )

        registry.complete(job, result)
        cancellations.forget(job.id)
        return result
    }

    /** Requests cancellation. Returns false when the job is not running. */
    fun cancel(jobId: String): Boolean = cancellations.cancel(jobId)

    private fun isShellTask(command: List<String>): Boolean =
        command.firstOrNull()?.let { it !in LOCAL_TASKS } ?: false

    private companion object {
        val LOCAL_TASKS = setOf("grep", "find", "count-lines", "tree")
    }
}
