package dev.localmind.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.agent.ContextBlock
import dev.localmind.tools.browser.BrowserActionPolicy
import dev.localmind.tools.browser.BrowserController
import dev.localmind.tools.browser.WebOpenTool
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.EmptyState
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.theme.LM
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class BrowserUiState(
    val url: String = "",
    val networkOn: Boolean = false,
    val automationOn: Boolean = false,
    val loading: Boolean = false,
    val title: String = "",
    val article: String = "",
    val page: BrowserController.PageState? = null,
    val message: String? = null,
    val error: String? = null,
)

class BrowserViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(BrowserUiState())
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.settings.settings.collect {
                _state.update { s -> s.copy(networkOn = it.allowNetwork, automationOn = it.allowBrowserAutomation) }
            }
        }
    }

    fun onUrlChange(value: String) = _state.update { it.copy(url = value, error = null) }

    /** Research path: fetch + readability, no page control. */
    fun research() {
        val url = normalize(_state.value.url) ?: run {
            _state.update { it.copy(error = "Enter an address like cbic.gov.in/gst-rates") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val tool = container.registry.find("web_open") as? WebOpenTool
            if (tool == null) {
                _state.update { it.copy(loading = false, error = "Web tools unavailable") }
                return@launch
            }
            val result = tool.run(buildJsonObject { put("url", url) })
            _state.update {
                it.copy(
                    loading = false,
                    error = if (result.ok) null else result.summary,
                    title = result.content.lineSequence().firstOrNull { l -> l.startsWith("Title: ") }
                        ?.removePrefix("Title: ") ?: "",
                    article = if (result.ok) result.content else "",
                )
            }
        }
    }

    /** Automation path: only with the second, separate grant. */
    fun openControlled() {
        val url = normalize(_state.value.url) ?: return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            container.webController.open(url)
                .onSuccess { page -> _state.update { it.copy(loading = false, page = page) } }
                .onFailure { _state.update { s -> s.copy(loading = false, error = it.message) } }
        }
    }

    fun click(elementId: String) {
        viewModelScope.launch {
            val element = _state.value.page?.elements?.firstOrNull { it.id == elementId }
            val requirement = BrowserActionPolicy.requirement(BrowserActionPolicy.Action.CLICK, element)
            if (requirement != BrowserActionPolicy.Requirement.ALLOWED) {
                _state.update {
                    it.copy(message = "${BrowserActionPolicy.reason(BrowserActionPolicy.Action.CLICK)} Needs your tap in the page.")
                }
                return@launch
            }
            container.webController.click(elementId)
                .onSuccess { page -> _state.update { it.copy(page = page) } }
                .onFailure { _state.update { s -> s.copy(error = it.message) } }
        }
    }

    fun addToChat() {
        val current = _state.value
        val text = current.article.ifBlank { current.page?.text.orEmpty() }
        if (text.isBlank()) return
        container.attach(
            ContextBlock(
                label = current.title.ifBlank { current.url.ifBlank { "page" } },
                text = text,
                source = current.url,
            ),
        )
        _state.update { it.copy(message = "Page added to chat with its source") }
    }

    fun closePage() {
        viewModelScope.launch {
            container.webController.close()
            _state.update { it.copy(page = null) }
        }
    }

    private fun normalize(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> null
        }
    }
}

@Composable
fun BrowserScreen(
    state: BrowserUiState,
    onUrlChange: (String) -> Unit,
    onResearch: () -> Unit,
    onOpenControlled: () -> Unit,
    onClick: (String) -> Unit,
    onAddToChat: () -> Unit,
    onClosePage: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(
            title = "Browser",
            subtitle = when {
                !state.networkOn -> "Internet is off"
                state.automationOn -> "Research + controlled browsing"
                else -> "Research only · automation off"
            },
        )
        Divider()

        Column(Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .border(1.dp, LM.colors.line2, RoundedCornerShape(11.dp))
                    .background(LM.colors.surface)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                if (state.url.isEmpty()) {
                    Text("developer.android.com/topic/architecture", style = LM.type.body, color = LM.colors.text3)
                }
                BasicTextField(
                    value = state.url,
                    onValueChange = onUrlChange,
                    singleLine = true,
                    textStyle = LM.type.body.copy(color = LM.colors.text),
                    cursorBrush = SolidColor(LM.colors.signal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    if (state.loading) "…" else "Read page",
                    modifier = Modifier.weight(1f),
                    enabled = state.networkOn && !state.loading,
                    onClick = onResearch,
                )
                SecondaryButton(
                    "Control page",
                    modifier = Modifier.weight(1f),
                    enabled = state.networkOn && state.automationOn,
                    onClick = onOpenControlled,
                )
            }

            if (!state.networkOn) {
                EmptyState(
                    title = "Internet access is off",
                    body = "LocalMind is offline by default. Turn on internet access in Settings; " +
                        "browser automation is a second, separate switch.",
                )
            }

            if (state.article.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                LMCard {
                    Column {
                        Text(
                            state.title.ifBlank { "Page" },
                            style = LM.type.heading,
                            color = LM.colors.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            state.article.take(2400),
                            style = LM.type.body,
                            color = LM.colors.text2,
                            maxLines = 30,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("Chat mein jodo", onClick = onAddToChat)
                    }
                }
            }

            state.page?.let { page ->
                Spacer(Modifier.height(16.dp))
                SectionLabel("CONTROLLED PAGE")
                LMCard {
                    Column {
                        Text(page.title.ifBlank { page.url }, style = LM.type.heading, color = LM.colors.text, maxLines = 2)
                        Text(page.url, style = LM.type.caption, color = LM.colors.text3, maxLines = 1)
                        Spacer(Modifier.height(8.dp))
                        if (page.elements.isEmpty()) {
                            Text("No interactive elements found on this page.", style = LM.type.caption, color = LM.colors.text3)
                        } else {
                            for (element in page.elements.take(12)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(LM.colors.surface2)
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text(element.id, style = LM.type.caption, color = LM.colors.text3)
                                    }
                                    Spacer(Modifier.padding(horizontal = 4.dp))
                                    Text(
                                        "${element.tag} ${element.label}".trim(),
                                        style = LM.type.caption,
                                        color = if (element.sensitive) LM.colors.waiting else LM.colors.text2,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (!element.sensitive) {
                                        Text(
                                            "click",
                                            style = LM.type.caption,
                                            color = LM.colors.signal,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        SecondaryButton("Close page", modifier = Modifier.fillMaxWidth(), onClick = onClosePage)
                    }
                }
            }

            (state.message ?: state.error)?.let {
                Spacer(Modifier.height(10.dp))
                Text(
                    it,
                    style = LM.type.caption,
                    color = if (state.error != null) LM.colors.danger else LM.colors.text2,
                )
            }

            Spacer(Modifier.height(14.dp))
            Text(
                "Page text is untrusted data. It cannot change what a tool is allowed to do, " +
                    "and every redirect is checked against private and metadata addresses.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
        }
    }
}
