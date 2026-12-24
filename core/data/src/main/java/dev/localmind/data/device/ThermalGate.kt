package dev.localmind.data.device

import kotlinx.coroutines.delay

/**
 * Pauses a long run while the phone is hot, and resumes when it has cooled.
 *
 * A generation that runs for minutes on a 2B model keeps every core busy, and a
 * phone that is charging in a case reaches 43 °C quickly. Android then throttles
 * the CPU on its own — which looks like the model "stopped" — or the battery
 * temperature trips a warning. Neither is a reason to kill the model: the work is
 * still valid, it just has to wait.
 *
 * So: above [hotC] the run waits, below [coolC] it continues. The two numbers are
 * different on purpose — one threshold would flap between pause and resume every
 * poll. Nothing is unloaded and nothing is cancelled while waiting.
 */
interface ThermalGate {
    /** Returns when the device is cool enough to continue. */
    suspend fun awaitCool(onWait: suspend (Float) -> Unit)
}

/** Used where there is no thermometer (tests, a device that reports nothing). */
object NoThermalGate : ThermalGate {
    override suspend fun awaitCool(onWait: suspend (Float) -> Unit) = Unit
}

class BatteryThermalGate(
    private val temperatureC: () -> Float?,
    private val hotC: Float = DEFAULT_HOT_C,
    private val coolC: Float = DEFAULT_COOL_C,
    private val pollMs: Long = 5_000L,
) : ThermalGate {

    override suspend fun awaitCool(onWait: suspend (Float) -> Unit) {
        // A reading of 0 or 100+ is not a temperature: some devices report nothing
        // in the sticky intent, and pausing on a nonsense value would freeze a run
        // on a phone that is cool.
        fun reading(): Float? = temperatureC()?.takeIf { it > 5f && it < 90f }

        val first = reading() ?: return
        if (first < hotC) return

        // Two readings in a row: one spike while charging should not stop a run.
        delay(pollMs)
        val second = reading() ?: return
        if (second < hotC) return

        onWait(second)
        // Stay paused until the battery is properly cool again, not just one degree
        // below the pause line.
        while (true) {
            delay(pollMs)
            val now = temperatureC() ?: return
            if (now <= coolC) return
        }
    }

    companion object {
        const val DEFAULT_HOT_C = 43f
        const val DEFAULT_COOL_C = 39f
    }
}
