package dev.localmind.ui.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.localmind.agent.AgentState
import dev.localmind.tools.ErrorCode
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.Emphasis
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LMIcons
import java.util.Locale

@Composable
fun ChatScreen(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onConfirm: (Boolean) -> Unit,
    onPreview: (Boolean) -> Unit,
    onUndo: () -> Unit,
    onOpenSettings: () -> Unit,
    onAttach: (android.net.Uri) -> Unit,
    onPickModel: (String) -> Unit,
    onThinking: (Boolean) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenProject: () -> Unit = {},
    onSendAfterFolder: () -> Unit = {},
    onDismissFolder: () -> Unit = {},
    onDismissError: () -> Unit = {},
) {
    val listState = rememberLazyListState()

    // Follow the stream only while the reader is already at the bottom, and jump
    // rather than animate: an animated scroll on every token fought the finger, so
    // the transcript could not be scrolled while an answer was arriving.
    val atBottom by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            state.rows.isEmpty() || last >= state.rows.lastIndex
        }
    }
    LaunchedEffect(state.rows.size, state.rows.lastOrNull()?.let { row ->
        if (row is ChatRow.Assistant) row.text.length else 0
    }) {
        if (state.rows.isNotEmpty() && atBottom) {
            listState.scrollToItem(state.rows.lastIndex)
        }
    }

    Column(Modifier.fillMaxSize()) {
        // One 52dp strip for the menu disc. It is not a header: nothing else
        // lives here, no title and no status, because the chat is the screen.
        Box(Modifier.fillMaxWidth().height(52.dp)) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 12.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(LM.colors.surface2.copy(alpha = 0.72f))
                    .border(1.dp, LM.colors.line2, CircleShape)
                    .clickable(onClick = onOpenDrawer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    LMIcons.Menu,
                    contentDescription = "Menu",
                    tint = LM.colors.text2,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            // Room at the top for the menu button that floats over the transcript.
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(state.rows, key = { it.id }) { row ->
                when (row) {
                    is ChatRow.User -> UserBubble(row.text)
                    is ChatRow.Assistant -> AssistantBlock(row, state)
                    is ChatRow.Notice -> Text(row.text, style = LM.type.caption, color = LM.colors.text3)
                }
            }
            // The verification line ("Nothing was executed or changed, so
            // nothing is verified") was a sentence about the absence of work,
            // printed after every chat reply. It is gone.
        }

        // A project task with no folder: the app asks, not the model. The typed
        // message is still in the field, and picking a folder sends it.
        state.needsFolderFor?.let {
            FolderRequestCard(
                state = state.workspaceState,
                empty = state.workspaceEmpty,
                onPick = onOpenProject,
                onSend = onSendAfterFolder,
                onDismiss = onDismissFolder,
            )
        }

        state.pendingConfirm?.let { pending ->
            ApprovalCard(
                title = pending.reason,
                detail = "${pending.call.name}  ${pending.call.argumentsJson.take(200)}",
                confirmLabel = if (pending.risk.name.startsWith("HIGH")) "I understand, do it" else "Do it",
                onConfirm = { onConfirm(true) },
                onDecline = { onConfirm(false) },
            )
        }

        state.pendingPreview?.let { pending ->
            ApprovalCard(
                title = "Review the patch to ${pending.path.ifBlank { "file" }}",
                detail = pending.preview.take(1600),
                confirmLabel = "Apply patch",
                onConfirm = { onPreview(true) },
                onDecline = { onPreview(false) },
                monospace = true,
            )
        }

        state.error?.let { message ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    message,
                    style = LM.type.caption,
                    color = LM.colors.danger,
                    modifier = Modifier.weight(1f),
                )
                // It used to be a line that stayed until the next send, because
                // nothing called ChatViewModel.dismissError().
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismissError),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("\u00d7", style = LM.type.body, color = LM.colors.danger)
                }
            }
        }

        if (state.undoAvailable) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("File written", style = LM.type.caption, color = LM.colors.text2)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onUndo() }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Undo", style = LM.type.caption, color = LM.colors.signal)
                }
            }
        }

        Composer(
            state = state,
            onInputChange = onInputChange,
            onSend = onSend,
            onStop = onStop,
            onAttach = onAttach,
            onPickModel = onPickModel,
            onThinking = onThinking,
            onRemoveAttachment = onRemoveAttachment,
        )
    }
}

/**
 * The folder request, in the app's own words.
 *
 * A project task cannot run without a folder, and the folder cannot be typed —
 * access arrives through the system picker. So this asks once, offers the picker,
 * and keeps the message. It replaces the old behaviour where the model invented
 * "please provide the folder path" after failing three tools.
 */
