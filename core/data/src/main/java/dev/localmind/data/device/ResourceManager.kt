package dev.localmind.data.device

import dev.localmind.inference.ModelManifest

/**
 * The one place that decides whether a model fits, and at what context.
 *
 * The old code did `freeMb - modelMb > threshold`, which is wrong twice: weights
 * are not the only resident memory, and free memory is not an allocation
 * guarantee. This builds a peak budget — weights + KV cache + compute buffers +
 * app — and compares it with what is actually free, then reports the number it
 * used so the user can check it.
 *
 * We do not subtract the OS again: `availMem` already excludes it. Subtracting
 * twice is how a phone that can run the model gets told it cannot.
 */
class ResourceManager(private val probe: DeviceProbe) {

    enum class Verdict { COMFORTABLE, TIGHT, WONT_FIT, UNKNOWN }

    data class Budget(
        val weightsMb: Long,
        val kvCacheMb: Long,
        val computeMb: Long,
        val appMb: Long,
        val totalMb: Long,
        val availableMb: Long,
        val contextSize: Int,
        val verdict: Verdict,
        val notes: List<String>,
    ) {
        val headroomMb: Long get() = availableMb - totalMb
    }

    enum class Profile(val label: String, val minRamGb: Int) {
        LOW("4 GB — not a supported target", 0),
        MODERATE("6 GB — strict profile only", 6),
        STANDARD("8 GB — supported baseline", 8),
        LARGE("12 GB+ — headroom for experiments", 12),
    }

    /** Fixed costs of the app process itself, measured roughly on a Compose app. */
    private val appBaselineMb = 260L
    private val safetyMarginMb = 300L

    fun profile(): Profile {
        val totalGb = probe.memory().totalMb / 1024
        return when {
            totalGb >= 12 -> Profile.LARGE
            totalGb >= 8 -> Profile.STANDARD
            totalGb >= 6 -> Profile.MODERATE
            else -> Profile.LOW
        }
    }

    fun budget(
        manifest: ModelManifest.Manifest?,
        fileBytes: Long,
        contextSize: Int,
    ): Budget {
        val notes = mutableListOf<String>()
        val weightsMb = fileBytes / (1024 * 1024)

        val kvBytes = manifest?.kvCacheBytes(contextSize) ?: -1
        val kvMb = if (kvBytes > 0) {
            kvBytes / (1024 * 1024)
        } else {
            notes += "Layer metadata missing; KV cache assumed at 120 MB"
            120L
        }

        // Compute buffers for batch 512 / ubatch 128. Estimated, and replaced by
        // the measured peak RSS as soon as one generation has run.
        val paramsB = manifest?.let { it.embeddingLength?.toLong()?.times(it.blockCount ?: 0) }
        val computeMb = if (paramsB != null && paramsB > 0) {
            // ~12 * n_embd * n_layers floats of activations, rounded up.
            val estimate = (paramsB * 12 * 2) / (1024 * 1024)
            estimate.coerceIn(90L, 320L)
        } else {
            140L
        }

        val total = weightsMb + kvMb + computeMb + appBaselineMb
        val available = probe.memory().availableMb
        val verdict = when {
            available <= 0 -> Verdict.UNKNOWN
            total + safetyMarginMb <= available -> Verdict.COMFORTABLE
            total + 80 <= available -> Verdict.TIGHT
            else -> Verdict.WONT_FIT
        }

        if (probe.isLowRamDevice()) notes += "Android reports this as a low-RAM device"
        if (probe.memory().lowMemory) notes += "The system is currently signalling low memory"

        return Budget(
            weightsMb = weightsMb,
            kvCacheMb = kvMb,
            computeMb = computeMb,
            appMb = appBaselineMb,
            totalMb = total,
            availableMb = available,
            contextSize = contextSize,
            verdict = verdict,
            notes = notes,
        )
    }

    /**
     * Context the device can actually hold. 2048 is the default; 4096 is offered
     * only when it fits comfortably, because a 2B model at 2K is the tested
     * baseline and an OOM kill looks like a crash to the user.
     */
    fun recommendedContext(manifest: ModelManifest.Manifest?, fileBytes: Long): Int {
        val at4096 = budget(manifest, fileBytes, 4096)
        if (at4096.verdict == Verdict.COMFORTABLE) return 4096
        val at2048 = budget(manifest, fileBytes, 2048)
        if (at2048.verdict != Verdict.WONT_FIT) return 2048
        return 1024
    }

    /** Build and test jobs are not allowed to compete with generation for RAM. */
    fun canStartHeavyJob(generating: Boolean, thermalStatus: Int): Pair<Boolean, String> = when {
        generating -> false to "The model is generating. Wait for it to finish."
        thermalStatus >= 3 -> false to "The device is too hot to start a build job."
        probe.memory().availableMb < 500 -> false to "Not enough free memory for a build job."
        else -> true to "Ready"
    }

    /** Peak figure to show after a real generation: measured, not estimated. */
    fun measuredPeak(peakRssKb: Long): Long = peakRssKb / 1024
}
