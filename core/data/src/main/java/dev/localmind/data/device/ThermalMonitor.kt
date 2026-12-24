package dev.localmind.data.device

import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Thermal status as a stream, so the orchestrator can lower throughput before
 * Android starts killing things.
 *
 * Status values come from PowerManager: 0 none, 1 light, 2 moderate, 3 severe,
 * 4 critical, 5 emergency, 6 shutdown.
 */
class ThermalMonitor(context: Context) {

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    data class Reading(val status: Int, val powerSaver: Boolean) {
        val label: String
            get() = when (status) {
                0 -> "cool"
                1, 2 -> "warm"
                3, 4 -> "hot"
                5 -> "critical"
                6 -> "shutdown imminent"
                else -> "unknown"
            }

        /** True when the agent should stop starting new work. */
        val shouldThrottle: Boolean get() = status >= 3
    }

    fun current(): Reading = Reading(
        status = runCatching { powerManager.currentThermalStatus }.getOrDefault(0),
        powerSaver = powerManager.isPowerSaveMode,
    )

    fun stream(intervalMs: Long = 5000): Flow<Reading> = flow {
        while (true) {
            emit(current())
            delay(intervalMs)
        }
    }
}
