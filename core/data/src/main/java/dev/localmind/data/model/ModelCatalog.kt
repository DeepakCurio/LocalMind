package dev.localmind.data.model

/**
 * What the Models screen offers.
 *
 * Sizes and quant names come from the blueprint's ladder. The Hugging Face
 * paths point at the repos the blueprint names — if a file name has changed
 * upstream, edit it here or paste a direct URL in Models → Import. Nothing
 * else in the app hardcodes a model.
 */
data class ModelEntry(
    val id: String,
    val label: String,
    val fileName: String,
    val sizeBytes: Long,
    val quant: String,
    /** Either "owner/repo" (Hugging Face) or a full https URL. */
    val source: String,
    val notes: String,
    val recommended: Boolean = false,
    val vision: Boolean = false,
)

data class QuantRow(
    val quant: String,
    val sizeGb: Double,
    val fit: Fit,
    val advice: String,
)

enum class Fit { FITS, BEST, TIGHT, TOO_BIG }

object ModelCatalog {

    val entries: List<ModelEntry> = listOf(
        ModelEntry(
            id = "qwen35-4b-heretic-q4km",
            label = "Qwen3.5-4B Heretic",
            fileName = "Qwen3.5-4B-Heretic-Q4_K_M.gguf",
            sizeBytes = 2_847L * 1024 * 1024,
            quant = "Q4_K_M",
            source = "darrellbest/Qwen3.5-4B-Heretic-GGUF",
            notes = "Default. 6/100 refusals at KL 0.022 — the balance point, not the floor.",
            recommended = true,
        ),
        ModelEntry(
            id = "qwen35-4b-heretic-iq4xs",
            label = "Qwen3.5-4B Heretic Lite",
            fileName = "Qwen3.5-4B-Heretic-IQ4_XS.gguf",
            sizeBytes = 2_450L * 1024 * 1024,
            quant = "IQ4_XS",
            source = "darrellbest/Qwen3.5-4B-Heretic-GGUF",
            notes = "Lite mode. ~400 MB smaller, about 2% quality loss. Use when RAM is tight.",
        ),
        ModelEntry(
            id = "qwen35-4b-heretic-q5km",
            label = "Qwen3.5-4B Heretic Q5",
            fileName = "Qwen3.5-4B-Heretic-Q5_K_M.gguf",
            sizeBytes = 3_200L * 1024 * 1024,
            quant = "Q5_K_M",
            source = "darrellbest/Qwen3.5-4B-Heretic-GGUF",
            notes = "Better reasoning, slower. Only with other apps closed.",
        ),
        ModelEntry(
            id = "qwen35-vision-mmproj",
            label = "Vision projector",
            fileName = "mmproj-Q8_0.gguf",
            sizeBytes = 350L * 1024 * 1024,
            quant = "Q8_0",
            source = "darrellbest/Qwen3.5-4B-Heretic-GGUF",
            notes = "Reads images and screenshots. Loaded only while an image is attached.",
            vision = true,
        ),
    )

    val quantLadder: List<QuantRow> = listOf(
        QuantRow("Q2_K", 1.9, Fit.FITS, "Emergency only — quality falls off a cliff"),
        QuantRow("Q3_K_M", 2.4, Fit.FITS, "Only if almost no RAM is free"),
        QuantRow("IQ4_XS", 2.45, Fit.FITS, "Lite mode"),
        QuantRow("Q4_K_S", 2.56, Fit.FITS, "Faster variant of Q4_K_M"),
        QuantRow("Q4_K_M", 2.78, Fit.BEST, "Default — keep this"),
        QuantRow("Q5_K_M", 3.2, Fit.TIGHT, "Close a few apps first"),
        QuantRow("Q6_K", 3.6, Fit.TIGHT, "Not recommended"),
        QuantRow("Q8_0", 4.6, Fit.TOO_BIG, "Too big for 8 GB"),
        QuantRow("F16", 8.5, Fit.TOO_BIG, "PC only"),
    )

    fun downloadUrl(entry: ModelEntry): String =
        if (entry.source.startsWith("http")) {
            entry.source
        } else {
            "https://huggingface.co/${entry.source}/resolve/main/${entry.fileName}?download=true"
        }

    fun byId(id: String): ModelEntry? = entries.firstOrNull { it.id == id }
}
