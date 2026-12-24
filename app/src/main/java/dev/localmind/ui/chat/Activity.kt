package dev.localmind.ui.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.localmind.agent.AgentState
import dev.localmind.ui.theme.LM
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * What the agent is doing, while it is doing it.
 *
 * A 2B model on a phone takes seconds before the first token: the prompt has to
 * be evaluated, and in thinking mode a reasoning block comes first. The screen
 * used to answer that wait with a single ellipsis, which reads as a hang. This is
 * the same information the model actually has — the phase, the elapsed time and
 * the reasoning as it arrives — so the wait is legible instead of blank.
 *
 * It is a status display, not decoration: every line here comes from a real
 * event, and the timer stops the moment the turn ends.
 */
@Composable
fun ThinkingState(
    state: AgentState,
    reasoningTail: String?,
    round: Int,
    totalRounds: Int,
    /** The agent's own sentence, e.g. "Phone is 44°C — paused until it cools". */
    detail: String = "",
) {
    var elapsed by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            elapsed++
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PulsingDots()
            Spacer(Modifier.width(10.dp))
            Text(
                phaseLabel(state, round, totalRounds),
                style = LM.type.caption,
                color = LM.colors.text2,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${elapsed}s",
                style = LM.type.mono,
                color = LM.colors.text3,
            )
        }
        // The agent's own sentence about a wait it is in: a thermal pause, a
        // full context. Without this the pause read as a hang.
        detail.takeIf { it.isNotBlank() }?.let { line ->
            Spacer(Modifier.height(6.dp))
            Text(
                line,
                style = LM.type.caption,
                color = LM.colors.text2,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // The last thing the model said to itself, so a long wait has content.
        reasoningTail?.takeIf { it.isNotBlank() }?.let { tail ->
            Spacer(Modifier.height(6.dp))
            Text(
                tail,
                style = LM.type.caption,
                color = LM.colors.text3,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The phase, in the words a user would use. */
private fun phaseLabel(state: AgentState, round: Int, totalRounds: Int): String {
    val step = if (totalRounds > 1) " · step $round of $totalRounds" else ""
    return when (state) {
        AgentState.IDLE -> "Starting"
        AgentState.UNDERSTAND -> "Reading the request"
        AgentState.INSPECT -> "Inspecting the project"
        AgentState.PLAN -> "Planning$step"
        AgentState.EXECUTE -> "Working$step"
        AgentState.AWAIT_APPROVAL -> "Waiting for your approval"
        AgentState.VERIFY -> "Checking the result"
        AgentState.COMPLETE -> "Done"
        AgentState.NEEDS_CLARIFICATION -> "Needs a clearer request"
        AgentState.BLOCKED_BY_PERMISSION -> "Blocked by a permission"
        AgentState.TOOL_ERROR -> "A tool failed"
        AgentState.MODEL_ERROR -> "The model failed"
        AgentState.CANCELLED -> "Stopped"
        AgentState.BUDGET_EXCEEDED -> "Out of steps"
        AgentState.ROLLBACK_REQUIRED -> "A change needs undoing"
    }
}

@Composable
private fun PulsingDots() {
    val transition = rememberInfiniteTransition(label = "thinking")
    val alpha by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dot",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { index ->
            // Staggered so the row reads as motion rather than three blinking dots.
            val a = if (index == 0) alpha else if (index == 1) (alpha + 0.33f).coerceAtMost(1f) else (alpha + 0.66f).coerceAtMost(1f)
            Box(
                Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(LM.colors.signal.copy(alpha = a)),
            )
        }
    }
}

/**
 * The tool calls of one turn, as a rail.
 *
 * A dot per step on a vertical line, with the tool's name and its argument on the
 * chip. The dot's colour is the only colour: green finished, amber running, red
 * failed — the same three the rest of the app uses, and never the accent, which
 * means "interactive".
 */
@Composable
fun ActivityRail(tools: List<ToolRow>) {
    if (tools.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        tools.forEachIndexed { index, tool ->
            // The dot used to jump from amber to green to red; the rail is the
            // thing the eye follows while a task runs, so it eases instead.
            val dotTone by animateColorAsState(
                targetValue = statusColor(tool.status),
                animationSpec = tween(150),
                label = "tool-dot",
            )
            Row(Modifier.fillMaxWidth()) {
                // The rail: a line through every dot, stopping at the last one.
                Box(
                    Modifier
                        .width(16.dp)
                        .height(if (index == tools.lastIndex) 22.dp else 34.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (index != tools.lastIndex) {
                        Box(
                            Modifier
                                .padding(top = 12.dp)
                                .width(1.dp)
                                .height(24.dp)
                                .background(LM.colors.line),
                        )
                    }
                    Box(
                        Modifier
                            .padding(top = 6.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotTone),
                    )
                }
                Spacer(Modifier.width(8.dp))
                ToolChip(tool, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ToolChip(tool: ToolRow, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val hasDetail = tool.summary.isNotBlank() || tool.args.isNotBlank()
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = hasDetail) { expanded = !expanded }
            .padding(vertical = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tool.name,
                style = LM.type.mono,
                color = LM.colors.text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            argSummary(tool.args)?.let { summary ->
                Spacer(Modifier.width(8.dp))
                Text(
                    summary,
                    style = LM.type.caption,
                    color = LM.colors.text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (tool.durationMs > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    String.format(Locale.ENGLISH, "%dms", tool.durationMs),
                    style = LM.type.caption,
                    color = LM.colors.text3,
                )
            }
        }
        if (expanded && hasDetail) {
            Spacer(Modifier.height(4.dp))
            Text(
                tool.summary.ifBlank { tool.args },
                style = LM.type.caption,
                color = if (tool.status == ToolStatus.FAILED) LM.colors.danger else LM.colors.text3,
                maxLines = 8,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun statusColor(status: ToolStatus): Color = when (status) {
    ToolStatus.OK -> LM.colors.ok
    ToolStatus.FAILED -> LM.colors.danger
    ToolStatus.WAITING -> LM.colors.waiting
    ToolStatus.RUNNING -> LM.colors.waiting
}

/**
 * The most useful part of a tool's arguments: the path, the query, the command.
 *
 * Raw JSON on a chip is noise; `src/Main.kt` is the thing the user recognises.
 */
internal fun argSummary(args: String): String? {
    if (args.isBlank()) return null
    val keys = listOf("path", "query", "command", "pattern", "url", "name", "file")
    for (key in keys) {
        val match = Regex("\"" + key + "\"\\s*:\\s*\"([^\"]{1,120})\"").find(args)
        if (match != null) return match.groupValues[1].substringAfterLast('/').ifBlank { match.groupValues[1] }
    }
    val compact = args.replace(Regex("\\s+"), " ")
    return compact.take(60)
}
