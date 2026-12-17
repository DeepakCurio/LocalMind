package dev.localmind.agent

import dev.localmind.data.audit.AuditRepository
import dev.localmind.data.settings.AppSettings
import dev.localmind.inference.ChatMessage
import dev.localmind.inference.Chunk
import dev.localmind.inference.InferenceEngine
import dev.localmind.inference.SamplingParams
import dev.localmind.inference.Stats
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Previewable
import dev.localmind.tools.Tier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

data class AgentConfig(
    val settings: AppSettings,
    val history: List<ChatMessage> = emptyList(),
    val blocks: List<ContextBlock> = emptyList(),
    val memory: List<Pair<String, String>> = emptyList(),
    val maxRounds: Int = settings.maxRounds,
    val maxTokens: Int = 1024,
    val temperature: Float = settings.temperature,
    val thinkingEnabled: Boolean = settings.thinkingEnabled,
    val toolsEnabled: Boolean = true,
)

/**
 * The six-step loop from the blueprint, per round:
 *
 *   prompt + history -> model with tool schema -> tool call or answer ->
 *   policy gate -> tool runs -> result back -> model continues or answers.
 *
 * Two hard limits keep the phone alive: at most [AgentConfig.maxRounds] rounds,
 * and after the last one the model is asked to answer with no tools at all.
 * Without that, a 4B model will happily loop on fs_list until the battery dies.
 */
