package dev.localmind.inference

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * llama.cpp implementation of [InferenceEngine].
 *
 * Lifecycle and memory safety live in [ModelLifecycleManager]. This class adds
 * the two things the engine itself does not know about: the chat template (read
 * from the GGUF) and the streaming parser that separates reasoning, answer text
 * and tool calls.
 */
class LlamaEngine : InferenceEngine {

    private val manager = ModelLifecycleManager()

    /**
     * True when the native library is present and loaded in this process.
     * The truth is the load result, not a build-time flag: a stale flag once
     * made a packaged engine look missing.
     */
    val engineAvailable: Boolean get() = NativeLlama.available

    override val isLoaded: Boolean get() = manager.isLoaded
    override val engineState: StateFlow<EngineState> get() = manager.state

    val threadPlan: ThreadPinner.Plan get() = ThreadPinner.plan()
    val tokens: TokenCounter get() = manager.tokens
    val modelInfo: String get() = manager.modelInfo()

    override suspend fun load(modelPath: String, ctx: Int, gpuLayers: Int) {
        val state = manager.load(modelPath, ctx, gpuLayers)
        if (state.phase == EngineState.Phase.FAILED) {
            throw IllegalStateException(state.error ?: "Could not load the model")
        }
    }

    override suspend fun unload() {
        manager.unload()
    }

    override fun chat(
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        params: SamplingParams,
    ): Flow<Chunk> = callbackFlow {
        val handle = manager.handle()
        if (handle == 0L) {
            trySend(Chunk.Failure("No model is loaded."))
            close()
            return@callbackFlow
        }
        if (!manager.beginGeneration()) {
            trySend(Chunk.Failure("The model is busy unloading. Try again in a moment."))
            close()
            return@callbackFlow
        }

        val prompt = try {
            buildPrompt(handle, messages, tools)
        } catch (t: Throwable) {
            manager.endGeneration()
            trySend(Chunk.Failure(t.message ?: "Could not build the prompt"))
            close()
            return@callbackFlow
        }

        val parser = ChatStreamParser()
        val job = launch(Dispatchers.IO) {
            try {
                val completed = NativeLlama.completion(
                    handle = handle,
                    prompt = prompt,
                    maxTokens = params.maxTokens,
                    temperature = params.temperature,
                    topP = params.topP,
                    topK = params.topK,
                    minP = params.minP,
                    repeatPenalty = params.repeatPenalty,
                    seed = if (params.seed >= 0) params.seed else Random.nextInt(),
                    listener = NativeLlama.TokenListener { piece ->
                        for (chunk in parser.feed(piece)) trySend(chunk)
                        !isClosedForSend
                    },
                )
                for (chunk in parser.flush()) trySend(chunk)
                // The native call returns false on failure *and* on a stop. Only
                // the stop is a normal ending; a failure must not be reported as
                // a finished answer with a Done chunk.
                when {
                    completed -> trySend(Chunk.Done(stats(), stopped = false))
                    manager.stopRequested -> trySend(Chunk.Done(stats(), stopped = true))
                    else -> trySend(
                        Chunk.Failure("Generation failed in the native engine. The model may be out of memory."),
                    )
                }
            } catch (t: Throwable) {
                trySend(Chunk.Failure(t.message ?: "Engine error", t))
            } finally {
                manager.endGeneration()
                close()
            }
        }

        awaitClose {
            manager.cancel()
            job.cancel()
        }
    }

    override fun stop() = manager.cancel()

    override fun stats(): Stats = manager.stats()

    override fun countTokens(text: String): Int = manager.tokens.count(text)

    override fun describe(): String = manager.describe()

    suspend fun shutdown(): Boolean = manager.shutdown()

    /**
     * Applies the GGUF's own chat template — never a hardcoded one. The model was
     * trained and, for tool use, evaluated against that exact template.
     */
    private fun buildPrompt(
        handle: Long,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
    ): String {
        val effective = if (tools.isEmpty()) {
            messages
        } else {
            val block = ToolPrompt.render(tools)
            val firstSystem = messages.indexOfFirst { it.role == ChatMessage.SYSTEM }
            if (firstSystem >= 0) {
                messages.toMutableList().also {
                    it[firstSystem] = it[firstSystem].copy(
                        content = it[firstSystem].content + "\n\n" + block,
                    )
                }
            } else {
                listOf(ChatMessage(ChatMessage.SYSTEM, block)) + messages
            }
        }
        val roles = effective.map { it.role }.toTypedArray()
        val contents = effective.map { it.content }.toTypedArray()
        return NativeLlama.applyTemplate(handle, roles, contents, true)
    }
}
