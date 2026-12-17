package dev.localmind.inference

import kotlinx.coroutines.flow.Flow

/**
 * The one seam between the app and whatever runs the model.
 *
 * Everything above this interface — the agent loop, the tools, the whole UI —
 * is written against these five calls. Swapping llama.cpp for an NPU backend
 * later means writing one more implementation of this file, nothing else.
 */
interface InferenceEngine {

    val isLoaded: Boolean

    /** Loads a GGUF file. Throws [EngineUnavailableException] if the native
     *  library was not built into this APK. */
    suspend fun load(modelPath: String, ctx: Int = 4096, gpuLayers: Int = 99)

    fun chat(
        messages: List<ChatMessage>,
        tools: List<ToolSpec> = emptyList(),
        params: SamplingParams = SamplingParams(),
    ): Flow<Chunk>

    fun stop()

    fun stats(): Stats

    fun free()

    /** Token count for a string under the loaded model's tokenizer. Used by the
     *  context assembler to decide how much history and file text will fit. */
    fun countTokens(text: String): Int

    /** Human-readable description of the loaded engine, e.g. quant and threads. */
    fun describe(): String
}

class EngineUnavailableException(message: String) : IllegalStateException(message)

data class ChatMessage(val role: String, val content: String) {
    companion object {
        const val SYSTEM = "system"
        const val USER = "user"
        const val ASSISTANT = "assistant"
        const val TOOL = "tool"
    }
}

/** A tool as the model sees it: a name, a one-line description, and a JSON
 *  schema for its arguments. */
data class ToolSpec(val name: String, val description: String, val schemaJson: String)

data class SamplingParams(
    val temperature: Float = 0.7f,
    val topP: Float = 0.8f,
    val topK: Int = 20,
    val minP: Float = 0.0f,
    val repeatPenalty: Float = 1.05f,
    val maxTokens: Int = 1024,
    val seed: Int = -1,
) {
    companion object {
        /** Code wants the opposite of chat: low temperature, longer output. */
        val Code = SamplingParams(temperature = 0.3f, maxTokens = 1536)
    }
}

data class Stats(
    val tokensPerSecond: Double = 0.0,
    val timeToFirstTokenMs: Double = 0.0,
    val tokens: Int = 0,
    val promptTokens: Int = 0,
    val peakRssKb: Long = 0,
) {
    val peakRssGb: Double get() = peakRssKb / 1024.0 / 1024.0
}

sealed interface Chunk {
    /** Visible answer text. */
    data class Token(val text: String) : Chunk

    /** Reasoning inside the model's thinking block. Collapsed by default in UI. */
    data class Reasoning(val text: String) : Chunk

    /** A completed `<tool_call>` block, already parsed. */
    data class ToolCall(val name: String, val argumentsJson: String) : Chunk

    data class Done(val stats: Stats, val stopped: Boolean = false) : Chunk

    data class Failure(val message: String, val cause: Throwable? = null) : Chunk
}
