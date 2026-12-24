package dev.localmind.tools

import dev.localmind.inference.ToolSpec
import kotlinx.serialization.json.JsonObject

/**
 * Permission tier. The gate maps a tier to an approval requirement; the model
 * never sees or influences this value.
 */
enum class Tier {
    /** List, read, search inside the approved workspace. */
    AUTO_READ,

    /** Reads from the network. Requires the network toggle. */
    NETWORK_READ,

    /** Produces a diff or a command preview. Never mutates anything. */
    PREVIEW,

    /** Writes to the workspace. Requires an approval bound to the exact args. */
    APPROVAL_WRITE,

    /** Runs a build/test/command. Requires explicit confirmation. */
    CONFIRM_EXECUTION,

    /** Push, delete, upload, remote submit. Strong confirmation. */
    HIGH_RISK,

    /** Never runs: secrets, exfiltration, workspace escape. */
    BLOCKED,
}

enum class ErrorCode {
    NONE,
    INVALID_ARGS,
    NOT_FOUND,
    PERMISSION,
    TIMEOUT,
    CANCELLED,
    TOO_LARGE,
    CONFLICT,
    UNAVAILABLE,
    BLOCKED,
    INTERNAL,
}

data class ToolResult(
    val ok: Boolean,
    /** One line for the timeline card. */
    val summary: String,
    /** Text handed to the model, always wrapped as untrusted by the orchestrator. */
    val content: String,
    val code: ErrorCode = if (ok) ErrorCode.NONE else ErrorCode.INTERNAL,
    /** Set when a preview was produced but nothing was written. */
    val preview: String? = null,
    /** Id of an artifact this call created, e.g. a pending patch proposal. */
    val artifactId: String? = null,
) {
    /**
     * Bytes the model will receive, counted against the task budget.
     * Computed once, on demand: large tool output should not be encoded twice.
     */
    val contentBytes: Int by lazy(LazyThreadSafetyMode.NONE) {
        content.toByteArray(Charsets.UTF_8).size
    }

    companion object {
        fun error(
            message: String,
            code: ErrorCode = ErrorCode.INTERNAL,
            summary: String = message,
        ) = ToolResult(false, summary, "Error: $message", code)
    }
}

interface Tool {
    val spec: ToolSpec

    /** Bumped whenever the schema or behaviour changes, so old traces stay readable. */
    val version: String get() = "1"

    val tier: Tier

    /** Cancellation deadline for one call. The orchestrator also enforces it. */
    val timeoutMs: Long get() = 30_000

    /** Arguments larger than this are rejected before parsing. */
    val maxArgumentBytes: Int get() = 16_000

    suspend fun run(args: JsonObject): ToolResult
}

/** A tool that can show what it would do before doing it. */
interface Previewable {
    suspend fun preview(args: JsonObject): String
}

/** Thrown when a tool needs a grant the user has not given. */
class ToolUnavailableException(message: String) : IllegalStateException(message)

/**
 * One-time permission for a write, bound to exact arguments and file content.
 *
 * The blueprint's correction: generating a patch must not be the same act as
 * applying it. A token is issued only after the user approves a specific
 * preview, records the hash of the file it was approved against, and is
 * consumed on first use. A generic "yes" cannot authorise a later, different
 * write.
 */
data class ApprovalToken(
    val id: String,
    val tool: String,
    val argsHash: String,
    val targetPath: String,
    val baseFileHash: String?,
    val issuedAt: Long,
    val expiresAt: Long,
)

/**
 * Holds the approval id the UI just issued, for the duration of one tool call.
 *
 * A lambda would be tidier, but the tool is constructed once at app start and
 * the approval arrives much later, so the holder is the honest shape.
 */
class ApprovalContext {
    @Volatile
    var current: String? = null
}

/** In-memory, one-shot token store. Nothing is persisted: an approval does not
 *  survive a process restart, which is the safe default. */
class ApprovalTokenStore {

    private val tokens = mutableMapOf<String, ApprovalToken>()
    private val consumed = mutableSetOf<String>()

    @Synchronized
    fun issue(token: ApprovalToken): ApprovalToken {
        tokens[token.id] = token
        return token
    }

    /** Returns the token only if it exists, is unexpired, unconsumed and matches. */
    @Synchronized
    fun consume(id: String, tool: String, argsHash: String, currentFileHash: String?): Verdict {
        if (id in consumed) return Verdict.AlreadyUsed
        val token = tokens[id] ?: return Verdict.Unknown
        if (System.currentTimeMillis() > token.expiresAt) return Verdict.Expired
        if (token.tool != tool) return Verdict.WrongTool
        if (token.argsHash != argsHash) return Verdict.ArgsChanged
        if (token.baseFileHash != null && currentFileHash != null &&
            token.baseFileHash != currentFileHash
        ) {
            return Verdict.FileChanged
        }
        consumed += id
        tokens.remove(id)
        return Verdict.Valid
    }

    @Synchronized
    fun clear() {
        tokens.clear()
        consumed.clear()
    }

    sealed interface Verdict {
        data object Valid : Verdict
        data object Unknown : Verdict
        data object AlreadyUsed : Verdict
        data object Expired : Verdict
        data object WrongTool : Verdict
        data object ArgsChanged : Verdict
        data object FileChanged : Verdict

        val reason: String
            get() = when (this) {
                Valid -> "valid"
                Unknown -> "no approval was issued for this action"
                AlreadyUsed -> "this approval was already used"
                Expired -> "the approval expired"
                WrongTool -> "the approval was for a different tool"
                ArgsChanged -> "the arguments changed after approval"
                FileChanged -> "the file changed after the preview"
            }
    }
}

/** Stable hash of a JSON argument object, used to bind an approval to arguments. */
object ArgHash {
    fun of(tool: String, argsJson: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(tool.toByteArray())
        digest.update(0)
        // Sort keys so key order in model output cannot break the binding.
        digest.update(canonical(argsJson).toByteArray())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Key order must not matter, so objects are rebuilt with sorted keys at
     * every level. `JsonObject.toString()` preserves insertion order, which
     * would let the model defeat an approval by reordering the same arguments.
     */
    private fun canonical(json: String): String = runCatching {
        canonicalise(kotlinx.serialization.json.Json.parseToJsonElement(json)).toString()
    }.getOrDefault(json.trim())

    private fun canonicalise(
        element: kotlinx.serialization.json.JsonElement,
    ): kotlinx.serialization.json.JsonElement = when (element) {
        is kotlinx.serialization.json.JsonObject ->
            kotlinx.serialization.json.JsonObject(
                element.entries
                    .sortedBy { it.key }
                    .associate { it.key to canonicalise(it.value) },
            )

        is kotlinx.serialization.json.JsonArray ->
            kotlinx.serialization.json.JsonArray(element.map { canonicalise(it) })

        else -> element
    }
}
