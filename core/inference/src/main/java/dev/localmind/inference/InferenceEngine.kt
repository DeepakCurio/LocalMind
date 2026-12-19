package dev.localmind.inference

import kotlinx.coroutines.flow.Flow

/**
 * The one seam between the app and whatever runs the model.
 *
 * Everything above this interface — orchestrator, tools, UI — is written against
 * it, so swapping llama.cpp for another backend means one more implementation.
 *
 * Vision is deliberately absent: this release does not accept images, and the UI
 * says so instead of pretending. See docs/ARCHITECTURE.md.
 */
interface InferenceEngine {

    val isLoaded: Boolean

    /** Model load/generate/unload state, for the header and the Models screen. */
    val engineState: kotlinx.coroutines.flow.StateFlow<EngineState>

    suspend fun load(modelPath: String, ctx: Int = 2048, gpuLayers: Int = 0)

    fun chat(
        messages: List<ChatMessage>,
        tools: List<ToolSpec> = emptyList(),
        params: SamplingParams = SamplingParams(),
    ): Flow<Chunk>

    /** Requests cancellation. Safe to call when nothing is generating. */
    fun stop()

    /** Cancels any generation, then frees the model. Waits for the native side. */
    suspend fun unload()

    fun stats(): Stats

    /** Real tokenizer count when a model is loaded, else a conservative estimate. */
    fun countTokens(text: String): Int

    fun describe(): String
}

class EngineUnavailableException(message: String) : IllegalStateException(message)

/** Lifecycle of the single loaded model. One model at a time, by design. */
data class EngineState(
    val phase: Phase = Phase.UNLOADED,
    val modelPath: String? = null,
    val description: String = "",
    val contextSize: Int = 0,
    val loadDurationMs: Long = 0,
    val error: String? = null,
) {
    enum class Phase { UNLOADED, LOADING, READY, GENERATING, UNLOADING, FAILED }

    val isBusy: Boolean get() = phase == Phase.LOADING || phase == Phase.UNLOADING
    val canGenerate: Boolean get() = phase == Phase.READY || phase == Phase.GENERATING
}

data class ChatMessage(val role: String, val content: String) {
    companion object {
        const val SYSTEM = "system"
        const val USER = "user"
        const val ASSISTANT = "assistant"
    }
}

data class ToolSpec(val name: String, val description: String, val schemaJson: String)

data class SamplingParams(
    val temperature: Float = 0.7f,
    val topP: Float = 0.8f,
    val topK: Int = 20,
    val minP: Float = 0.0f,
    val repeatPenalty: Float = 1.05f,
    val maxTokens: Int = 2048,
    val seed: Int = -1,
) {
    companion object {
        /** Code wants the opposite of chat: low temperature, longer output. */
        val Code = SamplingParams(temperature = 0.3f, maxTokens = 4096)
    }
}

data class Stats(
    val tokensPerSecond: Double = 0.0,
    val timeToFirstTokenMs: Double = 0.0,
    val tokens: Int = 0,
    val promptTokens: Int = 0,
    val peakRssKb: Long = 0,
) {
    val peakRssMb: Long get() = peakRssKb / 1024
}

sealed interface Chunk {
    data class Token(val text: String) : Chunk
    data class Reasoning(val text: String) : Chunk
    data class ToolCall(val name: String, val argumentsJson: String) : Chunk
    data class Done(val stats: Stats, val stopped: Boolean = false) : Chunk
    data class Failure(val message: String, val cause: Throwable? = null) : Chunk
}
