package dev.localmind.inference

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * llama.cpp implementation of [InferenceEngine].
 *
 * Threading: [load] and the native completion call both block, so they run on
 * [Dispatchers.IO]. Generation is one native call that streams pieces back
 * through a listener; cancelling the returned Flow calls `stop()` on the engine
 * and the native loop exits at the next token.
 */
class LlamaEngine : InferenceEngine {

    private var handle: Long = 0L
    private val loaded = AtomicBoolean(false)

    @Volatile
    private var plan: ThreadPinner.Plan = ThreadPinner.Plan(0L, 4, "not probed")

    override val isLoaded: Boolean get() = loaded.get() && handle != 0L

    val threadPlan: ThreadPinner.Plan get() = plan

    override suspend fun load(modelPath: String, ctx: Int, gpuLayers: Int) {
        withContext(Dispatchers.IO) {
            if (!NativeLlama.available) {
                throw EngineUnavailableException(
                    "The native engine is not in this build. Run scripts/fetch-llama-cpp.sh " +
                        "and rebuild the app.",
                )
            }
            free()
            NativeLlama.backendInit()
            plan = ThreadPinner.plan()
            val newHandle = NativeLlama.loadModel(
                path = modelPath,
                nCtx = ctx,
                nThreads = plan.threads,
                gpuLayers = gpuLayers,
                useMmap = true,
                useMlock = false,
                coreMask = plan.coreMask,
            )
            if (newHandle == 0L) {
                throw IllegalStateException(
                    "Could not load $modelPath. The file may be truncated — delete it and " +
                        "download again.",
                )
            }
            handle = newHandle
            loaded.set(true)
        }
    }

    override fun chat(
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        params: SamplingParams,
    ): Flow<Chunk> = callbackFlow {
        val activeHandle = handle
        if (activeHandle == 0L || !loaded.get()) {
            trySend(Chunk.Failure("No model is loaded."))
            close()
            return@callbackFlow
        }

        val prompt = buildPrompt(activeHandle, messages, tools)
        val parser = ChatStreamParser()
        val stoppedByUser = AtomicBoolean(false)

        val job = launch(Dispatchers.IO) {
            try {
                NativeLlama.completion(
                    handle = activeHandle,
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
                trySend(Chunk.Done(stats(), stopped = stoppedByUser.get()))
            } catch (t: Throwable) {
                trySend(Chunk.Failure(t.message ?: "Engine error", t))
            } finally {
                close()
            }
        }

        awaitClose {
            stoppedByUser.set(true)
            NativeLlama.stop(activeHandle)
            job.cancel()
        }
    }

    override fun stop() {
        val activeHandle = handle
        if (activeHandle != 0L) NativeLlama.stop(activeHandle)
    }

    override fun stats(): Stats {
        val activeHandle = handle
        if (activeHandle == 0L || !NativeLlama.available) return Stats()
        val raw = NativeLlama.lastStats(activeHandle)
        return Stats(
            tokensPerSecond = raw.getOrElse(0) { 0.0 },
            timeToFirstTokenMs = raw.getOrElse(1) { 0.0 },
            tokens = raw.getOrElse(2) { 0.0 }.toInt(),
            promptTokens = raw.getOrElse(3) { 0.0 }.toInt(),
            peakRssKb = NativeLlama.peakRssKb(),
        )
    }

    override fun free() {
        val activeHandle = handle
        handle = 0L
        loaded.set(false)
        if (activeHandle != 0L) {
            runCatching { NativeLlama.freeModel(activeHandle) }
        }
    }

    override fun countTokens(text: String): Int {
        val activeHandle = handle
        if (activeHandle == 0L || !NativeLlama.available) return text.length / 4
        return NativeLlama.countTokens(activeHandle, text)
    }

    override fun describe(): String {
        val activeHandle = handle
        if (activeHandle == 0L || !NativeLlama.available) return "engine not loaded"
        return NativeLlama.describe(activeHandle)
    }

    /**
     * Applies the GGUF's own chat template — never a hardcoded one. An ablated
     * model's refusal direction was computed against its native template, so a
     * hand-rolled ChatML string quietly moves it off that distribution.
     */
    private fun buildPrompt(
        activeHandle: Long,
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
                    it[firstSystem] = it[firstSystem].copy(content = it[firstSystem].content + "\n\n" + block)
                }
            } else {
                listOf(ChatMessage(ChatMessage.SYSTEM, block)) + messages
            }
        }

        val roles = effective.map { it.role }.toTypedArray()
        val contents = effective.map { it.content }.toTypedArray()
        return NativeLlama.applyTemplate(activeHandle, roles, contents, true)
    }
}
