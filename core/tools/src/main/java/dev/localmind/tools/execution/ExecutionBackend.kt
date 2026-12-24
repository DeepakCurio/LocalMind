package dev.localmind.tools.execution

/** A pluggable way to run a command on or for the phone. */
interface ExecutionBackend {
    val name: String

    /** Cheap check: is this backend usable right now? */
    fun available(): Boolean

    /** Runs the job and returns a result. Must never throw for a normal failure. */
    suspend fun run(job: ExecutionJob): ExecutionResult
}
