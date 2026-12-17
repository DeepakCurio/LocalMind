package dev.localmind.tools.execution

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Which jobs the user has cancelled.
 *
 * A backend cannot always kill what it started (Termux owns its process), so
 * cancellation is a flag the backend checks plus a result state that says
 * CANCELLED. Reporting a cancelled job as "still running" would be a lie, and
 * reporting it as success would be worse.
 */
class CancellationRegistry {

    private val flags = ConcurrentHashMap<String, AtomicBoolean>()

    fun track(jobId: String) {
        flags[jobId] = AtomicBoolean(false)
    }

    fun cancel(jobId: String): Boolean {
        val flag = flags[jobId] ?: return false
        flag.set(true)
        return true
    }

    fun isCancelled(jobId: String): Boolean = flags[jobId]?.get() == true

    fun forget(jobId: String) {
        flags.remove(jobId)
    }

    fun clear() = flags.clear()
}
