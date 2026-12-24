package dev.localmind.tools.execution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CancellationRegistryTest {

    @Test
    fun `an untracked job is not cancelled`() {
        assertFalse(CancellationRegistry().isCancelled("nope"))
    }

    @Test
    fun `a tracked job can be cancelled once`() {
        val registry = CancellationRegistry()
        registry.track("job1")
        assertFalse(registry.isCancelled("job1"))
        assertTrue(registry.cancel("job1"))
        assertTrue(registry.isCancelled("job1"))
    }

    @Test
    fun `cancelling an unknown job reports failure`() {
        assertFalse(CancellationRegistry().cancel("ghost"))
    }

    @Test
    fun `forgetting a job clears its flag`() {
        val registry = CancellationRegistry()
        registry.track("job2")
        registry.cancel("job2")
        registry.forget("job2")
        assertFalse(registry.isCancelled("job2"))
    }
}
