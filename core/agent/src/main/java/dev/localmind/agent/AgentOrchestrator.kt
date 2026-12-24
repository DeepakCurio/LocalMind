package dev.localmind.agent

import dev.localmind.data.audit.AuditRepository
import dev.localmind.data.settings.AppSettings
import dev.localmind.inference.ChatMessage
import dev.localmind.inference.Chunk
import dev.localmind.inference.InferenceEngine
import dev.localmind.inference.SamplingParams
import dev.localmind.inference.Stats
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.ApprovalContext
import dev.localmind.tools.ApprovalTokenStore
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import dev.localmind.tools.filesystem.PatchEngine
import dev.localmind.tools.filesystem.ProposalStore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

data class AgentConfig(
    val settings: AppSettings,
    val history: List<ChatMessage> = emptyList(),
    val blocks: List<ContextBlock> = emptyList(),
    val memory: List<Pair<String, String>> = emptyList(),
    /**
     * How long an answer may be.
     *
     * This used to be a flat 1024, which is about 60 lines of Kotlin — so any
     * file the model wrote was cut off mid-statement. It is now half the context
     * window, floored at 1024 and capped at 4096: a long answer needs the context
     * to hold it, so the two are not independent.
     */
    val maxTokens: Int = (settings.contextSize / 2).coerceIn(1024, 4096),
    val temperature: Float = settings.temperature,
    val thinkingEnabled: Boolean = settings.thinkingEnabled,
    val contextBudget: Int = settings.contextSize,
    /**
     * The repository's `AGENTS.md`, already bounded by ProjectInstructions.
     *
     * It is a separate field rather than a ContextBlock the caller adds, so the
     * trust rule lives in one place: it is prepended as untrusted data and can
     * never be mistaken for the system instruction.
     */
    val projectInstructions: String? = null,
)

/**
 * The task orchestrator.
 *
 * States: UNDERSTAND -> INSPECT -> PLAN -> (AWAIT_APPROVAL) -> EXECUTE -> VERIFY
 * -> COMPLETE, with named failure states. It owns the budgets, validates every
 * tool call, asks the [Approver] when the policy gate says so, and applies a
 * patch itself after the user approves it — the model never gets to call the
 * write path on its own.
 */
