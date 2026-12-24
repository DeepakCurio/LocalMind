package dev.localmind.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.agent.AgentConfig
import dev.localmind.data.files.FileStore
import dev.localmind.data.files.AllowedRoots
import dev.localmind.data.files.StorageAccess
import dev.localmind.data.files.ProjectInstructions
import dev.localmind.agent.AgentEvent
import dev.localmind.agent.AgentState
import dev.localmind.agent.Approver
import dev.localmind.agent.ContextBlock
import dev.localmind.agent.TaskPlanner
import dev.localmind.agent.ToolCall
import dev.localmind.data.db.ConversationEntity
import dev.localmind.data.db.MessageEntity
import dev.localmind.inference.ChatMessage
import dev.localmind.inference.LoadResult
import dev.localmind.inference.Stats
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Tier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class PendingConfirm(val call: ToolCall, val reason: String, val risk: Tier)
data class PendingPreview(val proposalId: String, val path: String, val preview: String)

data class ChatUiState(
    val rows: List<ChatRow> = emptyList(),
    val input: String = "",
    val streaming: Boolean = false,
    val agentState: AgentState = AgentState.IDLE,
    val round: Int = 0,
    val totalRounds: Int = 0,
    val taskKind: TaskPlanner.Kind? = null,
    val pendingConfirm: PendingConfirm? = null,
    val pendingPreview: PendingPreview? = null,
    val undoAvailable: Boolean = false,
    val error: String? = null,
    /** A transient, non-error line: "spec.pdf attached". */
    val notice: String? = null,
    val modelLabel: String = "no model",
    val modelPhase: String = "unloaded",
    val tokensPerSecond: Double = 0.0,
    val memoryFreeMb: Long = 0,
    val attachments: List<ContextBlock> = emptyList(),
    val verification: String? = null,
    val verified: Boolean = false,
    /** Saved conversations, newest first, for the drawer. */
    val conversations: List<ChatConversation> = emptyList(),
    /** Set when a project task arrived with no usable folder. Holds the message. */
    val needsFolderFor: String? = null,
    /** What the workspace looks like right now, from the file store. */
    val workspaceState: FileStore.WorkspaceState = FileStore.WorkspaceState.NONE,
    /** True when the folder is granted but has no files in it. */
    val workspaceEmpty: Boolean = false,
    val currentChatId: String = "",
    /** Installed models, for the composer's model menu. */
    val installedModels: List<String> = emptyList(),
    /**
     * The model's own thinking block on or off.
     *
     * This used to be a Low/Medium/High "effort" selector, which was a lie: the
     * 2B build has no effort parameter. What it does have is a reasoning block
     * that the GGUF's chat template emits, so the choice is two states, not
     * three numbers.
     */
    val thinking: Boolean = false,
    /**
     * The agent's own sentence about what it is doing right now, from the last
     * StateChanged event: "Phone is 44°C — paused until it cools", "context is
     * full; answering with what fits". It was emitted but never shown, so the
     * pause the loop was waiting on looked like a hang.
     */
    val statusDetail: String = "",
)

data class ChatConversation(val id: String, val title: String, val updatedAt: Long)

/**
 * Owns one conversation and the agent task running inside it.
 *
 * It is also the [Approver]: the orchestrator suspends on a deferred until the
 * user taps, and the answer is bound to the exact call that was shown.
 */
