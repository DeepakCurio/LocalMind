package dev.localmind.inference

/**
 * Raw JNI surface. Nothing outside this module should touch it — call
 * [LlamaEngine] instead.
 *
 * Every method here is a straight line to a C function in
 * `src/main/cpp/llama_jni.cpp`. Names and signatures must stay in sync with the
 * `Java_dev_localmind_inference_NativeLlama_*` symbols there.
 */
internal object NativeLlama {

    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("localmind_llama")
    }.isSuccess

    fun interface TokenListener {
        /** @return false to stop generation. */
        fun onToken(piece: String): Boolean
    }

    external fun backendInit()

    external fun systemInfo(): String

    /** @return a non-zero handle, or 0 on failure. */
    external fun loadModel(
        path: String,
        nCtx: Int,
        nThreads: Int,
        gpuLayers: Int,
        useMmap: Boolean,
        useMlock: Boolean,
        coreMask: Long,
    ): Long

    external fun freeModel(handle: Long)

    external fun describe(handle: Long): String

    external fun applyTemplate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        addAssistant: Boolean,
    ): String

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

    /** True when the native library was compiled into this APK. */
    val available: Boolean get() = libraryLoaded
}
