package dev.localmind.tools.filesystem

import dev.localmind.data.files.FileStore
import dev.localmind.data.files.PathGuard
import dev.localmind.data.files.UndoStore
import dev.localmind.tools.ApprovalTokenStore
import dev.localmind.tools.ArgHash
import dev.localmind.tools.ErrorCode
import java.security.MessageDigest
import java.util.UUID

/**
 * The patch pipeline from the blueprint, in order and without shortcuts:
 *
 *   read + hash -> parse diff -> check workspace -> check hash is still current
 *   -> show preview -> approval token -> atomic apply -> re-read and verify
 *   -> store rollback data
 *
 * If the file changed between preview and apply, the apply is refused and the
 * diff has to be regenerated. That is the whole point: a stale patch applied to
 * a changed file is silent data loss.
 */
class PatchEngine(
    private val files: FileStore,
    private val undo: UndoStore,
    private val tokens: ApprovalTokenStore,
) {

    data class Proposal(
        val id: String,
        val path: String,
        val diff: String,
        val baseHash: String,
        val newContent: String,
        val added: Int,
        val removed: Int,
        val preview: String,
    )

    sealed interface ProposalResult {
        data class Ready(val proposal: Proposal) : ProposalResult
        data class Rejected(val reason: String, val code: ErrorCode) : ProposalResult
    }

    sealed interface ApplyResult {
        data class Applied(val path: String, val added: Int, val removed: Int, val verified: Boolean) :
            ApplyResult

        data class Rejected(val reason: String, val code: ErrorCode) : ApplyResult
    }

    /** Builds a proposal without touching the file. */
    suspend fun propose(path: String, diff: String): ProposalResult {
        val relative = runCatching { PathGuard.relative(path) }.getOrElse {
            return ProposalResult.Rejected("That path is outside the approved folder", ErrorCode.BLOCKED)
        }
        if (relative.startsWith(".git/") || relative.contains("/.git/")) {
            return ProposalResult.Rejected("The .git folder is managed by Git tools, not patches", ErrorCode.BLOCKED)
        }

        val current = runCatching { files.read(relative, 2_000_000) }.getOrElse {
            return ProposalResult.Rejected("Could not read $relative", ErrorCode.NOT_FOUND)
        }
        val original = String(current.bytes, Charsets.UTF_8)
        val baseHash = sha256(current.bytes)

        return when (val applied = DiffApplier.apply(original, diff)) {
            is DiffApplier.Result.Failed -> ProposalResult.Rejected(
                "${applied.reason}${applied.line?.let { " (line $it)" } ?: ""}",
                ErrorCode.INVALID_ARGS,
            )

            is DiffApplier.Result.Applied -> {
                if (applied.added == 0 && applied.removed == 0) {
                    return ProposalResult.Rejected("The diff changes nothing", ErrorCode.INVALID_ARGS)
                }
                val proposal = Proposal(
                    id = UUID.randomUUID().toString(),
                    path = relative,
                    diff = diff,
                    baseHash = baseHash,
                    newContent = applied.text,
                    added = applied.added,
                    removed = applied.removed,
                    preview = renderPreview(relative, applied.added, applied.removed, diff),
                )
                ProposalResult.Ready(proposal)
            }
        }
    }

    /**
     * Applies a proposal. [approvalId] must come from a token the UI issued after
     * the user saw this exact proposal.
     */
    suspend fun apply(proposal: Proposal, approvalId: String, argsHash: String): ApplyResult {
        val currentHash = files.sha256(proposal.path)
            ?: return ApplyResult.Rejected("The file disappeared after the preview", ErrorCode.NOT_FOUND)

        if (currentHash != proposal.baseHash) {
            return ApplyResult.Rejected(
                "The file changed after the preview, so this patch is stale. Generate it again.",
                ErrorCode.CONFLICT,
            )
        }

        val verdict = tokens.consume(
            id = approvalId,
            tool = "patch_apply",
            argsHash = argsHash,
            currentFileHash = currentHash,
        )
        if (verdict != ApprovalTokenStore.Verdict.Valid) {
            return ApplyResult.Rejected(verdict.reason, ErrorCode.PERMISSION)
        }

        val previousBytes = runCatching { files.read(proposal.path, 2_000_000).bytes }.getOrNull()
        val outcome = runCatching {
            files.write(proposal.path, proposal.newContent.toByteArray(Charsets.UTF_8))
        }.getOrElse {
            return ApplyResult.Rejected("Write failed: ${it.message}", ErrorCode.INTERNAL)
        }

        // Verify by re-reading, not by trusting the write call.
        val after = runCatching { files.read(proposal.path, 2_000_000).bytes }.getOrNull()
        val verified = after != null && sha256(after) == sha256(proposal.newContent.toByteArray())

        if (!verified) {
            // Roll back immediately: a half written file is worse than no patch.
            if (previousBytes != null) {
                runCatching { files.write(proposal.path, previousBytes) }
            }
            return ApplyResult.Rejected(
                "The write did not verify (${outcome.note}). Previous contents were restored.",
                ErrorCode.INTERNAL,
            )
        }

        undo.record(proposal.path, previousBytes)
        return ApplyResult.Applied(proposal.path, proposal.added, proposal.removed, verified)
    }

    /** Args hash for a token: bound to the proposal id, which is bound to path+diff+base hash. */
    fun argsHashFor(proposalId: String): String =
        ArgHash.of("patch_apply", """{"proposal_id":"$proposalId"}""")

    private fun renderPreview(path: String, added: Int, removed: Int, diff: String): String = buildString {
        appendLine("$path  +$added -$removed")
        appendLine()
        append(diff.lineSequence().take(160).joinToString("\n"))
    }

    /** Hash of the file as it is on disk right now. */
    suspend fun fileHash(path: String): String? = files.sha256(path)

    companion object {
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