class ChatViewModel(
    private val container: AppContainer,
    private val appContext: android.content.Context,
) : ViewModel(), Approver {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var job: Job? = null
    private val tokenBuffer = StringBuilder()
    private var lastTokenFlush = 0L

    private fun flushTokens(assistantId: Long) {
        if (tokenBuffer.isEmpty()) return
        val chunk = tokenBuffer.toString()
        tokenBuffer.clear()
        lastTokenFlush = System.currentTimeMillis()
        updateAssistant(assistantId) { it.copy(text = it.text + chunk) }
    }

    private var confirmGate: CompletableDeferred<Boolean>? = null
    private var previewGate: CompletableDeferred<Boolean>? = null
    private var nextId = 1L

    init {
        // No model load at startup: it used to run here, so opening the app started
        // a 1.3 GB load (seconds of CPU and a hot phone) before the user had asked
        // for anything. The load happens in send(), on the first message. The
        // Models screen can still load one earlier if the user taps Load.
        viewModelScope.launch {
            container.attachments.collect { blocks -> _state.update { it.copy(attachments = blocks) } }
        }
        viewModelScope.launch { pollDevice() }
        viewModelScope.launch {
            container.conversations.observeAll().collect { list ->
                _state.update { state ->
                    state.copy(conversations = list.map { ChatConversation(it.id, it.title, it.updatedAt) })
                }
            }
        }
        viewModelScope.launch {
            // One-time cleanup for the rows the old behaviour left behind: a
            // "New chat" with no messages is not a conversation.
            runCatching {
                container.conversations.observeAll().first()
                    .filter { it.title == "New chat" }
                    .forEach { stale ->
                        if (container.messages.list(stale.id).isEmpty()) container.conversations.delete(stale.id)
                    }
            }
            // Opening the app always starts a new chat. The saved ones stay in
            // the drawer; nothing is restored over the composer.
            newChat()
        }
        viewModelScope.launch {
            container.settings.settings.collect { settings ->
                _state.update { it.copy(thinking = settings.thinkingEnabled) }
            }
        }
        viewModelScope.launch {
            // The model menu lists what is on disk; it refreshes when the
            // coordinator's state changes, which is when that can have changed.
            container.modelRuntime.state.collect { refreshInstalledModels() }
        }
    }

    private suspend fun pollDevice() {
        while (true) {
            val memory = container.probe.memory()
            val workspace = runCatching { container.files.workspaceState() }
                .getOrDefault(FileStore.WorkspaceState.NONE)
            // The coordinator, not the engine and not a setting: one answer to
            // "is a model loaded" for every screen.
            val runtime = container.modelRuntime.state.value
            _state.update {
                it.copy(
                    workspaceState = workspace,
                    memoryFreeMb = memory.availableMb,
                    modelLabel = if (runtime.isLoaded) {
                        runtime.fileName ?: "model loaded"
                    } else {
                        "no model"
                    },
                    modelPhase = runtime.state.name.lowercase(),
                    tokensPerSecond = container.engine.stats().tokensPerSecond,
                )
            }
            kotlinx.coroutines.delay(4000)
        }
    }

    /**
     * Restores the model the user last loaded, once, through the one coordinator.
     *
     * Idempotent: if the Models screen already loaded it, this is a no-op, and
     * the engine is never unloaded and reloaded to satisfy a second caller.
     */
    fun maybeLoadModel() {
        viewModelScope.launch {
            val settings = container.settings.current()
            val file = settings.activeModelFile?.takeIf { it.isNotBlank() } ?: return@launch
            if (!container.models.exists(file)) return@launch
            if (container.modelRuntime.state.value.isLoaded) return@launch

            when (val result = container.modelRuntime.load(file, settings.contextSize, settings.gpuLayers)) {
                is LoadResult.Failed -> _state.update { it.copy(error = result.reason) }
                else -> Unit
            }
        }
    }

    fun onInputChange(text: String) = _state.update { it.copy(input = text) }

    /**
     * Starts a fresh conversation.
     *
     * This writes nothing. It used to insert a "New chat" row immediately, so
     * every launch and every tap left an empty entry in the drawer — history that
     * recorded a chat the user never had. The row is created by [send] instead,
     * with the first message as its title.
     */
    fun newChat() {
        val id = "chat-${System.currentTimeMillis()}"
        _state.update {
            it.copy(
                currentChatId = id,
                rows = emptyList(),
                input = "",
                error = null,
                notice = null,
                verification = null,
                verified = false,
                statusDetail = "",
            )
        }
    }

    /** Opens a saved conversation and rebuilds its transcript. */
    fun openChat(id: String) {
        if (id == _state.value.currentChatId) return
        viewModelScope.launch {
            val rows = runCatching { container.messages.list(id) }.getOrDefault(emptyList())
                .mapNotNull { message ->
                    when (message.role) {
                        ChatMessage.USER -> ChatRow.User(nextId++, message.content)
                        ChatMessage.ASSISTANT -> ChatRow.Assistant(nextId++, text = message.content)
                        else -> null
                    }
                }
            _state.update {
                it.copy(
                    currentChatId = id,
                    rows = rows,
                    input = "",
                    error = null,
                    notice = null,
                    verification = null,
                    verified = false,
                    statusDetail = "",
                )
            }
        }
    }

    fun deleteChat(id: String) {
        viewModelScope.launch {
            runCatching {
                container.messages.clear(id)
                container.conversations.delete(id)
            }
            if (id == _state.value.currentChatId) newChat()
        }
    }

    /**
     * Attaches a picked document to the next message.
     *
     * It goes through the same reader the file tools use, so the model sees the
     * same text whether the file arrived by attachment or by `fs_read`.
     */
    fun attach(uri: android.net.Uri) {
        viewModelScope.launch {
            container.attachDocument(uri)
                .onSuccess { name ->
                    _state.update { it.copy(error = null, notice = "$name attached") }
                }
                .onFailure { error ->
                    _state.update { it.copy(notice = null, error = error.message ?: "Could not read that file") }
                }
        }
    }

    fun clearAttachment(label: String) {
        container.attachments.value = container.attachments.value.filterNot { it.label == label }
    }

    /** Loads a model from the composer's menu, through the one coordinator. */
    fun loadModel(fileName: String) {
        viewModelScope.launch {
            val settings = container.settings.current()
            when (val result = container.modelRuntime.load(fileName, settings.contextSize, settings.gpuLayers)) {
                is LoadResult.Failed -> _state.update { it.copy(error = result.reason) }
                else -> {
                    container.settings.setActiveModel(fileName)
                    _state.update { it.copy(error = null) }
                }
            }
            refreshInstalledModels()
        }
    }

    /** Standard or Thinking — the model's own reasoning block, on or off. */
    fun setThinking(enabled: Boolean) {
        viewModelScope.launch {
            container.settings.setThinking(enabled)
            _state.update { it.copy(thinking = enabled) }
        }
    }

    /** The user dismissed the folder request; the message stays in the field. */
    fun dismissFolderRequest() = _state.update { it.copy(needsFolderFor = null, workspaceEmpty = false) }

    /** After picking a folder, send the message that was held back. */
    fun sendAfterFolder() {
        val pending = _state.value.needsFolderFor ?: return
        _state.update { it.copy(needsFolderFor = null, input = pending) }
        send()
    }

    /** Renames a saved chat. The list is a Flow, so it updates itself. */
    fun renameChat(id: String, title: String) {
        val clean = title.trim().take(64)
        if (clean.isEmpty()) return
        viewModelScope.launch {
            runCatching { container.conversations.touch(id, System.currentTimeMillis(), clean) }
        }
    }

    private suspend fun refreshInstalledModels() {
        val installed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            container.models.installed().map { it.name }
        }
        _state.update { it.copy(installedModels = installed) }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** Set synchronously so a second tap cannot slip in before `streaming` is written. */
    private var sendInFlight = false

    fun send() {
        val prompt = _state.value.input.trim()
        if (prompt.isEmpty() || _state.value.streaming || sendInFlight) return
        // Four taps in a row used to start four runs in one chat: `streaming` is
        // only written inside the coroutine, so every tap passed the check before
        // the first one had set it. This flag is set before the coroutine exists.
        sendInFlight = true

        job = viewModelScope.launch {
            // Load on the first send, not at app open. Awaited here, because
            // maybeLoadModel() only starts its own coroutine and the agent would
            // begin before the model was ready.
            if (!container.modelRuntime.state.value.isLoaded) {
                val loadSettings = container.settings.current()
                val file = loadSettings.activeModelFile?.takeIf { it.isNotBlank() }
                if (file != null && runCatching { container.models.exists(file) }.getOrDefault(false)) {
                    val result = container.modelRuntime.load(
                        file,
                        loadSettings.contextSize,
                        loadSettings.gpuLayers,
                    )
                    if (result is LoadResult.Failed) {
                        _state.update { it.copy(error = result.reason) }
                        return@launch
                    }
                }
            }

            // Blueprint case B, and the bug in the report: a project task with no
            // usable folder was sent to the model, every tool failed, and the model
            // asked the user to type a path — which the app cannot accept, because
            // access comes from the system picker. The decision is made here,
            // before a token is generated, and the message stays in the field.
            // The same settings the orchestrator plans with, so the preflight
            // check and the real plan cannot disagree.
            val plannedSettings = container.settings.current()
            val plan = TaskPlanner.plan(
                prompt,
                ordinaryRounds = plannedSettings.toolRoundsOrdinary,
                complexRounds = plannedSettings.toolRoundsComplex,
            )
            if (plan.needsProject) {
                val workspace = runCatching { container.files.workspaceState() }
                    .getOrDefault(FileStore.WorkspaceState.NONE)
                val empty = workspace == FileStore.WorkspaceState.READY &&
                    runCatching { container.files.list("").isEmpty() }.getOrDefault(false)
                // With all-files access the agent has Download and LocalModel by
                // absolute path, so a project task is not blocked just because no
                // SAF tree was picked. Without it, the card is the only way forward.
                val rootsOpen = StorageAccess.hasAllFiles() &&
                    runCatching { AllowedRoots.paths(appContext).isNotEmpty() }.getOrDefault(false)
                if ((workspace != FileStore.WorkspaceState.READY || empty) && !rootsOpen) {
                    _state.update {
                        it.copy(
                            needsFolderFor = prompt,
                            workspaceEmpty = empty,
                            workspaceState = workspace,
                            error = null,
                        )
                    }
                    return@launch
                }
            }

            val settings = container.settings.current()
            val history = historyForModel()
            val userId = nextId++
            val assistantId = nextId++

            _state.update {
                it.copy(
                    input = "",
                    streaming = true,
                    error = null,
                    round = 0,
                    totalRounds = 0,
                    verification = null,
                    verified = false,
                    rows = it.rows + ChatRow.User(userId, prompt) + ChatRow.Assistant(assistantId, streaming = true),
                )
            }

            runCatching {
                val chatId = _state.value.currentChatId
                val now = System.currentTimeMillis()
                val title = prompt.replace('\n', ' ').trim().take(48).ifBlank { "Chat" }
                // The conversation exists from the moment it has a message, and
                // never before: this is what keeps empty drafts out of history.
                val existing = container.conversations.byId(chatId)
                if (existing == null) {
                    container.conversations.upsert(
                        ConversationEntity(id = chatId, title = title, createdAt = now, updatedAt = now),
                    )
                } else {
                    container.conversations.touch(
                        id = chatId,
                        at = now,
                        title = existing.title.takeIf { it == "New chat" }?.let { title },
                    )
                }
                container.messages.insert(
                    MessageEntity(
                        conversationId = chatId,
                        role = ChatMessage.USER,
                        content = prompt,
                        createdAt = now,
                    ),
                )
            }

            val blocks = container.attachments.value
            container.clearAttachments()
            val memory = runCatching { container.memory.recent(10).map { it.key to it.value } }
                .getOrDefault(emptyList())

            val projectInstructions = runCatching {
                ProjectInstructions.block(container.files.read("AGENTS.md", maxBytes = 16_000).bytes.toString(Charsets.UTF_8))
            }.getOrNull()

            val config = AgentConfig(
                settings = settings,
                history = history,
                blocks = blocks,
                memory = memory,
                projectInstructions = projectInstructions,
                thinkingEnabled = settings.thinkingEnabled,
                contextBudget = settings.contextSize,
            )

            // A stream that throws (the engine dying, a cancelled flow, a bad
            // read) must not leave streaming = true: the composer then showed
            // Stop and send() refused every message until a new chat.
            try {
                container.orchestrator.stream(prompt, config, this@ChatViewModel).collect { event ->
                    handle(event, assistantId)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        error = error.message ?: "The task stopped unexpectedly",
                        agentState = AgentState.MODEL_ERROR,
                    )
                }
            } finally {
                flushTokens(assistantId)
                sendInFlight = false
                _state.update { current ->
                    current.copy(
                        streaming = false,
                        statusDetail = "",
                        rows = current.rows.map { row ->
                            if (row is ChatRow.Assistant && row.streaming) row.copy(streaming = false) else row
                        },
                    )
                }
            }
        }
    }

    fun stop() {
        container.engine.stop()
        job?.cancel()
        // The cancelled coroutine's finally also clears it, but a tap must be
        // possible again immediately.
        sendInFlight = false
        _state.update {
            it.copy(
                streaming = false,
                agentState = AgentState.CANCELLED,
                rows = it.rows.map { row ->
                    if (row is ChatRow.Assistant && row.streaming) row.copy(streaming = false) else row
                },
            )
        }
    }

    fun answerConfirm(allow: Boolean) {
        confirmGate?.complete(allow)
        _state.update { it.copy(pendingConfirm = null) }
    }

    fun answerPreview(allow: Boolean) {
        previewGate?.complete(allow)
        _state.update { it.copy(pendingPreview = null) }
    }

    fun undoLastWrite() {
        val entry = container.undo.pop() ?: return
        viewModelScope.launch {
            val previous = entry.previous
            runCatching {
                if (previous == null) container.files.delete(entry.path)
                else container.files.write(entry.path, previous)
            }.onFailure { _state.update { s -> s.copy(error = "Undo failed: ${it.message}") } }
            _state.update { it.copy(undoAvailable = container.undo.last() != null) }
        }
    }

    private fun handle(event: AgentEvent, assistantId: Long) {
        when (event) {
            is AgentEvent.StateChanged -> _state.update {
                it.copy(agentState = event.state, statusDetail = event.detail)
            }

            is AgentEvent.PlanReady -> _state.update {
                it.copy(taskKind = event.plan.kind, totalRounds = event.plan.maxRounds)
            }

            is AgentEvent.RoundStarted -> _state.update {
                it.copy(round = event.index, totalRounds = event.total)
            }

            // One recomposition per token is what made the screen stutter and the
            // stream arrive in bursts: every token rewrote the whole list while the
            // CPU was busy generating. Tokens are buffered and flushed at most
            // every 60 ms; Answer replaces the text with the final one anyway.
            is AgentEvent.Token -> {
                tokenBuffer.append(event.text)
                val now = System.currentTimeMillis()
                if (now - lastTokenFlush > TOKEN_FLUSH_MS) {
                    val chunk = tokenBuffer.toString()
                    tokenBuffer.clear()
                    lastTokenFlush = now
                    updateAssistant(assistantId) { it.copy(text = it.text + chunk) }
                }
            }

            is AgentEvent.Reasoning -> updateAssistant(assistantId) {
                it.copy(reasoning = it.reasoning + event.text)
            }

            is AgentEvent.ToolRequested -> updateAssistant(assistantId) {
                it.copy(
                    tools = it.tools + ToolRow(event.name, event.args, ToolStatus.RUNNING),
                )
            }

            is AgentEvent.ToolFinished -> updateAssistant(assistantId) { row ->
                row.copy(tools = row.tools.map { tool ->
                    if (tool.name == event.name && tool.status == ToolStatus.RUNNING) {
                        tool.copy(
                            status = if (event.ok) ToolStatus.OK else ToolStatus.FAILED,
                            summary = event.summary,
                            durationMs = event.durationMs,
                            code = event.code,
                        )
                    } else {
                        tool
                    }
                })
            }

            is AgentEvent.ConfirmRequested -> _state.update {
                it.copy(pendingConfirm = PendingConfirm(event.call, event.reason, event.risk))
            }

            is AgentEvent.PreviewRequested -> _state.update {
                it.copy(pendingPreview = PendingPreview(event.proposalId, event.path, event.preview))
            }

            is AgentEvent.Retrying -> {
                updateAssistant(assistantId) { it.copy(text = "", reasoning = "", tools = emptyList()) }
                _state.update { it.copy(rows = it.rows + ChatRow.Notice(nextId++, event.reason)) }
            }

            is AgentEvent.Answer -> {
                tokenBuffer.clear()
                updateAssistant(assistantId) { it.copy(text = event.text, streaming = false, stats = event.stats) }
                _state.update {
                    it.copy(
                        streaming = false,
                        statusDetail = "",
                        undoAvailable = container.undo.last() != null,
                        tokensPerSecond = event.stats.tokensPerSecond,
                        verification = event.verification,
                        verified = event.verified,
                    )
                }
                persistAssistant(event.text, event.stats)
            }

            is AgentEvent.Failure -> {
                updateAssistant(assistantId) { it.copy(streaming = false) }
                _state.update {
                    it.copy(
                        streaming = false,
                        error = event.message,
                        agentState = event.state,
                        statusDetail = "",
                    )
                }
            }

            is AgentEvent.Finished -> _state.update { it.copy(agentState = event.outcome.state) }
        }
    }

    private fun updateAssistant(id: Long, transform: (ChatRow.Assistant) -> ChatRow.Assistant) {
        _state.update { current ->
            current.copy(rows = current.rows.map { if (it is ChatRow.Assistant && it.id == id) transform(it) else it })
        }
    }

    private fun persistAssistant(text: String, stats: Stats) {
        if (text.isBlank()) return
        viewModelScope.launch {
            runCatching {
                container.messages.insert(
                    MessageEntity(
                        conversationId = _state.value.currentChatId,
                        role = ChatMessage.ASSISTANT,
                        content = text,
                        tokensPerSecond = stats.tokensPerSecond,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private suspend fun historyForModel(): List<ChatMessage> = runCatching {
        container.messages.list(_state.value.currentChatId).takeLast(10).map { ChatMessage(it.role, it.content) }
    }.getOrDefault(emptyList())

    // --- Approver -----------------------------------------------------------

    override suspend fun confirm(call: ToolCall, reason: String, risk: Tier): Boolean {
        val gate = CompletableDeferred<Boolean>()
        confirmGate = gate
        _state.update { it.copy(pendingConfirm = PendingConfirm(call, reason, risk)) }
        val answer = withTimeoutOrNull(90_000) { gate.await() } ?: false
        _state.update { it.copy(pendingConfirm = null) }
        confirmGate = null
        return answer
    }

    override suspend fun approvePatch(proposalId: String, path: String, preview: String): Boolean {
        val gate = CompletableDeferred<Boolean>()
        previewGate = gate
        _state.update { it.copy(pendingPreview = PendingPreview(proposalId, path, preview)) }
        val answer = withTimeoutOrNull(180_000) { gate.await() } ?: false
        _state.update { it.copy(pendingPreview = null) }
        previewGate = null
        return answer
    }

    override fun onCleared() {
        super.onCleared()
        container.engine.stop()
    }

    companion object {
        /** Token flush interval. Below this the UI cannot show the change anyway. */
        private const val TOKEN_FLUSH_MS = 60L

        const val CONVERSATION_ID = "default"
    }
}
