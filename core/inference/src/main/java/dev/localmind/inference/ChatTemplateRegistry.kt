package dev.localmind.inference


/**
 * Which chat template the model will actually use.
 *
 * The template always comes from the GGUF itself — never a hardcoded string.
 * This registry only inspects it so the app can tell the user whether the model
 * understands tool calls natively, instead of guessing from the model name.
 */
object ChatTemplateRegistry {

    data class TemplateInfo(
        val source: String,
        val family: String,
        val supportsToolCalls: Boolean,
        val hasThinkingBlock: Boolean,
    )

    fun inspect(manifest: ModelManifest.Manifest): TemplateInfo {
        val template = manifest.chatTemplate
        if (template == null) {
            return TemplateInfo(
                source = "fallback",
                family = "plain",
                supportsToolCalls = false,
                hasThinkingBlock = false,
            )
        }
        val lower = template.lowercase()
        val family = when {
            lower.contains("qwen") -> "qwen"
            lower.contains("chatml") || lower.contains("<|im_start|>") -> "chatml"
            lower.contains("llama") -> "llama"
            lower.contains("gemma") -> "gemma"
            else -> "unknown"
        }
        return TemplateInfo(
            source = "gguf",
            family = family,
            supportsToolCalls = lower.contains("tool_call") || lower.contains("tools"),
            hasThinkingBlock = lower.contains("think"),
        )
    }
}
