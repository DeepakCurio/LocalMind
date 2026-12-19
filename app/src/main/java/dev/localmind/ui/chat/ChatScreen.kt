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
import androidx.compose.runtime.LaunchedEffect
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
import dev.localmind.agent.AgentState
import dev.localmind.tools.ErrorCode
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.StatePill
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
    onEffort: (Effort) -> Unit,
    onRemoveAttachment: (String) -> Unit,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(state.rows.size, state.rows.lastOrNull()?.let { row ->
        if (row is ChatRow.Assistant) row.text.length else 0
    }) {
        if (state.rows.isNotEmpty()) listState.animateScrollToItem(state.rows.lastIndex)
    }

    Column(Modifier.fillMaxSize()) {
        ChatHeader(state, onOpenSettings)
        Divider()

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.rows.isEmpty()) item { WelcomeBlock() }
            items(state.rows, key = { it.id }) { row ->
                when (row) {
                    is ChatRow.User -> UserBubble(row.text)
                    is ChatRow.Assistant -> AssistantBlock(row)
                    is ChatRow.Notice -> Text(row.text, style = LM.type.caption, color = LM.colors.text3)
                }
            }
            state.verification?.let { text ->
                item { VerificationRow(text, state.verified) }
            }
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
            Text(
                message,
                style = LM.type.caption,
                color = LM.colors.danger,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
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
                Text(
                    "Undo",
                    style = LM.type.caption,
                    color = LM.colors.signal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onUndo() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Composer(
            state = state,
            onInputChange = onInputChange,
            onSend = onSend,
            onStop = onStop,
            onAttach = onAttach,
            onPickModel = onPickModel,
            onEffort = onEffort,
            onRemoveAttachment = onRemoveAttachment,
        )
    }
}

