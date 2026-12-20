package dev.localmind.data.model

/**
 * The model catalog. One recommended model, one optional larger one, and
 * nothing else until a model has been benchmarked on a real device.
 *
 * Rule from the blueprint: do not ship a large catalog before one model is
 * stable, and do not recommend a refusal-abliterated (Heretic) build — it is
 * not a mobile optimisation and it does not make an agent more accurate.
 *
 * Every shipped entry is pinned to an immutable Hugging Face revision and to
 * the SHA-256 of the exact bytes, and both were checked against the live
 * artifact rather than copied from a model card:
 *
 *   * `revision` is the repo commit sha, never a branch: a branch moves and the
 *     URL with it.
 *   * `sha256` is the digest Hugging Face records for the file, and it was
 *     confirmed by downloading the whole file and hashing it locally.
 *   * `architecture` is the `general.architecture` read out of the GGUF header
 *     of that exact file, not a guess from the model family name.
 *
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
        label = "Qwen3.5-2B",
        fileName = "Qwen3.5-2B-Q4_K_M.gguf",
        // Exact byte count of the file at this revision, not a rounded size.
        sizeBytes = 1_280_835_840L,
        quant = "Q4_K_M",
        sourceRepo = "unsloth/Qwen3.5-2B-GGUF",
        sha256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
        revision = "f6d5376be1edb4d416d56da11e5397a961aca8ae",
        license = "Apache-2.0",
        // general.architecture inside this GGUF. It is qwen35, not qwen3: the
        // pinned llama.cpp maps LLM_ARCH_QWEN35 to "qwen35", and checking for
        // "qwen3" rejected every correctly downloaded copy of this model.
        architecture = "qwen35",
        role = Role.RECOMMENDED,
        notes = "Main local agent. 1.19 GiB. General instruction model: plans, explains, " +
            "selects tools and writes small patches. Not a top-tier autonomous engineer. " +
            "The upstream build also ships a vision projector (mmproj-*.gguf); this app " +
            "is text-only and does not download it.",
    )

    val optional = listOf(
        ModelEntry(
            id = "qwen35-4b-instruct-q4km",
            label = "Qwen3.5-4B",
            fileName = "Qwen3.5-4B-Q4_K_M.gguf",
            sizeBytes = 2_740_937_888L,
            quant = "Q4_K_M",
            sourceRepo = "unsloth/Qwen3.5-4B-GGUF",
            sha256 = "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4",
            revision = "e87f176479d0855a907a41277aca2f8ee7a09523",
            license = "Apache-2.0",
            architecture = "qwen35",
            role = Role.OPTIONAL,
            notes = "Better reasoning, 2.55 GiB. Only on 8 GB+ with the browser closed and " +
                "context at 2048. Not the default.",
        ),
    )

    /** Shown in the Models screen as the quant ladder, for context. */
    val quantLadder = listOf(
        // Real sizes from the same repository and revision as [primary], so the
        // ladder cannot drift away from what the repository actually offers.
        QuantRow("UD-IQ2_M", 0.80, Fit.FITS, "Emergency only — quality falls off"),
        QuantRow("IQ4_XS", 1.09, Fit.FITS, "Lite mode for a 6 GB phone"),
        QuantRow("Q4_K_S", 1.13, Fit.FITS, "Faster variant of Q4_K_M"),
        QuantRow("Q4_K_M", 1.19, Fit.BEST, "Default — keep this"),
        QuantRow("Q5_K_M", 1.34, Fit.TIGHT, "Only with other apps closed"),
        QuantRow("Q8_0", 1.87, Fit.TOO_BIG, "Too big for a 6 GB phone"),
    )

    /**
     * Qwen3.5-2B Heretic — a reduced-refusal rebuild of the same base model.
     *
     * Verified here, not copied from a model card: the file was downloaded from
     * the pinned revision and its SHA-256 computed locally, and the GGUF header
     * was parsed. Size 1,270,807,936 bytes, architecture qwen35, 24 layers,
     * 8/2 heads, 2048 embedding, chat template present, GGUF v3.
     *
     * The publisher reports 3/100 refusals against 97/100 for its base model at
     * KL 0.0127. Those are the publisher's numbers on the publisher's evaluation
     * set; nothing in this app measured them, and they are not a coding
     * benchmark. See docs/MODEL_EVALUATION.md.
     *
     * It is offered, never the default: the same architecture and size as the
     * default model, so it costs the user nothing to ignore.
     */
    val heretic = ModelEntry(
        id = "qwen35-2b-heretic-q4km",
        label = "Qwen3.5-2B Heretic",
        fileName = "Qwen3.5-2B-heretic-Q4_K_M.gguf",
        sizeBytes = 1_270_807_936L,
        quant = "Q4_K_M",
        sourceRepo = "jordanwoodson/Qwen3.5-2B-heretic-GGUF",
        sha256 = "dad8a69dddcd64f2221dd06ae5c46baceb31ed9bd0dec330306d77762c377cf1",
        revision = "c166d9f30a342a379bbe3299aef938834654e1aa",
        license = "Apache-2.0",
        architecture = "qwen35",
        role = Role.EXPERIMENTAL,
        notes = "Reduced-refusal rebuild of the same base model. Publisher reports " +
            "3/100 refusals vs 97/100 for the original; that is their evaluation, not " +
            "measured here. Same size and architecture as the default, so it is a " +
            "straight swap, and never the default.",
    )

    fun all(): List<ModelEntry> = listOf(primary) + optional + heretic

    fun byId(id: String): ModelEntry? = all().firstOrNull { it.id == id }

    fun byFileName(fileName: String): ModelEntry? = all().firstOrNull { it.fileName == fileName }
}
