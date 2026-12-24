package dev.localmind.inference


/**
 * Everything that must be true before a GGUF is allowed to load.
 *
 * A completed download is not an intact model, and a GGUF with a different
 * architecture than the catalog claims will load into garbage tokens rather
 * than fail loudly. So the checks are explicit and their reasons are shown to
 * the user instead of being logged and ignored.
 */
object ModelCompatibility {

    data class Verdict(
        val ok: Boolean,
        val blockers: List<String>,
        val warnings: List<String>,
    ) {
        val summary: String
            get() = when {
                blockers.isNotEmpty() -> blockers.first()
                warnings.isNotEmpty() -> warnings.first()
                else -> "Compatible"
            }
    }

    fun check(
        manifest: ModelManifest.Manifest,
        expectedArchitecture: String?,
        requestedContext: Int,
        availableRamMb: Long,
        estimatedPeakMb: Long,
    ): Verdict {
        val blockers = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (expectedArchitecture != null && manifest.architecture != expectedArchitecture) {
            blockers += "Architecture is ${manifest.architecture}, catalog expects $expectedArchitecture"
        }
        if (!manifest.hasChatTemplate) {
            blockers += "No chat template inside the GGUF; the agent cannot format prompts safely"
        }
        if (manifest.blockCount == null) {
            blockers += "Missing layer count metadata; KV cache size cannot be estimated"
        }
        val trained = manifest.contextLength
        if (trained != null && trained < requestedContext) {
            warnings += "Model was trained for $trained tokens; requested $requestedContext"
        }
        if (estimatedPeakMb > availableRamMb) {
            warnings += "Estimated peak ${estimatedPeakMb} MB is above the ${availableRamMb} MB free now"
        }
        if (manifest.tensorCount <= 0) {
            blockers += "GGUF contains no tensors"
        }
        return Verdict(ok = blockers.isEmpty(), blockers = blockers, warnings = warnings)
    }
}