class AgentOrchestrator(
    private val engine: InferenceEngine,
    private val registry: ToolRegistry,
    private val gate: PolicyGate,
    private val assembler: ContextAssembler,
    private val audit: AuditRepository,
    private val validator: ToolCallValidator,
    private val patches: PatchEngine,
    private val proposals: ProposalStore,
    private val approvalContext: ApprovalContext,
    private val tokens: ApprovalTokenStore,
    private val verifier: ResultVerifier,
    /** Pauses between rounds while the phone is too hot; never unloads the model. */
    private val thermal: dev.localmind.data.device.ThermalGate = dev.localmind.data.device.NoThermalGate,
) {

    private val json = Json { ignoreUnknownKeys = true }

    fun stream(
        prompt: String,
        config: AgentConfig,
        approver: Approver,
    ): Flow<AgentEvent> = channelFlow {
        if (!engine.isLoaded) {
            send(AgentEvent.Failure("No model is loaded. Open Models and load one first.", AgentState.MODEL_ERROR))
            close()
            return@channelFlow
        }

        val plan = TaskPlanner.plan(prompt, config.settings.toolRoundsOrdinary, config.settings.toolRoundsComplex)
        val budget = BudgetManager(maxRounds = plan.maxRounds)
        var state = AgentState.IDLE
        val checks = mutableListOf<ResultVerifier.Check>()

        // A transition that the state machine does not allow is a bug in the
        // loop. It is reported and refused, never applied: silently moving to
        // COMPLETE from an unrelated state is how a failed task looks finished.
        suspend fun moveTo(next: AgentState, detail: String = "") {
            if (state == next) return
            if (!state.canMoveTo(next)) {
                send(
                    AgentEvent.StateChanged(
                        state,
                        "refused transition ${state.name} -> ${next.name}${if (detail.isBlank()) "" else " ($detail)"}",
                    ),
                )
                return
            }
            state = next
            send(AgentEvent.StateChanged(next, detail))
        }

        moveTo(AgentState.UNDERSTAND)
        send(AgentEvent.PlanReady(plan))

        moveTo(AgentState.INSPECT)
        // Project instructions come first, as data. The system prompt already
        // says it cannot grant anything.
        val blocks = buildList {
            config.projectInstructions?.takeIf { it.isNotBlank() }?.let {
                add(ContextBlock(label = "Project instructions", text = it, source = "AGENTS.md"))
            }
            // One procedure, when the request matches one. It is text in the
            // prompt: it cannot add a tool or widen a path.
            SkillRegistry.select(prompt, plan.kind)?.let {
                add(ContextBlock(label = it.title, text = SkillRegistry.block(it), source = "skill:${it.id}"))
            }
            // A worked example of the loop, for the two kinds a small model most
            // often skips steps on.
            TrajectoryExamples.forKind(plan.kind)?.let {
                add(ContextBlock(label = "Example", text = it, source = "example:trajectory"))
            }
            addAll(config.blocks)
        }

        val assembled = assembler.build(
            userPrompt = prompt,
            history = config.history,
            blocks = blocks,
            memory = config.memory,
            tools = registry.specs(plan.allowedTools),
            thinkingEnabled = config.thinkingEnabled,
            // The prompt keeps room for the whole answer, not a fixed 600.
            answerReserve = minOf(config.maxTokens, config.contextBudget / 2),
            contextBudget = config.contextBudget,
            workspaceSelected = !config.settings.workspaceUri.isNullOrBlank(),
            modelName = config.settings.activeModelFile?.substringAfterLast('/').orEmpty(),
        )
        val messages = assembled.messages.toMutableList()
        val params = SamplingParams(temperature = config.temperature, maxTokens = config.maxTokens)

        moveTo(AgentState.PLAN, "planning ${plan.kind.name.lowercase()} task")

        var refusalRetried = false
        var finalAnswer: String? = null
        var lastStats = Stats()

        while (true) {
            // Hot phone: wait, do not stop. The run resumes by itself once the
            // battery has cooled; the model stays loaded the whole time.
            budget.pause()
            try {
                thermal.awaitCool { temp ->
                    send(
                        AgentEvent.StateChanged(
                            state,
                            "Phone is ${temp.toInt()}°C — paused until it cools. The model stays loaded.",
                        ),
                    )
                }
            } finally {
                // The deadline counts working time, not waiting for the phone to cool.
                budget.resume()
            }

            when (val grant = budget.beginRound()) {
                is BudgetManager.Grant.Exhausted -> {
                    send(AgentEvent.Retrying(grant.reason))
                    messages += ChatMessage(
                        ChatMessage.USER,
                        "${grant.reason} Answer now with what you have. Do not call another tool.",
                    )
                    val forced = generate(messages, emptyList(), params) { send(it) }
                    if (forced.failure == null) {
                        finalAnswer = forced.text.trim()
                        lastStats = forced.stats
                    }
                    moveTo(AgentState.BUDGET_EXCEEDED, grant.reason)
                    break
                }

                BudgetManager.Grant.Allowed -> Unit
            }

            send(AgentEvent.RoundStarted(budget.rounds, plan.maxRounds))
            // The round number already travels in RoundStarted; repeating it in the
            // state detail only duplicated the line the screen draws from that.
            moveTo(AgentState.EXECUTE)

            val specs = registry.specs(plan.allowedTools)
            val result = generate(messages, specs, params) { send(it) }

            if (result.failure != null) {
                send(AgentEvent.Failure(result.failure, AgentState.MODEL_ERROR))
                state = AgentState.MODEL_ERROR
                break
            }

            val call = result.toolCall
            if (call == null) {
                // Plain answer. One cheap retry if it opens with a refusal.
                if (!refusalRetried && RefusalDetector.isRefusal(result.text)) {
                    refusalRetried = true
                    send(AgentEvent.Retrying("That answer opened with a refusal, asking once more"))
                    messages += ChatMessage(ChatMessage.USER, RefusalDetector.rephrase(prompt))
                    val retry = generate(messages, specs, params) { send(it) }
                    if (retry.failure == null && retry.toolCall == null && retry.text.isNotBlank()) {
                        finalAnswer = retry.text.trim()
                        lastStats = retry.stats
                        break
                    }
                }
                finalAnswer = result.text.trim()
                lastStats = result.stats
                break
            }

            // --- a tool call ------------------------------------------------
            when (val toolGrant = budget.beginToolCall()) {
                is BudgetManager.Grant.Exhausted -> {
                    send(AgentEvent.Retrying(toolGrant.reason))
                    messages += ChatMessage(ChatMessage.USER, "${toolGrant.reason} Answer now, no tools.")
                    val forced = generate(messages, emptyList(), params) { send(it) }
                    if (forced.failure == null) {
                        finalAnswer = forced.text.trim()
                        lastStats = forced.stats
                    }
                    moveTo(AgentState.BUDGET_EXCEEDED, toolGrant.reason)
                    break
                }

                BudgetManager.Grant.Allowed -> Unit
            }

            send(AgentEvent.ToolRequested(call.name, call.argumentsJson))

            val tool = registry.find(call.name)
            if (tool != null && tool.spec.name !in plan.allowedTools) {
                send(
                    AgentEvent.ToolFinished(
                        call.name, false,
                        "${call.name} is not available for this task", 0, ErrorCode.BLOCKED,
                    ),
                )
                messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                messages += ChatMessage(
                    ChatMessage.USER,
                    toolErrorBlock(call.name, "${call.name} is not available for this kind of task."),
                )
                continue
            }

            // strict schema validation before anything runs
            when (val verdict = if (tool != null) validator.validate(tool, call.argumentsJson) else ToolCallValidator.Verdict.Invalid("Unknown tool")) {
                is ToolCallValidator.Verdict.Invalid -> {
                    if (!budget.allowRetry(call.name, call.fingerprint)) {
                        send(AgentEvent.Failure("The model could not form a valid ${call.name} call.", AgentState.TOOL_ERROR))
                        state = AgentState.TOOL_ERROR
                        break
                    }
                    send(AgentEvent.ToolFinished(call.name, false, verdict.reason, 0, ErrorCode.INVALID_ARGS))
                    messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                    messages += ChatMessage(ChatMessage.USER, toolErrorBlock(call.name, verdict.reason))
                    continue
                }

                ToolCallValidator.Verdict.Valid -> Unit
            }

            val args = parseArgs(call)
            val decision = gate.decide(tool, call, args, config.settings)

            when (decision) {
                is PolicyGate.Decision.Deny -> {
                    audit.record(call.name, call.argumentsJson, decision.reason, "deny", false, decision.reason)
                    send(AgentEvent.ToolFinished(call.name, false, decision.reason, 0, ErrorCode.BLOCKED))
                    messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                    messages += ChatMessage(ChatMessage.USER, toolErrorBlock(call.name, decision.reason))
                    continue
                }

                is PolicyGate.Decision.Retry -> {
                    if (!budget.allowRetry(call.name, call.fingerprint)) {
                        send(AgentEvent.Failure("The model kept sending an invalid call.", AgentState.TOOL_ERROR))
                        state = AgentState.TOOL_ERROR
                        break
                    }
                    send(AgentEvent.ToolFinished(call.name, false, decision.reason, 0, ErrorCode.INVALID_ARGS))
                    messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                    messages += ChatMessage(ChatMessage.USER, toolErrorBlock(call.name, decision.reason))
                    continue
                }

                is PolicyGate.Decision.AskUser -> {
                    moveTo(AgentState.AWAIT_APPROVAL, decision.reason)
                    send(AgentEvent.ConfirmRequested(call, decision.reason, decision.risk))
                    val approved = approver.confirm(call, decision.reason, decision.risk)
                    if (!approved) {
                        audit.record(call.name, call.argumentsJson, "declined", "user_declined", false, "User declined")
                        send(AgentEvent.ToolFinished(call.name, false, "You declined", 0, ErrorCode.PERMISSION))
                        messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
                        messages += ChatMessage(
                            ChatMessage.USER,
                            toolErrorBlock(call.name, "The user declined. Do not try this again."),
                        )
                        moveTo(AgentState.EXECUTE, "continuing without that action")
                        continue
                    }
                    moveTo(AgentState.EXECUTE, "approved")
                }

                PolicyGate.Decision.Allow -> Unit
            }

            // --- execute ----------------------------------------------------
            if (tool == null) {
                send(AgentEvent.Failure("Unknown tool: ${call.name}", AgentState.TOOL_ERROR))
                state = AgentState.TOOL_ERROR
                break
            }
            val target = tool

            val started = System.currentTimeMillis()
            val outcome = withTimeoutOrNull(target.timeoutMs) { target.runGuarded(args) }
                ?: ToolResult.error("${call.name} timed out after ${target.timeoutMs} ms", ErrorCode.TIMEOUT)
            val elapsed = System.currentTimeMillis() - started

            audit.record(
                tool = call.name,
                args = call.argumentsJson,
                result = outcome.content,
                decision = decisionName(decision),
                ok = outcome.ok,
                summary = outcome.summary,
            )
            budget.recordOutput(outcome.contentBytes)
            send(
                AgentEvent.ToolFinished(
                    call.name, outcome.ok, outcome.summary, elapsed, outcome.code,
                ),
            )

            // --- patch approval --------------------------------------------
            var effective = outcome
            val proposalId = outcome.artifactId
            val preview = outcome.preview
            if (proposalId != null && preview != null && call.name == "patch_preview") {
                val proposal = proposals.get(proposalId)
                moveTo(AgentState.AWAIT_APPROVAL, "patch ready for review")
                send(AgentEvent.PreviewRequested(proposalId, proposal?.path ?: "", preview))

                val approved = approver.approvePatch(proposalId, proposal?.path ?: "", preview)
                if (approved && proposal != null) {
                    moveTo(AgentState.EXECUTE, "applying the approved patch")
                    val token = gate.issueApproval(
                        toolName = "patch_apply",
                        argsJson = """{"proposal_id":"$proposalId"}""",
                        targetPath = proposal.path,
                        baseFileHash = proposal.baseHash,
                    )
                    approvalContext.current = token.id
                    val applyTool = registry.find("patch_apply")
                    val applied = if (applyTool != null) {
                        withTimeoutOrNull(applyTool.timeoutMs) {
                            applyTool.runGuarded(
                                json.parseToJsonElement("""{"proposal_id":"$proposalId"}""") as JsonObject,
                            )
                        } ?: ToolResult.error("patch_apply timed out", ErrorCode.TIMEOUT)
                    } else {
                        ToolResult.error("patch_apply is not registered", ErrorCode.INTERNAL)
                    }
                    approvalContext.current = null

                    audit.record(
                        tool = "patch_apply",
                        args = """{"proposal_id":"$proposalId"}""",
                        result = applied.content,
                        decision = "user_approved",
                        ok = applied.ok,
                        summary = applied.summary,
                    )
                    send(AgentEvent.ToolFinished("patch_apply", applied.ok, applied.summary, 0, applied.code))

                    val actualHash = runCatching { patches.fileHash(proposal.path) }.getOrNull()
                    checks += verifier.verifyFileWrite(
                        proposal.path,
                        PatchEngine.sha256(proposal.newContent.toByteArray()),
                        actualHash,
                    )
                    effective = applied
                } else {
                    send(AgentEvent.ToolFinished("patch_apply", false, "You did not apply the patch", 0, ErrorCode.PERMISSION))
                    effective = ToolResult(
                        ok = false,
                        summary = "Patch not applied",
                        content = "The user did not approve this patch. Nothing was written.",
                        code = ErrorCode.PERMISSION,
                    )
                }
            }

            if (call.name in setOf("build_project", "run_tests", "lint_project")) {
                checks += verifier.verifyExecution(
                    dev.localmind.tools.execution.ExecutionResult(
                        jobId = "n/a",
                        state = if (effective.ok) dev.localmind.tools.execution.JobState.SUCCEEDED
                        else if (effective.code == ErrorCode.UNAVAILABLE) dev.localmind.tools.execution.JobState.UNAVAILABLE
                        else dev.localmind.tools.execution.JobState.FAILED,
                        exitCode = if (effective.ok) 0 else null,
                        stdout = effective.content,
                        stderr = "",
                        timedOut = effective.code == ErrorCode.TIMEOUT,
                        cancelled = effective.code == ErrorCode.CANCELLED,
                        backend = "reported",
                        durationMs = elapsed,
                    ),
                )
            }

            messages += ChatMessage(ChatMessage.ASSISTANT, rawToolCall(call))
            messages += ChatMessage(
                ChatMessage.USER,
                toolResultBlock(call.name, effective.ok, effective.content),
            )
            // Tool output grows the prompt every round. Without this the loop
            // overruns the context and the engine silently drops the oldest
            // tokens — including the system prompt.
            trimToBudget(messages, config) { event -> send(event) }
        }

        // --- verify and finish ---------------------------------------------
        // Only a run that got as far as EXECUTE has a result to verify. A
        // failure state is terminal and cannot move to VERIFY, so calling
        // moveTo unconditionally reported "refused transition" as an event on
        // every failed task — noise on a path that is working as designed.
        if (state.canMoveTo(AgentState.VERIFY)) moveTo(AgentState.VERIFY)
        val report = ResultVerifier.Report(checks)
        val answer = finalAnswer ?: "I could not finish this task."
        val claims = verifier.claimsTestsPassed(answer)

        val verification = when {
            report.verified && !report.hasFailure -> report.summary()
            claims && report.checks.isEmpty() ->
                "The answer says tests or a build passed, but no job was executed in this task. Treat that claim as unverified."
            report.checks.isEmpty() -> "Nothing was executed or changed, so nothing is verified."
            else -> report.summary()
        }

        send(AgentEvent.Answer(answer, lastStats, verification, report.verified && !report.hasFailure))

        if (!state.isTerminal || state == AgentState.VERIFY) {
            if (state != AgentState.BUDGET_EXCEEDED && state != AgentState.MODEL_ERROR &&
                state != AgentState.TOOL_ERROR
            ) {
                moveTo(AgentState.COMPLETE)
            }
        }

        send(
            AgentEvent.Finished(
                TaskOutcome(
                    state = state,
                    reason = verification,
                    rounds = budget.rounds,
                    toolCalls = budget.toolCalls,
                    bytesReturned = budget.outputBytesUsed,
                    elapsedMs = budget.elapsedMs(),
                ),
            ),
        )
        close()
    }

    // -----------------------------------------------------------------------

    private data class GenResult(
        val text: String,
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
        var toolCall: ToolCall? = null
        var stats = Stats()
        var failure: String? = null

        engine.chat(messages, tools, params).collect { chunk ->
            when (chunk) {
                is Chunk.Token -> {
                    text.append(chunk.text)
                    onEvent(AgentEvent.Token(chunk.text))
                }
                is Chunk.Reasoning -> onEvent(AgentEvent.Reasoning(chunk.text))
                is Chunk.ToolCall -> toolCall = ToolCall(chunk.name, chunk.argumentsJson)
                is Chunk.Done -> stats = chunk.stats
                is Chunk.Failure -> failure = chunk.message
            }
        }
        return GenResult(text.toString(), toolCall, stats, failure)
    }

    /**
     * Drops the oldest tool results until the conversation fits the budget.
     * The system prompt and the user's own messages are never dropped.
     */
    private suspend fun trimToBudget(
        messages: MutableList<ChatMessage>,
        config: AgentConfig,
        send: suspend (AgentEvent) -> Unit,
    ) {
        val budget = config.contextBudget - minOf(config.maxTokens, config.contextBudget / 2)
        fun total(): Int = messages.sumOf { engine.countTokens(it.content) }

        var guard = 0
        while (total() > budget && guard++ < 40) {
            val index = messages.indexOfFirst { it.role == ChatMessage.USER && it.content.startsWith("{") }
            if (index <= 0) break
            messages.removeAt(index)
        }
        if (total() > budget) {
            send(
                AgentEvent.StateChanged(
                    AgentState.EXECUTE,
                    "context is full; answering with what fits",
                ),
            )
        }
    }

    private fun parseArgs(call: ToolCall): JsonObject =
        runCatching { json.parseToJsonElement(call.argumentsJson) as JsonObject }
            .getOrElse { JsonObject(emptyMap()) }

    private fun rawToolCall(call: ToolCall): String =
        """<tool_call>{"name": "${call.name}", "arguments": ${call.argumentsJson}}</tool_call>"""

    private fun toolResultBlock(name: String, ok: Boolean, content: String): String =
        UntrustedContent.toolResult(name, ok, content)

    private fun toolErrorBlock(name: String, reason: String): String =
        UntrustedContent.toolError(name, reason)

    private fun decisionName(decision: PolicyGate.Decision): String = when (decision) {
        PolicyGate.Decision.Allow -> "allow"
        is PolicyGate.Decision.AskUser -> "user_approved"
        is PolicyGate.Decision.Deny -> "deny"
        is PolicyGate.Decision.Retry -> "retry"
    }
}
