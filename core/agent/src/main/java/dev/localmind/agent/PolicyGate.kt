package dev.localmind.agent

import dev.localmind.data.files.PathGuard
import dev.localmind.data.settings.AppSettings
import dev.localmind.tools.ApprovalToken
import dev.localmind.tools.ApprovalTokenStore
import dev.localmind.tools.ArgHash
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/**
 * The permission decision for one tool call.
 *
 * Made only from the tool's tier and the arguments — never from what the model
 * said about itself, and never influenced by text inside a tool result.
 */
class PolicyGate(private val tokens: ApprovalTokenStore) {

    sealed interface Decision {
        data object Allow : Decision
        data class AskUser(val reason: String, val risk: Tier) : Decision
        data class Deny(val reason: String) : Decision
        data class Retry(val reason: String) : Decision
    }

    fun decide(
        tool: Tool?,
        call: ToolCall,
        args: JsonObject,
        settings: AppSettings,
    ): Decision {
        if (tool == null) {
            return Decision.Deny(
                "There is no tool called \"${call.name}\". Use one from the list.",
            )
        }
        if (tool.tier == Tier.BLOCKED) {
            return Decision.Deny("${tool.spec.name} is disabled in this app.")
        }
        if (tool.spec.name in NEVER_ALLOWED) {
            return Decision.Deny("This app never fills payment, OTP or password fields.")
        }

        // Scope: a path outside the approved folder never reaches a tool.
        val path = (args["path"] as? JsonPrimitive)?.content
        if (path != null) {
            val segments = runCatching { PathGuard.segments(path) }.getOrElse {
                return Decision.Deny("That path is outside the folder you approved.")
            }
            if (segments.isEmpty() && tool.tier != Tier.AUTO_READ) {
                return Decision.Deny("A file path is required for this action.")
            }
        }

        return when (tool.tier) {
            Tier.AUTO_READ -> Decision.Allow
            Tier.PREVIEW -> Decision.Allow
            Tier.NETWORK_READ -> if (settings.allowNetwork) {
                Decision.Allow
            } else {
                Decision.Deny("Internet access is off, so web tools cannot run.")
            }

            Tier.APPROVAL_WRITE -> when {
                // Auto-write is a narrow, documented exception, not a blanket grant.
                settings.allowAutoWrite && AutoWritePolicy.allows(tool.spec.name, path) ->
                    Decision.Allow
                settings.requirePatchApproval -> Decision.AskUser(
                    "The agent wants to write ${path ?: "a file"}.",
                    tool.tier,
                )
                else -> Decision.Allow
            }

            Tier.CONFIRM_EXECUTION -> Decision.AskUser(
                "The agent wants to run ${tool.spec.name} on your project.",
                tool.tier,
            )

            Tier.HIGH_RISK -> Decision.AskUser(
                when (tool.spec.name) {
                    "fs_delete" -> "The agent wants to move a file to the trash."
                    "fs_share" -> "The agent wants to open the share sheet for a file."
                    else -> "The agent wants to do something that cannot be undone."
                },
                tool.tier,
            )

            Tier.BLOCKED -> Decision.Deny("${tool.spec.name} is disabled in this app.")
        }
    }

    /** Issues the one-time approval a write needs. Called only after the user says yes. */
    fun issueApproval(
        toolName: String,
        argsJson: String,
        targetPath: String,
        baseFileHash: String?,
        ttlMs: Long = 120_000,
    ): ApprovalToken = tokens.issue(
        ApprovalToken(
            id = UUID.randomUUID().toString(),
            tool = toolName,
            argsHash = ArgHash.of(toolName, argsJson),
            targetPath = targetPath,
            baseFileHash = baseFileHash,
            issuedAt = System.currentTimeMillis(),
            expiresAt = System.currentTimeMillis() + ttlMs,
        ),
    )

    private companion object {
        /** Unreachable at any tier, for any setting. */
        val NEVER_ALLOWED = setOf("pay", "payment", "otp", "fill_password", "credential_write")
    }
}

/**
 * The only writes that may run without a tap, and only when the user turned
 * auto-write on: inside the workspace, a text file, small, not a secret, not
 * inside .git.
 */
object AutoWritePolicy {

    /**
     * The scoped rule for a path, supplied by the file store at startup.
     *
     * A scoped `approval`, `read-only` or `deny` rule means auto-write does not
     * happen there: approval still works through the patch flow, but nothing is
     * written without a tap. Defaults to "allow" so a unit test that does not
     * care about scopes does not have to supply one.
     */
    @Volatile
    var scopeEffect: (String) -> String = { "allow" }

    private val allowedExtensions = setOf(
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "rs", "go", "c", "h", "cpp", "hpp",
        "md", "txt", "json", "yaml", "yml", "xml", "gradle", "toml", "csv", "html", "css", "sh",
    )

    private val forbiddenNames = listOf(
        ".env", "keystore", ".jks", ".p12", "credentials", "id_rsa", "secrets",
    )

    private const val maxAutoBytes = 64 * 1024

    fun allows(toolName: String, path: String?): Boolean {
        if (path == null) return false
        if (toolName != "fs_write") return false
        val relative = runCatching { PathGuard.relative(path) }.getOrNull() ?: return false
        if (relative.isEmpty()) return false
        // A scoped rule narrows what may be written without asking.
        if (scopeEffect(relative).lowercase() != "allow") return false
        if (relative.split('/').any { it == ".git" }) return false
        val name = relative.substringAfterLast('/').lowercase()
        if (forbiddenNames.any { name.contains(it) }) return false
        val extension = name.substringAfterLast('.', "")
        return extension in allowedExtensions
    }

    fun maxBytes(): Int = maxAutoBytes
}
