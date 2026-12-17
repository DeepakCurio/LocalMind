package dev.localmind.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.agent.AgentConfig
import dev.localmind.agent.AgentEvent
import dev.localmind.agent.Approver
import dev.localmind.agent.ContextBlock
import dev.localmind.agent.ToolCall
import dev.localmind.data.db.MessageEntity
import dev.localmind.inference.ChatMessage
import dev.localmind.inference.Stats
import dev.localmind.service.InferenceService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class PendingConfirm(val call: ToolCall, val reason: String)
data class PendingPreview(val call: ToolCall, val path: String, val preview: String)

data class ChatUiState(
    val rows: List<ChatRow> = emptyList(),
    val input: String = "",
    val streaming: Boolean = false,
    val round: Int = 0,
    val totalRounds: Int = 0,
    val pendingConfirm: PendingConfirm? = null,
    val pendingPreview: PendingPreview? = null,
    val undoAvailable: Boolean = false,
    val error: String? = null,
    val thinkingEnabled: Boolean = true,
    val modelLabel: String = "no model",
    val tokensPerSecond: Double = 0.0,
    val memoryFreeMb: Long = 0,
    val attachments: List<ContextBlock> = emptyList(),
    val modelLoading: Boolean = false,
)

/**
 * Owns one conversation and the agent loop running inside it.
 *
 * The view model is also the [Approver]: when the loop needs a yes or no it
 * suspends on a [CompletableDeferred] that a button completes. Nothing about
 * the decision is inferred from the model's text.
 */