@Composable
private fun ChatHeader(state: ChatUiState, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("LocalMind", style = LM.type.title, color = LM.colors.text)
            Text(
                text = when {
                    state.streaming -> "${state.agentState.label()} · step ${state.round} of ${state.totalRounds}"
                    // The label is the coordinator's answer, not a guess from a
                    // phase name; ModelState has more states than the old engine.
                    state.modelLabel == "no model" -> "no model loaded · ${state.memoryFreeMb} MB free"
                    else -> "${state.modelLabel} · ${state.modelPhase} · ${state.memoryFreeMb} MB free"
                },
                style = LM.type.caption,
                color = LM.colors.text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        StatePill(
            text = if (state.streaming) {
                String.format(Locale.ENGLISH, "%.1f tok/s", state.tokensPerSecond)
            } else {
                "on-device"
            },
            tone = when (state.agentState) {
                AgentState.TOOL_ERROR, AgentState.MODEL_ERROR, AgentState.BLOCKED_BY_PERMISSION ->
                    LM.colors.danger
                AgentState.AWAIT_APPROVAL -> LM.colors.waiting
                else -> if (state.streaming) LM.colors.waiting else LM.colors.signal
            },
        )
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable { onOpenSettings() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.Settings,
                contentDescription = "Settings",
                tint = LM.colors.text2,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun AgentState.label(): String = when (this) {
    AgentState.IDLE -> "idle"
    AgentState.UNDERSTAND -> "understanding"
    AgentState.INSPECT -> "inspecting"
    AgentState.PLAN -> "planning"
    AgentState.AWAIT_APPROVAL -> "waiting for you"
    AgentState.EXECUTE -> "working"
    AgentState.VERIFY -> "verifying"
    AgentState.COMPLETE -> "done"
    AgentState.NEEDS_CLARIFICATION -> "needs a detail"
    AgentState.BLOCKED_BY_PERMISSION -> "blocked"
    AgentState.TOOL_ERROR -> "tool error"
    AgentState.MODEL_ERROR -> "model error"
    AgentState.CANCELLED -> "cancelled"
    AgentState.BUDGET_EXCEEDED -> "budget reached"
    AgentState.ROLLBACK_REQUIRED -> "rolled back"
}

@Composable
private fun WelcomeBlock() {
    Column(Modifier.padding(top = 24.dp)) {
        Text("Coding agent, phone ke andar.", style = LM.type.title, color = LM.colors.text)
        Spacer(Modifier.height(8.dp))
        Text(
            "Pick a project folder, then ask. It reads the real files, shows you a diff, " +
                "and only says a test passed when a test actually ran.",
            style = LM.type.body,
            color = LM.colors.text2,
        )
        Spacer(Modifier.height(20.dp))
        LMCard {
            Column {
                Text("Try", style = LM.type.caption, color = LM.colors.text3)
                Spacer(Modifier.height(8.dp))
                listOf(
                    "Is folder ka project type aur entry point batao",
                    "HomeViewModel mein null crash kahan se aata hai?",
                    "Ye function samjhao aur ek test likho",
                    "Working tree mein kya change hua hai?",
                ).forEach { line ->
                    Text("·  $line", style = LM.type.body, color = LM.colors.text2)
                    Spacer(Modifier.height(6.dp))
                }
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
private fun AssistantBlock(row: ChatRow.Assistant) {
    Column(Modifier.fillMaxWidth()) {
        if (row.reasoning.isNotBlank()) ReasoningBlock(row.reasoning, row.streaming && row.text.isBlank())
        for (tool in row.tools) {
            ToolCardRow(tool)
            Spacer(Modifier.height(6.dp))
        }
        if (row.text.isNotBlank()) {
            // Rendered, not dumped: code blocks get a Copy button, tables read as
            // tables, and the answer is never truncated to fit a card.
            MarkdownText(row.text)
        } else if (row.streaming) {
            Text("…", style = LM.type.body, color = LM.colors.text3)
        }
        row.stats?.let { stats ->
            if (stats.tokens > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    String.format(
                        Locale.ENGLISH,
                        "%d tokens · %.1f tok/s · first token %.0f ms",
                        stats.tokens, stats.tokensPerSecond, stats.timeToFirstTokenMs,
                    ),
                    style = LM.type.caption,
                    color = LM.colors.text3,
                )
            }
        }
    }
}

@Composable
private fun VerificationRow(text: String, verified: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (verified) LM.colors.signalSoft else LM.colors.surface2)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (verified) LM.colors.signal else LM.colors.waiting),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            text,
            style = LM.type.caption,
            color = if (verified) LM.colors.text else LM.colors.text2,
        )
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
private fun ToolCardRow(tool: ToolRow) {
    val tone = when (tool.status) {
        ToolStatus.RUNNING, ToolStatus.WAITING -> LM.colors.waiting
        ToolStatus.OK -> LM.colors.signal
        ToolStatus.FAILED -> LM.colors.danger
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, LM.colors.line, RoundedCornerShape(10.dp))
            .background(LM.colors.surface)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tone))
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tool.name, style = LM.type.mono, color = LM.colors.text)
                if (tool.code == ErrorCode.BLOCKED) {
                    Text(
                        "  blocked",
                        style = LM.type.caption,
                        color = LM.colors.danger,
                    )
                }
            }
            if (tool.summary.isNotBlank()) {
                Text(
                    tool.summary,
                    style = LM.type.caption,
                    color = LM.colors.text3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (tool.durationMs > 0) {
            Text("${tool.durationMs} ms", style = LM.type.caption, color = LM.colors.text3)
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
                SecondaryButton("Rehne do", modifier = Modifier.weight(1f), onClick = onDecline)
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
    onEffort: (Effort) -> Unit,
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
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "\u00d7",
                                style = LM.type.caption,
                                color = LM.colors.text3,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onRemoveAttachment(block.label) }
                                    .padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth()) {
                if (state.input.isEmpty()) {
                    Text(
                        "Ask the agent to change your code\u2026",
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
                        label = state.modelLabel
                            .takeIf { it != "no model" }
                            ?.removeSuffix(".gguf")
                            ?.take(16)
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
                    ChipButton(
                        label = state.effort.label,
                        tone = LM.colors.text2,
                        onClick = { effortMenu = true },
                    )
                    DropdownMenu(
                        expanded = effortMenu,
                        onDismissRequest = { effortMenu = false },
                        containerColor = LM.colors.surface3,
                    ) {
                        for (level in Effort.entries) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        level.label,
                                        style = LM.type.body,
                                        color = if (level == state.effort) LM.colors.signal else LM.colors.text,
                                    )
                                },
                                onClick = {
                                    effortMenu = false
                                    onEffort(level)
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                Box(
                    modifier = Modifier
                        .size(40.dp)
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

        state.notice?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = LM.type.caption, color = LM.colors.text3)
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
            .size(34.dp)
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
            .clip(CircleShape)
            .border(1.dp, LM.colors.line2, CircleShape)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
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
