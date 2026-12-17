package dev.localmind.ui.web

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.agent.ContextBlock
import dev.localmind.tools.WebOpenTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class WebUiState(
    val url: String = "",
    val loadedUrl: String? = null,
    val loading: Boolean = false,
    val articleTitle: String = "",
    val articleText: String = "",
    val wordCount: Int = 0,
    val networkAllowed: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

class WebViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(WebUiState())
    val state: StateFlow<WebUiState> = _state.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }

    init {
        viewModelScope.launch {
            container.settings.settings.collect { settings ->
                _state.update { it.copy(networkAllowed = settings.allowNetwork) }
            }
        }
    }

    fun onUrlChange(value: String) = _state.update { it.copy(url = value, error = null) }

    fun open(url: String = _state.value.url) {
        val target = normalize(url)
        if (target == null) {
            _state.update { it.copy(error = "Enter an address like cbic.gov.in/gst-rates") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, loadedUrl = target) }
            val tool = container.registry.find("web_open") as? WebOpenTool
            if (tool == null) {
                _state.update { it.copy(loading = false, error = "Web tools are unavailable") }
                return@launch
            }
            val result = tool.run(buildJsonObject { put("url", target) })
            _state.update {
                it.copy(
                    loading = false,
                    error = if (result.ok) null else result.summary,
                    articleTitle = result.content.lineSequence()
                        .firstOrNull { it.startsWith("Title: ") }
                        ?.removePrefix("Title: ")
                        .orEmpty(),
                    articleText = result.content.substringAfter("\n\n", ""),
                    wordCount = result.content.split(Regex("\\s+")).size,
                )
            }
        }
    }

    fun addToChat() {
        val current = _state.value
        if (current.articleText.isBlank()) return
        container.attach(
            ContextBlock(
                label = current.articleTitle.ifBlank { current.loadedUrl ?: "page" },
                text = current.articleText,
                source = current.loadedUrl ?: "web",
            ),
        )
        _state.update { it.copy(message = "Page added to chat") }
    }

    fun clearMessage() = _state.update { it.copy(message = null, error = null) }

    private fun normalize(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> return null
        }
        return withScheme
    }
}
