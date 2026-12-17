package dev.localmind.data.model

/**
 * The model catalog. One recommended model, one optional larger one, and
 * nothing else until a model has been benchmarked on a real device.
 *
 * Rule from the blueprint: do not ship a large catalog before one model is
 * stable, and do not recommend a refusal-abliterated (Heretic) build — it is
 * not a mobile optimisation and it does not make an agent more accurate.
 *
 * `sha256` is null wherever the exact artifact has not been verified by hand.
 * A null checksum is never treated as "fine": [ModelStore] requires an explicit
 * user confirmation for an unverified artifact and the Models screen says so.
 * `scripts/verify-model.sh` prints the digest to pin here.
 */
data class ModelEntry(
    val id: String,
    val label: String,
    val fileName: String,
    val sizeBytes: Long,
    val quant: String,
    /** Hugging Face `owner/repo`, used to build the download URL. */
    val sourceRepo: String,
    /** Set instead of [sourceRepo] when the file is served from somewhere else. */
    val directUrl: String? = null,
    /** Lowercase hex SHA-256 of the exact file, or null if not yet verified. */
    val sha256: String? = null,
    /**
     * Immutable Hugging Face revision (a commit sha, not a branch). A branch can
     * move; the URL must not.
     */
    val revision: String? = null,
    val license: String,
    /** Expected `general.architecture` inside the GGUF. */
    val architecture: String,
    val role: Role,
    val notes: String,
) {
    val sizeGb: Double get() = sizeBytes / 1024.0 / 1024.0 / 1024.0
    val checksumKnown: Boolean get() = sha256 != null

    val downloadUrl: String
        get() = directUrl ?: "https://huggingface.co/$sourceRepo/resolve/${revision ?: "main"}/$fileName?download=true"

    /** True only when both an immutable revision and a digest are recorded. */
    val pinned: Boolean get() = revision != null && sha256 != null
}

enum class Role {
    /** The one model this release supports. */
    RECOMMENDED,

    /** Allowed, requires more RAM, never the default. */
    OPTIONAL,

    /** Benchmark only. Not offered for download in the app. */
    EXPERIMENTAL,
}

data class QuantRow(
    val quant: String,
    val sizeGb: Double,
    val fit: Fit,
    val advice: String,
)

enum class Fit { FITS, BEST, TIGHT, TOO_BIG }

object ModelCatalog {

    /**
     * Primary model. 2B instead of 4B: on an 8 GB phone a 4B model leaves no
     * room for the browser, a build job and the app at the same time, and the
     * blueprint's acceptance bar is "does not OOM on the target device".
     */
    val primary = ModelEntry(
        id = "qwen35-2b-instruct-q4km",
        label = "Qwen3.5-2B Instruct",
        fileName = "Qwen3.5-2B-Instruct-Q4_K_M.gguf",
        sizeBytes = 1_300L * 1024 * 1024,
        quant = "Q4_K_M",
        sourceRepo = "Qwen/Qwen3.5-2B-GGUF",
        sha256 = null,
        license = "Apache-2.0 (verify on the model card)",
        architecture = "qwen3",
        role = Role.RECOMMENDED,
        notes = "Main local agent. ~1.3 GB. General instruction model: plans, explains, " +
            "selects tools and writes small patches. Not a top-tier autonomous engineer.",
    )

    val optional = listOf(
        ModelEntry(
            id = "qwen35-4b-instruct-q4km",
            label = "Qwen3.5-4B Instruct",
            fileName = "Qwen3.5-4B-Instruct-Q4_K_M.gguf",
            sizeBytes = 2_780L * 1024 * 1024,
            quant = "Q4_K_M",
            sourceRepo = "Qwen/Qwen3.5-4B-GGUF",
            sha256 = null,
            license = "Apache-2.0 (verify on the model card)",
            architecture = "qwen3",
            role = Role.OPTIONAL,
            notes = "Better reasoning, ~2.8 GB. Only on 8 GB+ with the browser closed and " +
                "context at 2048. Not the default.",
        ),
    )

    /** Shown in the Models screen as the quant ladder, for context. */
    val quantLadder = listOf(
        QuantRow("Q2_K", 0.9, Fit.FITS, "Emergency only — quality falls off"),
        QuantRow("IQ4_XS", 1.15, Fit.FITS, "Lite mode for a 6 GB phone"),
        QuantRow("Q4_K_S", 1.25, Fit.FITS, "Faster variant of Q4_K_M"),
        QuantRow("Q4_K_M", 1.30, Fit.BEST, "Default — keep this"),
        QuantRow("Q5_K_M", 1.50, Fit.TIGHT, "Only with other apps closed"),
        QuantRow("Q8_0", 2.10, Fit.TOO_BIG, "Too big for a 6 GB phone"),
    )

    fun all(): List<ModelEntry> = listOf(primary) + optional

    fun byId(id: String): ModelEntry? = all().firstOrNull { it.id == id }

    fun byFileName(fileName: String): ModelEntry? = all().firstOrNull { it.fileName == fileName }
}
