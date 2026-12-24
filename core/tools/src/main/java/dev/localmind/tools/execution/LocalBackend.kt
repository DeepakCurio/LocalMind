package dev.localmind.tools.execution

import dev.localmind.data.files.FileStore
import dev.localmind.tools.project.ProjectIndexer

/**
 * A backend for the few tasks that need no shell at all.
 *
 * It is an allowlist of deterministic operations implemented in Kotlin —
 * grep, find, line count, tree. There is no shell and no command parsing, so
 * nothing here can be turned into "run this string". If the project needs a
 * real compiler, this backend says UNAVAILABLE instead of pretending.
 */
class LocalBackend(
    private val files: FileStore,
    private val indexer: ProjectIndexer,
    private val cancellations: CancellationRegistry,
) : ExecutionBackend {

    override val name: String = "local"

    override fun available(): Boolean = true

    override suspend fun run(job: ExecutionJob): ExecutionResult {
        val started = System.currentTimeMillis()
        if (cancellations.isCancelled(job.id)) {
            return ExecutionResult(
                jobId = job.id,
                state = JobState.CANCELLED,
                exitCode = null,
                stdout = "",
                stderr = "Cancelled before it started.",
                timedOut = false,
                cancelled = true,
                backend = name,
                durationMs = 0,
                command = job.command,
                terminated = true,
            )
        }
        val task = job.command.firstOrNull() ?: return unavailable(job, "No task given")

        return when (task) {
            "grep" -> {
                val pattern = job.command.getOrNull(1)
                    ?: return unavailable(job, "grep needs a pattern")
                val (hits, _) = files.search("", pattern)
                ok(job, started, hits.joinToString("\n") { "${it.path}\t${it.displaySize}" })
            }

            "find" -> {
                val name = job.command.getOrNull(1)
                    ?: return unavailable(job, "find needs a name")
                val (indexed, _) = indexer.walk()
                ok(
                    job,
                    started,
                    indexed.filter { it.path.substringAfterLast('/').contains(name, true) }
                        .joinToString("\n") { it.path },
                )
            }

            "count-lines" -> {
                val path = job.command.getOrNull(1) ?: return unavailable(job, "count-lines needs a path")
                ok(job, started, "${files.lineCount(path)}")
            }

            "tree" -> {
                val (indexed, truncated) = indexer.walk(maxFiles = 200)
                ok(
                    job,
                    started,
                    indexed.joinToString("\n") { it.path } +
                        if (truncated) "\n(truncated)" else "",
                )
            }

            else -> unavailable(
                job,
                "The local backend only runs: grep, find, count-lines, tree. " +
                    "A build needs Termux or a remote runner.",
            )
        }
    }

    private fun ok(job: ExecutionJob, started: Long, output: String) = ExecutionResult(
        jobId = job.id,
        state = JobState.SUCCEEDED,
        exitCode = 0,
        stdout = output.take(40_000),
        stderr = "",
        timedOut = false,
        cancelled = false,
        backend = name,
        durationMs = System.currentTimeMillis() - started,
        command = job.command,
    )

    private fun unavailable(job: ExecutionJob, reason: String) =
        ExecutionResult.unavailable(job, reason, name)
}
