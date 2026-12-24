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
/**
 * The memory signals the budget needs, as an interface so the maths can be
 * tested without an Android device.
 */
interface MemorySource {
    fun availableMb(): Long
    fun totalMb(): Long
    fun isLowRam(): Boolean
    fun lowMemory(): Boolean
}

class DeviceMemorySource(private val probe: DeviceProbe) : MemorySource {
    override fun availableMb(): Long = probe.memory().availableMb
    override fun totalMb(): Long = probe.memory().totalMb
    override fun isLowRam(): Boolean = probe.isLowRamDevice()
    override fun lowMemory(): Boolean = probe.memory().lowMemory
}

class ResourceManager(private val memory: MemorySource) {

    constructor(probe: DeviceProbe) : this(DeviceMemorySource(probe))

    enum class Verdict { COMFORTABLE, TIGHT, WONT_FIT, UNKNOWN }

    /**
     * The parts of the peak that are not the model.
     *
     * Every value here is either measured (peak RSS from the last generation)
     * or a named estimate, so the user can see which is which in [Budget.notes].
     */
    data class ExtraLoad(
        /** Measured process peak from the last generation, in MB. 0 = never run. */
        val measuredPeakMb: Long = 0,
        /** WebView process when a page is attached. */
        val browserMb: Long = 0,
        /** Project index held in memory. */
        val indexMb: Long = 0,
        /** A build or test job that would run at the same time. */
        val concurrentJobMb: Long = 0,
    )

    data class Budget(
        val weightsMb: Long,
        val kvCacheMb: Long,
        val computeMb: Long,
        val appMb: Long,
        val browserMb: Long,
        val indexMb: Long,
        val jobMb: Long,
        val totalMb: Long,
        val availableMb: Long,
        val contextSize: Int,
        val verdict: Verdict,
        val notes: List<String>,
        val usedMeasuredPeak: Boolean,
    ) {
        val headroomMb: Long get() = availableMb - totalMb
    }

    enum class Profile(val label: String, val minRamGb: Int) {
        LOW("4 GB — not a supported target", 0),
        MODERATE("6 GB — strict profile only", 6),
        STANDARD("8 GB — supported baseline", 8),
        LARGE("12 GB+ — headroom for experiments", 12),
    }

    /** App process floor before any model work (Compose, Room, JNI scaffolding). */
    private val appBaselineMb = 260L
    private val safetyMarginMb = 300L
    /** A Gradle or npm build is not free even before it allocates its heap. */
    private val defaultJobMb = 400L

    fun profile(): Profile {
        val totalGb = memory.totalMb() / 1024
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
        extra: ExtraLoad = ExtraLoad(),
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

        // A measured peak beats an estimate for the engine as a whole: it
        // already contains weights, KV cache and compute buffers.
        val engineEstimate = weightsMb + kvMb + computeMb
        val engineMb: Long
        val usedMeasured = extra.measuredPeakMb > 0
        if (usedMeasured) {
            engineMb = maxOf(extra.measuredPeakMb, weightsMb + kvMb)
            notes += "engine peak measured at ${extra.measuredPeakMb} MB last run"
        } else {
            engineMb = engineEstimate
            notes += "engine peak estimated at $engineEstimate MB; it is replaced by the measured value after one run"
        }

        val total = engineMb + appBaselineMb + extra.browserMb + extra.indexMb + extra.concurrentJobMb
        val available = memory.availableMb()
        val verdict = when {
            available <= 0 -> Verdict.UNKNOWN
            total + safetyMarginMb <= available -> Verdict.COMFORTABLE
            total + 80 <= available -> Verdict.TIGHT
            else -> Verdict.WONT_FIT
        }

        if (memory.isLowRam()) notes += "Android reports this as a low-RAM device"
        if (memory.lowMemory()) notes += "The system is currently signalling low memory"

        return Budget(
            weightsMb = weightsMb,
            kvCacheMb = kvMb,
            computeMb = computeMb,
            appMb = appBaselineMb,
            browserMb = extra.browserMb,
            indexMb = extra.indexMb,
            jobMb = extra.concurrentJobMb,
            totalMb = total,
            availableMb = available,
            contextSize = contextSize,
            verdict = verdict,
            notes = notes,
            usedMeasuredPeak = usedMeasured,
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

    /**
     * Build and test jobs are not allowed to compete with generation for RAM.
     * The threshold comes from the same budget the model uses, not a magic
     * number: what is left after the model's peak has to cover the job.
     */
    fun canStartHeavyJob(
        generating: Boolean,
        thermalStatus: Int,
        modelPeakMb: Long = 0,
        jobMb: Long = defaultJobMb,
    ): Pair<Boolean, String> = when {
        generating -> false to "The model is generating. Wait for it to finish."
        thermalStatus >= 3 -> false to "The device is too hot to start a build job."
        memory.availableMb() - modelPeakMb - jobMb < 200 ->
            false to "Only ${memory.availableMb()} MB free; the model needs $modelPeakMb MB and " +
                "the job about $jobMb MB."
        else -> true to "Ready"
    }

    /** What a job of this kind is assumed to cost, named so the UI can show it. */
    fun jobEstimateMb(): Long = defaultJobMb

    /** Peak figure to show after a real generation: measured, not estimated. */
    fun measuredPeak(peakRssKb: Long): Long = peakRssKb / 1024
}
