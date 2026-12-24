package dev.localmind.data.model

import dev.localmind.inference.ModelManifest
import java.io.File

data class InstalledModel(
    val file: File,
    val sizeBytes: Long,
    val quant: String,
    val manifest: ModelManifest.Manifest? = null,
    val sha256: String? = null,
    val catalogEntry: ModelEntry? = null,
) {
    val name: String get() = file.name
    val sizeGb: Double get() = sizeBytes / 1024.0 / 1024.0 / 1024.0

    val integrity: Integrity
        get() = when {
            manifest == null -> Integrity.UNREADABLE
            catalogEntry?.sha256 != null && sha256 != null && sha256 == catalogEntry.sha256 -> Integrity.VERIFIED
            // A pinned digest we have not computed for this file yet is missing
            // evidence, not a failed check. Calling it MISMATCH made every
            // installed model look corrupt after the index was lost or rebuilt.
            catalogEntry?.sha256 != null && sha256 != null -> Integrity.MISMATCH
            else -> Integrity.UNVERIFIED
        }
}

enum class Integrity {
    /** SHA-256 matches a digest pinned in the catalog. */
    VERIFIED,

    /**
     * The file parses as GGUF, but no digest is pinned for this artifact. The
     * digest we computed locally proves the file is intact since we hashed it;
     * it is not proof that the artifact is the upstream one.
     */
    UNVERIFIED,

    /** Checksum recorded and does not match. Must not load. */
    MISMATCH,

    /** Not a readable GGUF. */
    UNREADABLE,
}