class ChatViewModel(
    private val container: AppContainer,
    private val appContext: android.content.Context,
) : ViewModel(), Approver {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var confirmGate: CompletableDeferred<Boolean>? = null
    private var previewGate: CompletableDeferred<Boolean>? = null
    private var nextId = 1L

    init {
        viewModelScope.launch {
            container.settings.settings.collect { settings ->
                _state.update { it.copy(thinkingEnabled = settings.thinkingEnabled) }
                maybeLoadModel()
            }
        }
        viewModelScope.launch {
            container.attachments.collect { blocks ->
                _state.update { it.copy(attachments = blocks) }
            }
        }
        viewModelScope.launch { refreshDeviceState() }
    }

    private suspend fun refreshDeviceState() {
        while (true) {
            val memory = container.probe.memory()
            val label = if (container.engine.isLoaded) container.engine.describe() else "no model"
            _state.update {
                it.copy(
                    memoryFreeMb = memory.availableMb,
                    modelLabel = shortModelLabel(label),
                    tokensPerSecond = container.engine.stats().tokensPerSecond,
                )
            }
            kotlinx.coroutines.delay(4000)
        }
    }

    private fun shortModelLabel(description: String): String {
        if (!container.engine.isLoaded) return "no model"
        return description.substringBefore('|').trim().ifEmpty { "model loaded" }
    }

    /** Loads the model the user picked, once, when it is not already in memory. */
    fun maybeLoadModel() {
        viewModelScope.launch {
            val settings = container.settings.current()
            val file = settings.activeModelFile?.takeIf { it.isNotBlank() } ?: return@launch
            if (container.engine.isLoaded) return@launch
            if (!container.models.exists(file)) return@launch

            _state.update { it.copy(modelLoading = true) }
            val ctx = if (settings.liteMode) 2048 else settings.contextSize
            runCatching {
                container.engine.load(container.models.file(file).absolutePath, ctx, settings.gpuLayers)
            }.onSuccess {
                InferenceService.start(
                    appContext,
                    "${file.substringBefore('.')} loaded, ${container.probe.memory().availableMb} MB free",
                )
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "Could not load the model") }
            }
            _state.update { it.copy(modelLoading = false) }
        }
    }

    fun onInputChange(text: String) = _state.update { it.copy(input = text) }

    fun toggleThinking() {
        val next = !_state.value.thinkingEnabled
        _state.update { it.copy(thinkingEnabled = next) }
        viewModelScope.launch { container.settings.setThinking(next) }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    fun send() {
        val prompt = _state.value.input.trim()
        if (prompt.isEmpty() || _state.value.streaming) return

        job = viewModelScope.launch {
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
                    totalRounds = settings.maxRounds,
                    rows = it.rows + ChatRow.User(userId, prompt) +
                        ChatRow.Assistant(assistantId, streaming = true),
                )
            }

            runCatching {
                container.messages.insert(
                    MessageEntity(
                        conversationId = CONVERSATION_ID,
                        role = ChatMessage.USER,
                        content = prompt,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }

            val blocks = container.attachments.value
            container.clearAttachments()
            val memory = runCatching { container.memory.recent(12).map { it.key to it.value } }
                .getOrDefault(emptyList())

            val config = AgentConfig(
                settings = settings,
                history = history,
                blocks = blocks,
                memory = memory,
                thinkingEnabled = settings.thinkingEnabled,
                toolsEnabled = true,
            )

            container.agentLoop.stream(prompt, config, this@ChatViewModel).collect { event ->
                handle(event, assistantId)
            }

            _state.update { it.copy(streaming = false) }
        }
    }

    fun stop() {
        container.engine.stop()
        job?.let { if (it.isActive) it.cancel() }
        _state.update {
            it.copy(
                streaming = false,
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
            runCatching {
                if (entry.previous == null) {
                    container.files.delete(entry.path)
                } else {
                    container.files.write(entry.path, entry.previous)
                }
            }.onFailure { error ->
                _state.update { it.copy(error = "Undo failed: ${error.message}") }
            }
            _state.update { it.copy(undoAvailable = container.undo.last() != null) }
        }
    }

    // --- event handling -----------------------------------------------------

    private fun handle(event: AgentEvent, assistantId: Long) {
        when (event) {
            is AgentEvent.RoundStarted -> _state.update {
                it.copy(round = event.index, totalRounds = event.total)
            }

            is AgentEvent.Token -> updateAssistant(assistantId) { row ->
                row.copy(text = row.text + event.text)
            }

            is AgentEvent.Reasoning -> updateAssistant(assistantId) { row ->
                row.copy(reasoning = row.reasoning + event.text)
            }

            is AgentEvent.ToolRequested -> updateAssistant(assistantId) { row ->
                row.copy(
                    tools = row.tools + ToolRow(
                        name = event.name,
                        args = event.args,
                        status = ToolStatus.RUNNING,
                    ),
                )
            }

            is AgentEvent.ToolFinished -> updateAssistant(assistantId) { row ->
                row.copy(tools = row.tools.map { tool ->
                    if (tool.name == event.name && tool.status == ToolStatus.RUNNING) {
                        tool.copy(
                            status = if (event.ok) ToolStatus.OK else ToolStatus.FAILED,
                            summary = event.summary,
                            durationMs = event.durationMs,
                            undoable = event.undoable,
                        )
                    } else {
                        tool
                    }
                })
            }

            is AgentEvent.ConfirmRequested -> _state.update {
                it.copy(pendingConfirm = PendingConfirm(event.call, event.reason))
            }

            is AgentEvent.PreviewRequested -> _state.update {
                it.copy(
                    pendingPreview = PendingPreview(event.call, event.path, event.preview),
                )
            }

            is AgentEvent.Retrying -> {
                updateAssistant(assistantId) { row ->
                    row.copy(text = "", reasoning = "", tools = emptyList())
                }
                _state.update { it.copy(rows = it.rows + ChatRow.Notice(nextId++, event.reason)) }
            }

            is AgentEvent.Answer -> {
                updateAssistant(assistantId) { row ->
                    row.copy(text = event.text, streaming = false, stats = event.stats)
                }
                _state.update {
                    it.copy(
                        streaming = false,
                        undoAvailable = container.undo.last() != null,
                        tokensPerSecond = event.stats.tokensPerSecond,
                    )
                }
                persistAssistant(assistantId, event.text, event.stats)
            }

            is AgentEvent.Failure -> {
                updateAssistant(assistantId) { row -> row.copy(streaming = false) }
                _state.update { it.copy(streaming = false, error = event.message) }
            }
        }
    }

    private fun updateAssistant(id: Long, transform: (ChatRow.Assistant) -> ChatRow.Assistant) {
        _state.update { current ->
            current.copy(
                rows = current.rows.map { row ->
                    if (row is ChatRow.Assistant && row.id == id) transform(row) else row
                },
            )
        }
    }

    private fun persistAssistant(id: Long, text: String, stats: Stats) {
        if (text.isBlank()) return
        viewModelScope.launch {
            runCatching {
                container.messages.insert(
                    MessageEntity(
                        conversationId = CONVERSATION_ID,
                        role = ChatMessage.ASSISTANT,
                        content = text,
                        tokensPerSecond = stats.tokensPerSecond,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private suspend fun historyForModel(): List<ChatMessage> =
        runCatching {
            container.messages.list(CONVERSATION_ID)
                .filter { it.toolName == null }
                .takeLast(12)
                .map { ChatMessage(it.role, it.content) }
        }.getOrDefault(emptyList())

    // --- Approver -----------------------------------------------------------

    override suspend fun confirm(call: ToolCall, reason: String): Boolean {
        val gate = CompletableDeferred<Boolean>()
        confirmGate = gate
        _state.update { it.copy(pendingConfirm = PendingConfirm(call, reason)) }
        val answer = withTimeoutOrNull(60_000) { gate.await() } ?: false
        _state.update { it.copy(pendingConfirm = null) }
        confirmGate = null
        return answer
    }

    override suspend fun approvePreview(call: ToolCall, preview: String): Boolean {
        val gate = CompletableDeferred<Boolean>()
        previewGate = gate
        val path = (call.argumentsJson.substringAfter("\"path\"", "").substringAfter(':').trim().trim('"', ',', '}'))
        _state.update { it.copy(pendingPreview = PendingPreview(call, path, preview)) }
        val answer = withTimeoutOrNull(120_000) { gate.await() } ?: false
        _state.update { it.copy(pendingPreview = null) }
        previewGate = null
        return answer
    }

    override fun onCleared() {
        super.onCleared()
        container.engine.stop()
    }

    companion object {
        const val CONVERSATION_ID = "default"
    }
}
