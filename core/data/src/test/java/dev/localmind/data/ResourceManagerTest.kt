package dev.localmind.data

import dev.localmind.data.device.MemorySource
import dev.localmind.data.device.ResourceManager
import dev.localmind.inference.ModelManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceManagerTest {

    private class FakeMemory(
        private val available: Long,
        private val total: Long = 8192,
        private val lowRam: Boolean = false,
        private val low: Boolean = false,
    ) : MemorySource {
        override fun availableMb() = available
        override fun totalMb() = total
        override fun isLowRam() = lowRam
        override fun lowMemory() = low
    }

    private fun manifest(blocks: Int = 24, kvHeads: Int = 2, dim: Int = 128) = ModelManifest.Manifest(
        version = 3,
        tensorCount = 100,
        metadataCount = 20,
        architecture = "qwen3",
        name = "test",
        blockCount = blocks,
        contextLength = 32768,
        embeddingLength = 2048,
        headCount = 16,
        headCountKv = kvHeads,
        keyLength = dim,
        valueLength = dim,
        hasChatTemplate = true,
        chatTemplate = "x",
    )

    private val modelBytes = 1_300L * 1024 * 1024 // ~1.3 GB

    @Test
    fun `a roomy device is comfortable at 2048`() {
        val budget = ResourceManager(FakeMemory(available = 3900)).budget(manifest(), modelBytes, 2048)
        assertEquals(ResourceManager.Verdict.COMFORTABLE, budget.verdict)
        assertTrue(budget.headroomMb > 0)
    }

    @Test
    fun `the budget is the sum of its parts`() {
        val budget = ResourceManager(FakeMemory(available = 3900)).budget(manifest(), modelBytes, 2048)
        assertEquals(
            budget.weightsMb + budget.kvCacheMb + budget.computeMb + budget.appMb,
            budget.totalMb,
        )
        assertEquals(1300L, budget.weightsMb)
    }

    @Test
    fun `a tight device is reported as tight, not comfortable`() {
        val budget = ResourceManager(FakeMemory(available = 1500)).budget(manifest(), modelBytes, 2048)
        assertTrue(budget.verdict != ResourceManager.Verdict.COMFORTABLE)
    }

    @Test
    fun `a device that cannot hold the model says so`() {
        val budget = ResourceManager(FakeMemory(available = 900)).budget(manifest(), modelBytes, 2048)
        assertEquals(ResourceManager.Verdict.WONT_FIT, budget.verdict)
    }

    @Test
    fun `a bigger context costs more KV cache`() {
        val manager = ResourceManager(FakeMemory(available = 3900))
        val at2k = manager.budget(manifest(), modelBytes, 2048)
        val at4k = manager.budget(manifest(), modelBytes, 4096)
        assertTrue(at4k.kvCacheMb > at2k.kvCacheMb)
        assertTrue(at4k.totalMb > at2k.totalMb)
    }

    @Test
    fun `recommended context drops to 2048 when 4096 does not fit comfortably`() {
        // 2048 fits inside the safety margin, 4096 does not: 1900 MB is between
        // the two peaks for this model and context pair.
        val manager = ResourceManager(FakeMemory(available = 1900))
        assertEquals(2048, manager.recommendedContext(manifest(), modelBytes))
    }

    @Test
    fun `recommended context is 4096 when there is real headroom`() {
        val manager = ResourceManager(FakeMemory(available = 4000))
        assertEquals(4096, manager.recommendedContext(manifest(), modelBytes))
    }

    @Test
    fun `missing layer metadata still produces a usable budget with a note`() {
        val noMeta = manifest().copy(blockCount = null, headCountKv = null, keyLength = null)
        val budget = ResourceManager(FakeMemory(available = 3900)).budget(noMeta, modelBytes, 2048)
        assertTrue(budget.kvCacheMb > 0)
        assertTrue(budget.notes.any { it.contains("KV cache") })
    }

    @Test
    fun `heavy jobs are refused while the model is generating`() {
        val manager = ResourceManager(FakeMemory(available = 3900))
        val (allowed, reason) = manager.canStartHeavyJob(generating = true, thermalStatus = 0)
        assertTrue(!allowed)
        assertTrue(reason.contains("generating"))
    }

    @Test
    fun `heavy jobs are refused when the device is hot`() {
        val manager = ResourceManager(FakeMemory(available = 3900))
        val (allowed, _) = manager.canStartHeavyJob(generating = false, thermalStatus = 3)
        assertTrue(!allowed)
    }

    @Test
    fun `a measured peak replaces the estimate`() {
        val manager = ResourceManager(FakeMemory(available = 3900))
        val estimate = manager.budget(manifest(), modelBytes, 2048)
        val measured = manager.budget(
            manifest(), modelBytes, 2048,
            ResourceManager.ExtraLoad(measuredPeakMb = 3200),
        )
        assertFalse(estimate.usedMeasuredPeak)
        assertTrue(measured.usedMeasuredPeak)
        assertEquals(3200L, measured.totalMb - measured.appMb)
    }

    @Test
    fun `browser index and job memory are added to the peak`() {
        val manager = ResourceManager(FakeMemory(available = 3900))
        val base = manager.budget(manifest(), modelBytes, 2048)
        val loaded = manager.budget(
            manifest(), modelBytes, 2048,
            ResourceManager.ExtraLoad(browserMb = 220, indexMb = 60, concurrentJobMb = 400),
        )
        assertEquals(base.totalMb + 680, loaded.totalMb)
        assertEquals(220L, loaded.browserMb)
        assertEquals(400L, loaded.jobMb)
    }

    @Test
    fun `a build job is refused when the model leaves no room`() {
        val manager = ResourceManager(FakeMemory(available = 2000))
        val (allowed, reason) = manager.canStartHeavyJob(
            generating = false,
            thermalStatus = 0,
            modelPeakMb = 1600,
            jobMb = 400,
        )
        assertFalse(allowed)
        assertTrue(reason.contains("free"))
    }

    @Test
    fun `a build job is allowed when there is room for it`() {
        val manager = ResourceManager(FakeMemory(available = 3900))
        val (allowed, _) = manager.canStartHeavyJob(
            generating = false,
            thermalStatus = 0,
            modelPeakMb = 1800,
            jobMb = 400,
        )
        assertTrue(allowed)
    }

    @Test
    fun `ram tier ignores virtual memory`() {
        assertEquals(ResourceManager.Profile.STANDARD, ResourceManager(FakeMemory(available = 3000, total = 8192)).profile())
        assertEquals(ResourceManager.Profile.MODERATE, ResourceManager(FakeMemory(available = 2000, total = 6144)).profile())
        assertEquals(ResourceManager.Profile.LARGE, ResourceManager(FakeMemory(available = 6000, total = 12288)).profile())
    }
}