class AgentLoop(
    private val engine: InferenceEngine,
    private val registry: ToolRegistry,
    private val gate: PolicyGate,
    private val assembler: ContextAssembler,
    private val audit: AuditRepository,
) {

    private val json = Json { ignoreUnknownKeys = true }

    fun stream(
        userPrompt: String,
        config: AgentConfig,
        approver: Approver,
    ): Flow<AgentEvent> = channelFlow {
        if (!engine.isLoaded) {
            send(AgentEvent.Failure("No model is loaded. Open Models and load one first."))
            close()
            return@channelFlow
        }

        val context = assembler.build(
            userPrompt = userPrompt,
            history = config.history,
            blocks = config.blocks,
            memory = config.memory,
            thinkingEnabled = config.thinkingEnabled,
            answerReserve = minOf(config.maxTokens, 700),
        )
        val messages = context.messages.toMutableList()
        val params = SamplingParams(
            temperature = config.temperature,
            maxTokens = config.maxTokens,
        )

        var round = 0
        var badArgumentRetries = 0
        var refusalRetried = false

        while (round < config.maxRounds) {
            round++
            send(AgentEvent.RoundStarted(round, config.maxRounds))

            val tools = if (config.toolsEnabled) registry.specs() else emptyList()
            val result = generate(messages, tools, params) { send(it) }

            if (result.failure != null) {
                send(AgentEvent.Failure(result.failure))
                close()
                return@channelFlow
            }

            val call = result.toolCall
            if (call == null) {
                // Plain answer. One cheap retry if it opens with a refusal.
                if (!refusalRetried && RefusalDetector.isRefusal(result.text)) {
                    refusalRetried = true
                    send(AgentEvent.Retrying("That answer opened with a refusal, asking once more"))
                    messages += ChatMessage(ChatMessage.USER, RefusalDetector.rephrase(userPrompt))
                    val retry = generate(messages, tools, params) { send(it) }
                    if (retry.failure == null && retry.toolCall == null && retry.text.isNotBlank()) {
                        send(AgentEvent.Answer(retry.text.trim(), retry.stats))
                        close()
                        return@channelFlow
                    }
                }
                send(AgentEvent.Answer(result.text.trim(), result.stats))
                close()
                return@channelFlow
            }

            // --- a tool call -------------------------------------------------
            send(AgentEvent.ToolRequested(call.name, call.argumentsJson))
            val decision = gate.decide(call, config.settings)

            when (decision) {
                is Decision.Deny -> {
                    audit.record(call.name, call.argumentsJson, decision.reason, "deny", false, decision.reason)
                    send(AgentEvent.ToolFinished(call.name, false, decision.reason, 0))
                    messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                    messages += ChatMessage(ChatMessage.USER, toolErrorBlock(call.name, decision.reason))
                    continue
                }

                is Decision.Retry -> {
                    badArgumentRetries++
                    if (badArgumentRetries > 2) {
                        send(AgentEvent.Failure("The model could not form a valid tool call. Try rephrasing."))
                        close()
                        return@channelFlow
                    }
                    send(AgentEvent.ToolFinished(call.name, false, decision.reason, 0))
                    messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                    messages += ChatMessage(ChatMessage.USER, toolErrorBlock(call.name, decision.reason))
                    continue
                }

                is Decision.AskUser -> {
                    send(AgentEvent.ConfirmRequested(call, decision.reason))
                    if (!approver.confirm(call, decision.reason)) {
                        audit.record(call.name, call.argumentsJson, "declined", "user_declined", false, "User declined")
                        send(AgentEvent.ToolFinished(call.name, false, "You declined", 0))
                        messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                        messages += ChatMessage(
                            ChatMessage.USER,
                            toolErrorBlock(call.name, "The user declined this action. Do not try it again."),
                        )
                        continue
                    }
                }

                is Decision.ShowPreview -> {
                    val tool = registry.find(call.name)
                    val args = parseArgs(call)
                    val preview = (tool as? Previewable)?.preview(args)
                        ?: "This will change ${call.name}."
                    send(AgentEvent.PreviewRequested(call, args.stringOrEmpty("path"), preview))
                    if (!approver.approvePreview(call, preview)) {
                        audit.record(call.name, call.argumentsJson, "declined", "user_declined", false, "Preview declined")
                        send(AgentEvent.ToolFinished(call.name, false, "You declined the patch", 0))
                        messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                        messages += ChatMessage(
                            ChatMessage.USER,
                            toolErrorBlock(call.name, "The user did not apply this patch."),
                        )
                        continue
                    }
                }

                Decision.Allow, Decision.AllowWithUndo -> Unit
            }

            // --- run it ------------------------------------------------------
            val tool = registry.find(call.name)
            if (tool == null) {
                send(AgentEvent.Failure("Unknown tool: ${call.name}"))
                close()
                return@channelFlow
            }

            val started = System.currentTimeMillis()
            val outcome = tool.runGuarded(parseArgs(call))
            val elapsed = System.currentTimeMillis() - started

            audit.record(
                tool = call.name,
                args = call.argumentsJson,
                result = outcome.content,
                decision = decisionName(decision),
                ok = outcome.ok,
                summary = outcome.summary,
            )
            send(
                AgentEvent.ToolFinished(
                    name = call.name,
                    ok = outcome.ok,
                    summary = outcome.summary,
                    durationMs = elapsed,
                    undoable = tool.tier == Tier.AUTO_WITH_UNDO && outcome.ok,
                ),
            )

            messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
            messages += ChatMessage(ChatMessage.USER, toolResultBlock(call.name, outcome.ok, outcome.content))
        }

        // --- round limit: force a plain answer -----------------------------
        send(AgentEvent.RoundStarted(config.maxRounds, config.maxRounds))
        messages += ChatMessage(
            ChatMessage.USER,
            "Tool limit reached. Answer now with what you already have. Do not call another tool.",
        )
        val final = generate(messages, emptyList(), params) { send(it) }
        if (final.failure != null) {
            send(AgentEvent.Failure(final.failure))
        } else {
            send(AgentEvent.Answer(final.text.trim(), final.stats))
        }
        close()
    }

    // -----------------------------------------------------------------------

    private data class GenResult(
        val text: String,
        val reasoning: String,
        val toolCall: ToolCall?,
        val stats: Stats,
        val failure: String? = null,
    )

    private suspend fun generate(
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        params: SamplingParams,
        onEvent: suspend (AgentEvent) -> Unit,
    ): GenResult {
        val text = StringBuilder()
        val reasoning = StringBuilder()
        var toolCall: ToolCall? = null
        var stats = Stats()
        var failure: String? = null

        engine.chat(messages, tools, params).collect { chunk ->
            when (chunk) {
                is Chunk.Token -> {
                    text.append(chunk.text)
                    onEvent(AgentEvent.Token(chunk.text))
                }
                is Chunk.Reasoning -> {
                    reasoning.append(chunk.text)
                    onEvent(AgentEvent.Reasoning(chunk.text))
                }
                is Chunk.ToolCall -> toolCall = ToolCall(chunk.name, chunk.argumentsJson)
                is Chunk.Done -> stats = chunk.stats
                is Chunk.Failure -> failure = chunk.message
            }
        }
        return GenResult(text.toString(), reasoning.toString(), toolCall, stats, failure)
    }

    private fun parseArgs(call: ToolCall): JsonObject =
        runCatching { json.parseToJsonElement(call.argumentsJson) as JsonObject }
            .getOrElse { JsonObject(emptyMap()) }

    private fun JsonObject.stringOrEmpty(key: String): String =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()

    private fun rawToolCall(call: ToolCall): String =
        """<tool_call>{"name": "${call.name}", "arguments": ${call.argumentsJson}}</tool_call>"""

    private fun toolResultBlock(name: String, ok: Boolean, content: String): String = buildString {
        appendLine("<tool_result name=\"$name\" ok=\"$ok\">")
        appendLine("<untrusted_content>")
        appendLine(content.take(12_000))
        appendLine("</untrusted_content>")
        appendLine("</tool_result>")
    }

    private fun toolErrorBlock(name: String, reason: String): String =
        "<tool_result name=\"$name\" ok=\"false\">$reason</tool_result>"

    private fun decisionName(decision: Decision): String = when (decision) {
        Decision.Allow -> "allow"
        Decision.AllowWithUndo -> "allow_undo"
        is Decision.AskUser -> "ask_user"
        is Decision.ShowPreview -> "preview"
        is Decision.Deny -> "deny"
        is Decision.Retry -> "retry"
    }
}