@Composable
private fun FolderRequestCard(
    state: dev.localmind.data.files.FileStore.WorkspaceState,
    empty: Boolean,
    onPick: () -> Unit,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    LMCard(emphasis = Emphasis.Accent) {
        Column(Modifier.padding(2.dp)) {
            Text(
                when {
                    state == dev.localmind.data.files.FileStore.WorkspaceState.UNREADABLE ->
                        "This task needs the project, but the folder is no longer readable."
                    empty ->
                        "That folder is empty. Pick the folder that contains the project."
                    else ->
                        "This task needs the project. Pick the folder first."
                },
                style = LM.type.body,
                color = LM.colors.text,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Access comes from Android's folder picker, so a path cannot be typed. " +
                    "Your message is still in the field.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    text = if (state == dev.localmind.data.files.FileStore.WorkspaceState.UNREADABLE) {
                        "Pick the folder again"
                    } else {
                        "Choose folder"
                    },
                    modifier = Modifier.weight(1f),
                    onClick = onPick,
                )
                SecondaryButton("Not now", onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun UserBubble(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .clip(RoundedCornerShape(14.dp))
                .background(LM.colors.surface2)
                .padding(horizontal = 14.dp, vertical = 11.dp),
        ) {
            Text(text, style = LM.type.body, color = LM.colors.text)
        }
    }
}

@Composable
private fun AssistantBlock(row: ChatRow.Assistant, state: ChatUiState) {
    Column(Modifier.fillMaxWidth()) {
        // While the answer is still empty, say what is happening and for how
        // long. A lone ellipsis during a multi-second first-token wait reads as a
        // hang, which is exactly how it was reported.
        if (row.streaming && row.text.isBlank()) {
            ThinkingState(
                state = state.agentState,
                reasoningTail = row.reasoning.trim().lines().lastOrNull { it.isNotBlank() },
                round = state.round,
                totalRounds = state.totalRounds,
                detail = state.statusDetail,
            )
            Spacer(Modifier.height(8.dp))
        } else if (row.streaming && state.statusDetail.isNotBlank()) {
            // A pause can also happen between rounds, when the bubble already
            // has text from the previous one. Say it here too, or the pause is
            // invisible and looks like a hang.
            Text(
                state.statusDetail,
                style = LM.type.caption,
                color = LM.colors.text2,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        if (row.reasoning.isNotBlank()) ReasoningBlock(row.reasoning, row.streaming && row.text.isBlank())
        ActivityRail(row.tools)
        if (row.text.isNotBlank()) {
            // Rendered, not dumped: code blocks get a Copy button, tables read as
            // tables, and the answer is never truncated to fit a card.
            MarkdownText(row.text)
        }
        if (row.text.isNotBlank() && !row.streaming) {
            Spacer(Modifier.height(8.dp))
            // One row: the copy icon, then the stat. Two lines of chrome under
            // every answer was the busiest part of the screen.
            Row(verticalAlignment = Alignment.CenterVertically) {
                CopyAnswerButton(row.text)
                row.stats?.let { stats ->
                    if (stats.tokens > 0) {
                        Spacer(Modifier.width(14.dp))
                        Text(
                            String.format(
                                Locale.ENGLISH,
                                "%d tok · %.1f tok/s · first %.1fs",
                                stats.tokens,
                                stats.tokensPerSecond,
                                stats.timeToFirstTokenMs / 1000.0,
                            ),
                            style = LM.type.caption,
                            color = LM.colors.text3,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReasoningBlock(reasoning: String, open: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (open) "Thinking…" else "Thought for ${reasoning.length} characters",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = LM.colors.text3,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(16.dp),
            )
        }
        AnimatedVisibility(visible = expanded) {
            Text(
                reasoning,
                style = LM.type.caption,
                color = LM.colors.text2,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
            )
        }
    }
}


@Composable
private fun ApprovalCard(
    title: String,
    detail: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDecline: () -> Unit,
    monospace: Boolean = false,
) {
    LMCard(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        Column {
            Text(title, style = LM.type.heading, color = LM.colors.text)
            Spacer(Modifier.height(6.dp))
            Text(
                detail,
                style = if (monospace) LM.type.mono else LM.type.body,
                color = LM.colors.text2,
                maxLines = 16,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(confirmLabel, modifier = Modifier.weight(1f), onClick = onConfirm)
                SecondaryButton("Decline", modifier = Modifier.weight(1f), onClick = onDecline)
            }
        }
    }
}

@Composable
private fun Composer(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttach: (android.net.Uri) -> Unit,
    onPickModel: (String) -> Unit,
    onThinking: (Boolean) -> Unit,
    onRemoveAttachment: (String) -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onAttach(uri)
    }
    var modelMenu by remember { mutableStateOf(false) }
    var effortMenu by remember { mutableStateOf(false) }
    val canSend = state.input.isNotBlank()

    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .border(1.dp, LM.colors.line2, RoundedCornerShape(20.dp))
                .background(LM.colors.surface2)
                .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 8.dp),
        ) {
            if (state.attachments.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (block in state.attachments) {
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(LM.colors.surface3)
                                .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                block.label,
                                style = LM.type.caption,
                                color = LM.colors.text2,
                                maxLines = 1,
                                modifier = Modifier.widthIn(max = 150.dp),
                            )
                            Spacer(Modifier.width(2.dp))
                            Box(
                                Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .clickable { onRemoveAttachment(block.label) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("\u00d7", style = LM.type.caption, color = LM.colors.text2)
                            }
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth()) {
                if (state.input.isEmpty()) {
                    Text(
                        "Ask, plan, or paste code",
                        style = LM.type.body,
                        color = LM.colors.text3,
                    )
                }
                BasicTextField(
                    value = state.input,
                    onValueChange = onInputChange,
                    textStyle = LM.type.body.copy(color = LM.colors.text),
                    cursorBrush = SolidColor(LM.colors.signal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp, max = 140.dp),
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                PillIconButton(
                    icon = LMIcons.Plus,
                    description = "Attach a file",
                    onClick = { picker.launch(arrayOf("*/*")) },
                )
                Spacer(Modifier.width(6.dp))

                Box {
                    ChipButton(
                        // "Qwen3.5-2B-Q4_K_M.gguf" is a file name, not a label.
                        // Drop the quant suffix and the extension; the menu still
                        // lists the full names, and only installed files appear.
                        label = state.modelLabel
                            .takeIf { it != "no model" }
                            ?.removeSuffix(".gguf")
                            ?.substringBefore("-Q")
                            ?.substringBefore("-UD")
                            ?.take(14)
                            ?: "No model",
                        tone = if (state.modelLabel == "no model") LM.colors.text3 else LM.colors.text2,
                        onClick = { modelMenu = true },
                    )
                    DropdownMenu(
                        expanded = modelMenu,
                        onDismissRequest = { modelMenu = false },
                        containerColor = LM.colors.surface3,
                    ) {
                        if (state.installedModels.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("No model installed", style = LM.type.caption) },
                                onClick = { modelMenu = false },
                            )
                        }
                        for (name in state.installedModels) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        name.removeSuffix(".gguf"),
                                        style = LM.type.body,
                                        color = if (name == state.modelLabel) LM.colors.signal else LM.colors.text,
                                    )
                                },
                                onClick = {
                                    modelMenu = false
                                    onPickModel(name)
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.width(6.dp))

                Box {
                    // Two states, not three numbers: this model has a reasoning
                    // block or it does not.
                    ChipButton(
                        label = if (state.thinking) "Thinking" else "Standard",
                        tone = if (state.thinking) LM.colors.signal else LM.colors.text2,
                        onClick = { effortMenu = true },
                    )
                    DropdownMenu(
                        expanded = effortMenu,
                        onDismissRequest = { effortMenu = false },
                        containerColor = LM.colors.surface3,
                    ) {
                        for ((label, value) in listOf("Standard" to false, "Thinking" to true)) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        label,
                                        style = LM.type.body,
                                        color = if (value == state.thinking) LM.colors.signal else LM.colors.text,
                                    )
                                },
                                onClick = {
                                    effortMenu = false
                                    onThinking(value)
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                state.streaming -> LM.colors.danger
                                canSend -> LM.colors.signal
                                else -> LM.colors.surface3
                            },
                        )
                        .clickable { if (state.streaming) onStop() else onSend() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.streaming) {
                        Icon(
                            LMIcons.Stop,
                            contentDescription = "Stop",
                            tint = LM.colors.canvas,
                            modifier = Modifier.size(14.dp),
                        )
                    } else {
                        Icon(
                            LMIcons.ArrowUp,
                            contentDescription = "Send",
                            tint = if (canSend) LM.colors.canvas else LM.colors.text3,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

    }
}

@Composable
private fun PillIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .border(1.dp, LM.colors.line2, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = LM.colors.text2, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun ChipButton(label: String, tone: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .border(1.dp, LM.colors.line2, CircleShape)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = LM.type.caption, color = tone, maxLines = 1)
        Spacer(Modifier.width(2.dp))
        Icon(
            LMIcons.ChevronDown,
            contentDescription = null,
            tint = LM.colors.text3,
            modifier = Modifier.size(13.dp),
        )
    }
}

/** One tap to put the answer on the clipboard. */
@Composable
private fun CopyAnswerButton(text: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable {
                clipboard.setText(AnnotatedString(text))
                copied = true
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (copied) LMIcons.Check else LMIcons.Copy,
            contentDescription = if (copied) "Copied" else "Copy answer",
            tint = if (copied) LM.colors.ok else LM.colors.text3,
            modifier = Modifier.size(15.dp),
        )
    }
}
