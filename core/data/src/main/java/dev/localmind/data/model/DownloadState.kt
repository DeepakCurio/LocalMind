package dev.localmind.data.model

import java.io.File

/**
 * Every stage a model download can be in, so the UI never has to guess.
 *
 * The old version had one `Failed(message)` and no stage, which is how a full
 * 1.3 GB download could end in "no checksum" with no way to tell where it went
 * wrong. The stage and the category are what make an error actionable.
 */
sealed interface DownloadState {

    val stage: Stage

    enum class Stage {
        CONNECTING,
        DOWNLOADING,
        RESUMING,
        VERIFYING_CHECKSUM,
        VALIDATING_GGUF,
        INSTALLING,
        COMPLETED,
        FAILED,
        CANCELLED,
    }

    /** Why it failed, coarsely enough to decide what to offer next. */
    enum class Category {
        /** No pinned digest and the user has not accepted that yet. Nothing was downloaded. */
        CONSENT_REQUIRED,

        /** DNS, TLS, timeout, connection reset. */
        NETWORK,

        /** The server answered, with a status that is not 200/206. */
        HTTP,

        /** No room, write failed, read-only. */
        STORAGE,

        /** Digest mismatch against a pinned value. */
        INTEGRITY,

        /** Not a GGUF, truncated, HTML error page. */
        FORMAT,

        /** Valid GGUF, wrong architecture for this build. */
        ARCHITECTURE,

        CANCELLED,

        /** Anything not classified above. */
        OTHER,
    }

    data class Progress(
        val bytes: Long,
        val total: Long,
        val bytesPerSecond: Long,
        val resumed: Boolean,
    ) : DownloadState {
        override val stage: Stage = if (resumed && bytes > 0) Stage.RESUMING else Stage.DOWNLOADING
        val fraction: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
    }

    data class Verifying(val bytes: Long) : DownloadState {
        override val stage: Stage = Stage.VERIFYING_CHECKSUM
    }

    data class Validating(val bytes: Long) : DownloadState {
        override val stage: Stage = Stage.VALIDATING_GGUF
    }

    data object Installing : DownloadState {
        override val stage: Stage = Stage.INSTALLING
    }

    data class Done(
        val file: File,
        val sha256: String?,
        /** True only when the digest matched a pinned catalog value. */
        val verified: Boolean,
    ) : DownloadState {
        override val stage: Stage = Stage.COMPLETED
    }

    data class Failed(
        val message: String,
        val httpStatus: Int = 0,
        val category: Category = Category.OTHER,
        /** True when the only thing missing is the user's acceptance. */
        val consentRequired: Boolean = false,
    ) : DownloadState {
        override val stage: Stage = Stage.FAILED

        /** Retrying makes sense unless the artifact itself is wrong. */
        val retryable: Boolean
            get() = category in setOf(
                Category.NETWORK,
                Category.HTTP,
                Category.STORAGE,
                Category.OTHER,
            )
    }

    data object Cancelled : DownloadState {
        override val stage: Stage = Stage.CANCELLED
    }
}
