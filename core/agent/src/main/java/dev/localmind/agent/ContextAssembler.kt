package dev.localmind.agent

import dev.localmind.inference.ChatMessage
import dev.localmind.inference.InferenceEngine
import dev.localmind.inference.ToolSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Text the user attached to a turn: a file they opened, a page they read. */
data class ContextBlock(val label: String, val text: String, val source: String)

data class AssembledContext(
    val messages: List<ChatMessage>,
    val estimatedTokens: Int,
    val usedExactCounter: Boolean,
    val droppedHistoryMessages: Int,
    val droppedBlocks: Int,
)

/**
 * Builds the message list for one turn inside a fixed token budget.
 *
 * Fixes from the blueprint's audit: the tool schemas are measured, not assumed;
 * the counter uses the model's tokenizer when one is loaded and a pessimistic
 * estimate otherwise; and the response reserve is subtracted before anything
 * else is allocated.
 *
 * Sacrifice order: attached context, then the oldest history. The system prompt
 * is never dropped — a model that loses it stops using tools, which looks like a
 * capability failure and is actually our bug.
 */
class ContextAssembler(
    private val engine: InferenceEngine,
    /**
     * Fallback only. The real budget is the configured context window, passed
     * per call: the assembler used to be built with a hardcoded 2048 while the
     * UI offered 4096 and 8192, so the prompt was planned against half the
     * window the engine had actually been loaded with.
     */
    private val budget: Int = 2048,
) {

    fun build(
        userPrompt: String,
        history: List<ChatMessage>,
        blocks: List<ContextBlock>,
        memory: List<Pair<String, String>>,
        tools: List<ToolSpec>,
        thinkingEnabled: Boolean,
        answerReserve: Int = 600,
        /** The engine's actual context window. Never larger than what was loaded. */
        contextBudget: Int = budget,
        /** True when a project folder is granted. The model must not ask for a path. */
        workspaceSelected: Boolean = false,
        /** The model file in use, e.g. Qwen3.5-2B-heretic-Q4_K_M.gguf. */
        modelName: String = "",
    ): AssembledContext {
        var exact = false
        fun count(text: String): Int {
            val (tokens, isExact) = engine.let {
                val exactValue = runCatching { it.countTokens(text) }.getOrDefault(-1)
                if (exactValue > 0) exactValue to true
                else dev.localmind.inference.TokenCounter.estimate(text) to false
            }
            exact = exact || isExact
            return tokens
        }

        val system = systemPrompt(memory, thinkingEnabled, workspaceSelected, modelName)
        val systemTokens = count(system)
        val schemaTokens = tools.sumOf { count(it.name) + count(it.description) + count(it.schemaJson) }
        val promptTokens = count(userPrompt)

        // An attachment the user picked is not optional context: it is the thing
        // they asked about. The old maths reserved half the window for the answer
        // first and then split the remainder, so with a real tool schema
        // `available` collapsed to its 300-token floor and every attached file was
        // dropped — the model was answering "I cannot read files" while the file
        // sat in the request.
        val usable = (contextBudget - systemTokens - schemaTokens).coerceAtLeast(300)
        val answerRoom = minOf(answerReserve, usable / 3)
        val available = (usable - answerRoom).coerceAtLeast(200)

        // Attachments get a guaranteed half of what is left, and never less than
        // 400 tokens when one is present.
        val contextShare = if (blocks.isEmpty()) {
            (available - promptTokens).coerceAtLeast(0) / 2
        } else {
            ((available - promptTokens) / 2).coerceAtLeast(minOf(400, available / 2))
        }

        // 1. attached context, newest first
        var blockBudget = contextShare
        val keptBlocks = mutableListOf<String>()
        var droppedBlocks = 0
        for (block in blocks.asReversed()) {
            if (blockBudget < 100) {
                droppedBlocks++
                continue
            }
            val text = block.text.take(blockBudget * 3)
            val tokens = count(text)
            if (tokens <= blockBudget) {
                keptBlocks.add(0, wrap(block, text))
                blockBudget -= tokens
            } else {
                droppedBlocks++
            }
        }

        // 2. history, newest first
        var historyBudget = available - promptTokens - (contextShare - blockBudget)
        val keptHistory = mutableListOf<ChatMessage>()
        var dropped = 0
        for (message in history.asReversed()) {
            val tokens = count(message.content)
            if (tokens > historyBudget || historyBudget <= 0) {
                dropped++
                continue
            }
            keptHistory.add(0, message)
            historyBudget -= tokens
        }

        val messages = buildList {
            add(ChatMessage(ChatMessage.SYSTEM, system))
            addAll(keptHistory)
            for (block in keptBlocks) add(ChatMessage(ChatMessage.USER, block))
            add(ChatMessage(ChatMessage.USER, userPrompt))
        }

        return AssembledContext(
            messages = messages,
            estimatedTokens = messages.sumOf { count(it.content) } + schemaTokens,
            usedExactCounter = exact,
            droppedHistoryMessages = dropped,
            droppedBlocks = droppedBlocks,
        )
    }

    /**
     * Deliberately short, and free of policy theatre. Permissions are enforced in
     * code; a long safety lecture in the prompt only makes the model hedge.
     */
    private fun systemPrompt(
        memory: List<Pair<String, String>>,
        thinkingEnabled: Boolean,
        workspaceSelected: Boolean,
        modelName: String,
    ): String =
        buildString {
            appendLine("You are LocalMind, a coding agent running entirely on this phone. No code or prompt leaves the device.")
            // The model was refusing questions about the world ("main koi specific
            // information nahi bata sakta") because nothing told it who it is or
            // that it may look things up.
            if (modelName.isNotBlank()) {
                appendLine("The model answering is $modelName, running locally through llama.cpp. " +
                    "You have no internet of your own: your knowledge stops at your training data.")
            }
            appendLine("For anything that changes — latest models, prices, releases, news — call web_search " +
                "before answering. Do not guess and do not refuse a question you can search for.")
            appendLine("You may answer questions about yourself and about this app: your model, your context " +
                "size, your tools, what you can read, and what needs the user's approval.")
            // The workspace state is a fact about the app, so it belongs in the
            // prompt. Without it a 2B model improvises "tell me the project
            // folder" — the folder picker is in the app, and the user cannot
            // type a path the tools would accept anyway.
            // The two absolute roots the app may open on its own. A 2B model that
            // does not know this asks the user for a path instead of looking.
            appendLine("You can read and write these two folders without asking, by absolute path: " +
                "/storage/emulated/0/Download and /storage/emulated/0/LocalModel. " +
                "Anything outside them needs the user's approval.")
            if (workspaceSelected) {
                appendLine("A project folder is already granted to the app. Use fs_list and fs_search to see it. " +
                    "Never ask the user for a folder path.")
            } else {
                appendLine("No project folder is granted yet. You cannot read or write project files. " +
                    "If the request needs one, say in one sentence that the user should pick the folder in " +
                    "Settings → Workspace; never ask them to type a path, and do not repeat the request.")
            }
            // Date only, never the minute. The system prompt is the first thing
            // in every request, and a prompt that changes every minute can never
            // share a cached prefix — the engine re-processes the whole thing on
            // every turn, which is seconds of prefill on a phone. A stable prefix
            // is the precondition for any prefix caching at all.
            appendLine("Today is ${SimpleDateFormat("EEEE, d MMMM yyyy", Locale.ENGLISH).format(Date())}.")
            appendLine()
            appendLine("Working rules:")
            appendLine("- Inspect before you claim. Read the file; do not invent paths, symbols or line numbers.")
            appendLine("- Prefer one small, reviewable change over a rewrite.")
            appendLine("- Edits go through patch_preview. You cannot apply a patch yourself; the user approves it.")
            appendLine("- A test only counts as passed if a tool returned exit code 0. Otherwise say it was not run.")
            appendLine("- Answer in short sentences. Say plainly when you do not know.")
            appendLine("- " + UntrustedContent.SYSTEM_RULE)
            if (!thinkingEnabled) appendLine("- Reply directly. Do not write a thinking block.")
            if (memory.isNotEmpty()) {
                appendLine()
                appendLine("Known project facts:")
                for ((key, value) in memory.take(8)) {
                    appendLine("- $key: ${value.take(160)}")
                }
            }
        }

    private fun wrap(block: ContextBlock, text: String): String =
        UntrustedContent.attachment(block.label, block.source, text)
}
