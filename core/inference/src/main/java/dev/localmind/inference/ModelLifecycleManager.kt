package dev.localmind.inference

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the one loaded model and its lifecycle.
 *
 * Rules from the blueprint, all enforced here rather than by convention:
 *   * one model at a time — [load] unloads the previous one first
 *   * unload cancels generation, then waits for the native side to confirm
 *   * load/unload never interleave (a [Mutex] serialises them)
 *   * a failed load leaves the manager in FAILED with the reason, never in a
 *     half-initialised state
 *   * the token counter falls back to a conservative estimate when nothing is
 *     loaded, instead of pretending to know
 */
class ModelLifecycleManager {

    private val lifecycle = Mutex()
    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    @Volatile
    private var handle: Long = 0L

    private val generating = AtomicBoolean(false)

    private val counter = TokenCounter { text ->
        val current = handle
        if (current == 0L || !NativeLlama.available) -1 else NativeLlama.countTokens(current, text)
    }

    val tokens: TokenCounter get() = counter

    val isLoaded: Boolean get() = handle != 0L

    fun handle(): Long = handle

    suspend fun load(
        modelPath: String,
        contextSize: Int,
        gpuLayers: Int,
    ): EngineState = withContext(Dispatchers.IO) {
        lifecycle.withLock {
            if (!NativeLlama.available) {
                return@withLock fail(
                    modelPath,
                    "The native engine is not in this build. Run scripts/fetch-llama-cpp.sh and rebuild.",
                )
            }

            // One model at a time: drop whatever is loaded before loading again.
            if (handle != 0L) unloadInternal()

            _state.value = EngineState(
                phase = EngineState.Phase.LOADING,
                modelPath = modelPath,
                contextSize = contextSize,
            )
            NativeLlama.backendInit()

            val plan = ThreadPinner.plan()
            val started = System.currentTimeMillis()
            val newHandle = try {
                NativeLlama.loadModel(
                    path = modelPath,
                    nCtx = contextSize,
                    nThreads = plan.threads,
                    gpuLayers = gpuLayers,
                    coreMask = plan.coreMask,
                )
            } catch (t: Throwable) {
                return@withLock fail(modelPath, t.message ?: "Native load failed")
            }

            if (newHandle == 0L) {
                return@withLock fail(
                    modelPath,
                    "The engine refused this file. It may be truncated or the wrong architecture.",
                )
            }

            handle = newHandle
            val duration = System.currentTimeMillis() - started
            _state.value = EngineState(
                phase = EngineState.Phase.READY,
                modelPath = modelPath,
                description = NativeLlama.describe(newHandle),
                contextSize = contextSize,
                loadDurationMs = duration,
            )
            _state.value
        }
    }

    /** Cancels generation, waits for it to stop, then frees the model. */
    suspend fun unload(): EngineState = withContext(Dispatchers.IO) {
        lifecycle.withLock {
            unloadInternal()
            EngineState()
        }
    }

    private fun unloadInternal() {
        val current = handle
        if (current == 0L) {
            _state.value = EngineState()
            return
        }
        _state.value = _state.value.copy(phase = EngineState.Phase.UNLOADING)
        // Ask the native loop to stop, then let unloadModel wait for it.
        runCatching { NativeLlama.stop(current) }
        runCatching { NativeLlama.unloadModel(current) }
        handle = 0L
        generating.set(false)
        _state.value = EngineState()
    }

    /** Marks the start of a generation. Returns false when it must not run. */
    /**
     * True when the user asked this generation to stop.
     *
     * The native call returns false both when it failed and when it was stopped,
     * so the two have to be told apart here: a stop is a normal end, a failure is
     * not.
     */
    @Volatile
    var stopRequested: Boolean = false
        private set

    fun beginGeneration(): Boolean {
        if (handle == 0L) return false
        if (_state.value.phase == EngineState.Phase.UNLOADING) return false
        stopRequested = false
        generating.set(true)
        _state.value = _state.value.copy(phase = EngineState.Phase.GENERATING)
        return true
    }

    fun endGeneration() {
        generating.set(false)
        if (handle != 0L) {
            _state.value = _state.value.copy(phase = EngineState.Phase.READY)
        }
    }

    fun cancel() {
        stopRequested = true
        val current = handle
        if (current != 0L) runCatching { NativeLlama.stop(current) }
    }

    fun stats(): Stats {
        val current = handle
        if (current == 0L || !NativeLlama.available) return Stats()
        val raw = runCatching { NativeLlama.lastStats(current) }.getOrNull() ?: return Stats()
        return Stats(
            tokensPerSecond = raw.getOrElse(0) { 0.0 },
            timeToFirstTokenMs = raw.getOrElse(1) { 0.0 },
            tokens = raw.getOrElse(2) { 0.0 }.toInt(),
            promptTokens = raw.getOrElse(3) { 0.0 }.toInt(),
            peakRssKb = runCatching { NativeLlama.peakRssKb() }.getOrDefault(0L),
        )
    }

    fun describe(): String = _state.value.description

    fun modelInfo(): String {
        val current = handle
        if (current == 0L) return ""
        return runCatching { NativeLlama.modelInfo(current) }.getOrDefault("")
    }

    fun isGenerating(): Boolean = generating.get()

    /**
     * Releases llama.cpp globals. Called when the process is going away.
     *
     * @return false when the native side refused because a generation was still
     *         running; the caller should not assume the backend is gone.
     */
    suspend fun shutdown(attempts: Int = 3): Boolean {
        handle = 0L
        var released = false
        var attempt = 0
        while (!released && attempt < attempts) {
            released = runCatching { NativeLlama.shutdown() }.getOrDefault(false)
            if (!released) {
                // A generation may still be finishing. Waiting and asking again
                // is the recovery path; raising the timeout is not.
                attempt++
                if (attempt < attempts) kotlinx.coroutines.delay(300L * attempt)
            }
        }
        if (!released) {
            _state.value = EngineState(
                phase = EngineState.Phase.FAILED,
                error = "Backend not released: a generation was still running.",
            )
            return false
        }
        _state.value = EngineState()
        return true
    }

    private fun fail(path: String, reason: String): EngineState {
        handle = 0L
        val state = EngineState(
            phase = EngineState.Phase.FAILED,
            modelPath = path,
            error = reason,
        )
        _state.value = state
        return state
    }
}
