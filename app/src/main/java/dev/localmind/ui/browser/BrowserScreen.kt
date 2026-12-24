package dev.localmind.ui.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import dev.localmind.tools.browser.BrowserActionGuard
import dev.localmind.tools.browser.BrowserActionPolicy
import dev.localmind.tools.browser.BrowserApprovalStore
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
import dev.localmind.ui.theme.LMIcons
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class PendingBrowserAction(
    val elementId: String,
    val label: String,
    val reason: String,
)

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
    val pendingAction: PendingBrowserAction? = null,
)

class BrowserViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(BrowserUiState())
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    private var approvalGate: CompletableDeferred<Boolean>? = null

    /** What the user is being asked to approve, kept so the token can be bound to it. */
    private var pendingBinding: Triple<String, String, String>? = null // elementId, snapshotId, origin

    init {
        viewModelScope.launch {
            container.settings.settings.collect {
                _state.update { s -> s.copy(networkOn = it.allowNetwork, automationOn = it.allowBrowserAutomation) }
            }
        }
    }

    fun onUrlChange(value: String) = _state.update { it.copy(url = value, error = null, message = null) }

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

            when (requirement) {
                BrowserActionPolicy.Requirement.BLOCKED -> {
                    _state.update { it.copy(error = "That element cannot be clicked by the agent.") }
                    return@launch
                }

                BrowserActionPolicy.Requirement.USER_CONFIRMATION -> {
                    // The gate is a real suspension, not a message: nothing
                    // happens on the page until the user answers.
                    val gate = CompletableDeferred<Boolean>()
                    approvalGate = gate
                    val page = _state.value.page
                    pendingBinding = Triple(elementId, page?.snapshotId.orEmpty(), page?.url.orEmpty())
                    _state.update {
                        it.copy(
                            pendingAction = PendingBrowserAction(
                                elementId = elementId,
                                label = element?.label ?: elementId,
                                reason = BrowserActionGuard.describe(element ?: return@launch),
                            ),
                        )
                    }
                    val allowed = withTimeoutOrNull(90_000) { gate.await() } ?: false
                    approvalGate = null
                    _state.update { s -> s.copy(pendingAction = null) }
                    if (!allowed) {
                        pendingBinding = null
                        _state.update { s -> s.copy(message = "You declined that click.") }
                        return@launch
                    }
                }

                BrowserActionPolicy.Requirement.ALLOWED -> Unit
            }

            // A token is issued only now, bound to this element on this snapshot
            // of this origin, and consumed inside the controller.
            val binding = pendingBinding
            pendingBinding = null
            val approvalId = if (binding != null) {
                container.browserApprovals.issue(
                    origin = binding.third,
                    snapshotId = binding.second,
                    elementId = binding.first,
                    action = "click",
                ).id
            } else {
                null
            }

            container.webController.click(elementId, approvalId)
                .onSuccess { page -> _state.update { s -> s.copy(page = page, message = null) } }
                .onFailure { e -> _state.update { s -> s.copy(error = e.message) } }
        }
    }

    fun answerApproval(allow: Boolean) {
        approvalGate?.complete(allow)
        _state.update { it.copy(pendingAction = null) }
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

/** Characters of a fetched page shown before the reader asks for more. */
private const val ARTICLE_PREVIEW_CHARS = 2400

@Composable
fun BrowserScreen(
    state: BrowserUiState,
    onUrlChange: (String) -> Unit,
    onResearch: () -> Unit,
    onOpenControlled: () -> Unit,
    onClick: (String) -> Unit,
    onAddToChat: () -> Unit,
    onClosePage: () -> Unit,
    onApproval: (Boolean) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(
            title = "Browser",
            icon = LMIcons.Globe,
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
                    // "…" said nothing and changed the button's width mid-tap.
                    if (state.loading) "Reading…" else "Read page",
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
                    icon = LMIcons.Globe,
                    body = "LocalMind is offline by default. Turn on internet access in Settings; " +
                        "browser automation is a second, separate switch.",
                )
            } else if (!state.automationOn) {
                Text(
                    "Controlled browsing is off. Turn on Browser automation in Settings → " +
                        "Network & Browser to click on a page.",
                    style = LM.type.caption,
                    color = LM.colors.text3,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            if (state.article.isNotBlank()) {
                var expanded by remember(state.article) { mutableStateOf(false) }
                val cut = state.article.length > ARTICLE_PREVIEW_CHARS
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
                            if (expanded) state.article else state.article.take(ARTICLE_PREVIEW_CHARS),
                            style = LM.type.body,
                            color = LM.colors.text2,
                            maxLines = if (expanded) Int.MAX_VALUE else 30,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (cut) {
                            // The text used to stop at 2400 characters with no way
                            // to read the rest of a page that was already fetched.
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .heightIn(min = 44.dp)
                                    .clickable { expanded = !expanded },
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    if (expanded) "Show less" else "Show more",
                                    style = LM.type.caption,
                                    color = LM.colors.signal,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("Add to chat", onClick = onAddToChat)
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
                                    val requirement = BrowserActionGuard.requirement(
                                        BrowserActionPolicy.Action.CLICK, element,
                                    )
                                    Box(
                                        Modifier
                                            .heightIn(min = 44.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable(enabled = requirement != BrowserActionPolicy.Requirement.BLOCKED) {
                                                onClick(element.id)
                                            }
                                            .padding(horizontal = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            when (requirement) {
                                                BrowserActionPolicy.Requirement.ALLOWED -> "click"
                                                BrowserActionPolicy.Requirement.USER_CONFIRMATION -> "needs approval"
                                                BrowserActionPolicy.Requirement.BLOCKED -> "blocked"
                                            },
                                            style = LM.type.caption,
                                            color = when (requirement) {
                                                BrowserActionPolicy.Requirement.ALLOWED -> LM.colors.signal
                                                BrowserActionPolicy.Requirement.USER_CONFIRMATION -> LM.colors.waiting
                                                BrowserActionPolicy.Requirement.BLOCKED -> LM.colors.danger
                                            },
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

            state.pendingAction?.let { pending ->
                Spacer(Modifier.height(12.dp))
                LMCard {
                    Column {
                        Text(pending.reason, style = LM.type.heading, color = LM.colors.text)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${pending.elementId} · ${pending.label}",
                            style = LM.type.caption,
                            color = LM.colors.text3,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton("Allow once", modifier = Modifier.weight(1f)) { onApproval(true) }
                            SecondaryButton("Decline", modifier = Modifier.weight(1f)) { onApproval(false) }
                        }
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
            Spacer(Modifier.height(58.dp))
        }
    }
}
