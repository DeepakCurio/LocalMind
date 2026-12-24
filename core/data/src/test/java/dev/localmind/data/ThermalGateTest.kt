package dev.localmind.data

import dev.localmind.data.device.BatteryThermalGate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pause/resume rule: above the hot line the run waits, below the cool line it
 * continues, and the two lines are different so it cannot flap.
 */
class ThermalGateTest {

    @Test
    fun `a cool phone is never paused`() = runBlocking {
        var waited = false
        BatteryThermalGate(temperatureC = { 36f }).awaitCool { waited = true }
        assertEquals(false, waited)
    }

    @Test
    fun `a hot phone pauses and then resumes once it has cooled`() = runBlocking {
        val temps = ArrayDeque(listOf(44f, 43f, 41f, 40f, 38f))
        var pauses = 0
        BatteryThermalGate(temperatureC = { temps.removeFirstOrNull() ?: 36f }, pollMs = 1L)
            .awaitCool { pauses++ }
        assertTrue("it must report the pause at least once", pauses >= 1)
    }

    @Test
    fun `no thermometer means no pause`() = runBlocking {
        var waited = false
        BatteryThermalGate(temperatureC = { null }).awaitCool { waited = true }
        assertEquals(false, waited)
    }

    @Test
    fun `the hot and cool thresholds do not flap`() {
        assertTrue(BatteryThermalGate.DEFAULT_HOT_C > BatteryThermalGate.DEFAULT_COOL_C)
        assertEquals(43f, BatteryThermalGate.DEFAULT_HOT_C)
        assertEquals(39f, BatteryThermalGate.DEFAULT_COOL_C)
    }
}
