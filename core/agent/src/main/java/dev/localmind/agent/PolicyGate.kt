package dev.localmind.agent

import dev.localmind.data.files.PathGuard
import dev.localmind.data.settings.AppSettings
import dev.localmind.tools.Tier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

sealed interface Decision {
    data object Allow : Decision
    /** Runs, but the UI must offer a 5 second undo. */
    data object AllowWithUndo : Decision
    data class ShowPreview(val reason: String) : Decision
    data class AskUser(val reason: String) : Decision
    data class Deny(val reason: String) : Decision
    /** Malformed call: the message goes back to the model as a correction. */
    data class Retry(val reason: String) : Decision
}

/**
 * The thirty lines that hold the whole safety model.
 *
 * Everything destructive or outbound passes through here, and the model cannot
 * argue its way past it: the decision is made from the tool's tier and the
 * arguments, never from what the model said about itself.
 */
class PolicyGate(private val registry: ToolRegistry) {

    private val json = Json { ignoreUnknownKeys = true }

    fun decide(call: ToolCall, settings: AppSettings): Decision {
        if (call.name == INVALID_CALL) {
            return Decision.Retry("That was not valid JSON. Reply with a single <tool_call> block containing name and arguments.")
        }

        val tool = registry.find(call.name)
            ?: return Decision.Deny("There is no tool called \"${call.name}\". Use one from the list.")

        val args = runCatching {
            json.parseToJsonElement(call.argumentsJson) as? JsonObject
                ?: return Decision.Retry("arguments must be a JSON object.")
        }.getOrElse {
            return Decision.Retry("arguments is not valid JSON: ${it.message}. Fix it and try once more.")
        }

        // Blocked outright, whatever the user's settings say.
        if (tool.tier == Tier.BLOCKED) {
            return Decision.Deny("${tool.spec.name} is disabled in this app.")
        }
        if (tool.spec.name in NEVER_ALLOWED) {
            return Decision.Deny("This app never fills payment, OTP or password fields.")
        }

        // Layer 3: scope. A path that leaves the approved folder never runs.
        val path = (args["path"] as? kotlinx.serialization.json.JsonPrimitive)?.content
        if (path != null) {
            runCatching { PathGuard.segments(path) }.onFailure {
                return Decision.Deny("That path is outside the folder you approved.")
            }
        }

        return when (tool.tier) {
            Tier.AUTO -> Decision.Allow
            Tier.AUTO_WITH_UNDO -> Decision.AllowWithUndo
            Tier.PREVIEW -> Decision.ShowPreview("This changes a file. Review the diff first.")
            Tier.CONFIRM -> when {
                tool.spec.name == "fs_delete" && !settings.confirmDelete -> Decision.Allow
                tool.spec.name == "fs_share" && !settings.confirmShare -> Decision.Allow
                else -> Decision.AskUser(reasonFor(tool.spec.name))
            }
            Tier.BLOCKED -> Decision.Deny("${tool.spec.name} is disabled in this app.")
        }
    }

    private fun reasonFor(tool: String): String = when (tool) {
        "fs_delete" -> "The model wants to move a file to the trash."
        "fs_share" -> "The model wants to open the share sheet for a file."
        "code_run" -> "The model wants to run a shell command in Termux."
        else -> "The model wants to use $tool."
    }

    private companion object {
        const val INVALID_CALL = "__invalid__"

        /** Never reachable, at any tier, for any user setting. */
        val NEVER_ALLOWED = setOf("pay", "payment", "otp", "fill_password", "credential_write")
    }
}
