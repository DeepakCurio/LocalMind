package dev.localmind.inference

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The JNI wrapper's lifecycle, on a host that has no `liblocalmind_llama.so`.
 *
 * That is not a workaround: "the library is missing" is a real state the app
 * ships in (an APK built without `scripts/build-native.sh`), and it used to be
 * handled by a build-time flag that could disagree with the packaged APK. These
 * tests pin the contract — no throw, no crash, a stated reason — for the path
 * that runs before any native call can succeed.
 *
 * The loaded-model paths are covered on a device, not here; see
 * docs/AUDIT.md for what that leaves unverified.
 */
class ModelLifecycleManagerTest {

    @Test
    fun `the native library is absent in this environment and says so`() {
        assertFalse("a host unit test must not have the arm64 library", NativeLlama.available)
    }

    @Test
    fun `loading without the native library fails with a reason instead of throwing`() = runBlocking {
        val manager = ModelLifecycleManager()

        val state = manager.load("/tmp/Qwen3.5-2B-Q4_K_M.gguf", 2048, 0)

        assertEquals(EngineState.Phase.FAILED, state.phase)
        assertNotNull(state.error)
        assertTrue(state.error!!.contains("native engine"))
        assertFalse(manager.isLoaded)
        assertEquals(0L, manager.handle())
    }

    @Test
    fun `unload without a loaded model is a no-op`() = runBlocking {
        val manager = ModelLifecycleManager()

        val state = manager.unload()

        assertEquals(EngineState.Phase.UNLOADED, state.phase)
        assertFalse(manager.isLoaded)
    }

    @Test
    fun `a generation cannot start without a model`() = runBlocking {
        val manager = ModelLifecycleManager()
        assertFalse(manager.beginGeneration())
        assertFalse(manager.isGenerating())
        manager.endGeneration()
        assertFalse(manager.isLoaded)
    }

    @Test
    fun `stats and describe are empty rather than wrong without a model`() {
        val manager = ModelLifecycleManager()

        val stats = manager.stats()

        assertEquals(0.0, stats.tokensPerSecond, 0.0)
        assertEquals(0, stats.tokens)
        assertEquals("", manager.describe())
        assertEquals("", manager.modelInfo())
    }

    @Test
    fun `cancel with no model loaded does not touch the native side`() {
        val manager = ModelLifecycleManager()
        manager.cancel()
        assertFalse(manager.isGenerating())
    }
}
