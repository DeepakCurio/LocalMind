package dev.localmind.inference

/**
 * Raw JNI surface, pinned to llama.cpp v1.2.0.
 *
 * Nothing outside this module should call it — use [ModelLifecycleManager] or
 * [LlamaEngine]. Every method maps to a `Java_dev_localmind_inference_NativeLlama_*`
 * symbol in `src/main/cpp/`.
 *
 * Handles are registry ids, not pointers: a stale handle is a miss, never a
 * use-after-free. [unloadModel] waits for an in-flight generation to finish.
 */
internal object NativeLlama {

    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("localmind_llama")
    }.isSuccess

    fun interface TokenListener {
        /** @return false to stop generation. */
        fun onToken(piece: String): Boolean
    }

    val available: Boolean get() = libraryLoaded

    external fun backendInit()

    /** Unloads every engine and frees llama.cpp global state.
     *  @return false when an engine was still generating, in which case the
     *  backend was deliberately not freed. */
    external fun shutdown(): Boolean

    external fun systemInfo(): String

    /** @return a non-zero handle, or 0 on failure. */
    external fun loadModel(
        path: String,
        nCtx: Int,
        nThreads: Int,
        gpuLayers: Int,
        coreMask: Long,
    ): Long

    /** Waits for generation to finish, then frees the model and context. */
    external fun unloadModel(handle: Long)

    external fun isLoaded(handle: Long): Boolean

    external fun isGenerating(handle: Long): Boolean

    external fun describe(handle: Long): String

    /** "params=... size=... template=yes|no" for the Models screen. */
    external fun modelInfo(handle: Long): String

    external fun applyTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean,
    ): String

    /** Real tokenizer count, or -1 when the engine cannot count. */
    external fun countTokens(handle: Long, text: String): Int

    /** Blocking. Call on a background thread. Streams pieces to [listener]. */
    external fun completion(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatPenalty: Float,
        seed: Int,
        listener: TokenListener?,
    ): Boolean

    external fun stop(handle: Long)

    /** [tokPerSec, timeToFirstTokenMs, tokensOut, promptTokens] */
    external fun lastStats(handle: Long): DoubleArray

    external fun peakRssKb(): Long
}
