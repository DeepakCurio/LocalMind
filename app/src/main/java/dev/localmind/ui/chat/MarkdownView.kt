package dev.localmind.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.localmind.ui.common.Space
import dev.localmind.ui.theme.JetBrainsMono
import dev.localmind.ui.theme.LM

/**
 * The assistant's answer, rendered instead of dumped.
 *
 * Three things a plain `Text` could not do, and this app needs constantly: a
 * fenced code block that copies in one tap, a table that reads as a table, and
 * headings and lists that do not arrive as literal asterisks.
 *
 * Parsing is memoised on the text, so a streaming answer re-parses only when the
 * text actually changed.
 */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { Markdown.parse(text) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Paragraph -> Text(
                    inline(block.text),
                    style = LM.type.body,
                    color = LM.colors.text,
                )

                is MdBlock.Heading -> Text(
                    inline(block.text),
                    style = if (block.level <= 2) LM.type.heading else LM.type.body,
                    color = LM.colors.text,
                    modifier = Modifier.padding(top = Space.xs),
                )

                is MdBlock.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    for (item in block.items) BulletRow("•", item)
                }

                is MdBlock.Ordered -> Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    for ((index, item) in block.items.withIndex()) BulletRow("${index + 1}.", item)
                }

                is MdBlock.Code -> CodeBlock(block.language, block.code)

                is MdBlock.Table -> MdTable(block.header, block.rows)

                is MdBlock.Quote -> Row(
                    Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                ) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(LM.colors.line3),
                    )
                    Spacer(Modifier.width(Space.m))
                    Text(inline(block.text), style = LM.type.body, color = LM.colors.text2)
                }

                MdBlock.Rule -> Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(LM.colors.line),
                )
            }
        }
    }
}

@Composable
private fun BulletRow(marker: String, text: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            marker,
            style = LM.type.body,
            color = LM.colors.text3,
            modifier = Modifier.widthIn(min = 18.dp),
        )
        Spacer(Modifier.width(Space.xs))
        Text(inline(text), style = LM.type.body, color = LM.colors.text)
    }
}

/**
 * A code block: language on the left, Copy on the right, and the code scrolling
 * sideways rather than wrapping — a wrapped `if` statement is a bug you cannot
 * see.
 */
@Composable
fun CodeBlock(language: String, code: String) {
    val clipboard = LocalClipboardManager.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LM.colors.surface4)
            .border(1.dp, LM.colors.line, shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Space.m, end = Space.s, top = Space.s, bottom = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                language.ifBlank { "code" }.lowercase(),
                style = LM.type.label,
                // text-3 is 3.83:1 on raised-2; text-2 is 6.4:1.
                color = LM.colors.text2,
                modifier = Modifier.weight(1f),
            )
            var copied by remember { mutableStateOf(false) }
            LaunchedEffect(copied) {
                if (copied) {
                    kotlinx.coroutines.delay(1500)
                    copied = false
                }
            }
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(LM.colors.surface3)
                    .clickable {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    }
                    .padding(horizontal = Space.m),
                contentAlignment = Alignment.Center,
            ) {
                // The answer-level copy shows a tick; this one showed nothing at
                // all, so there was no way to know the tap had worked.
                Text(
                    if (copied) "Copied" else "Copy",
                    style = LM.type.caption,
                    color = if (copied) LM.colors.ok else LM.colors.text2,
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = Space.m, end = Space.m, bottom = Space.m),
        ) {
            Text(
                code,
                style = LM.type.code,
                color = LM.colors.text,
                softWrap = false,
            )
        }
    }
}

/**
 * A table with a header row and borders. Columns share the width and cells wrap,
 * which is what a 360dp screen can actually do with three columns.
 */
@Composable
fun MdTable(header: List<String>, rows: List<List<String>>) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, LM.colors.line, shape),
    ) {
        Row(Modifier.fillMaxWidth().background(LM.colors.surface3)) {
            for (cell in header) TableCell(cell, header = true)
        }
        for (row in rows) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(LM.colors.line))
            Row(Modifier.fillMaxWidth()) {
                for (index in header.indices) {
                    TableCell(row.getOrElse(index) { "" }, header = false)
                }
            }
        }
    }
}

@Composable
private fun RowScope.TableCell(text: String, header: Boolean) {
    Text(
        inline(text),
        style = if (header) LM.type.caption else LM.type.body,
        color = if (header) LM.colors.text2 else LM.colors.text,
        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .weight(1f)
            .padding(horizontal = Space.m, vertical = Space.s),
    )
}

/**
 * `code`, **bold** and *italic*, in one pass. Everything else is left alone,
 * including a lone asterisk, because a model writes `2 * 3` far more often than
 * it writes emphasis.
 */
fun inline(text: String): AnnotatedString = buildAnnotatedString {
    var index = 0
    while (index < text.length) {
        when {
            text.startsWith("`", index) -> {
                val end = text.indexOf('`', index + 1)
                if (end > index) {
                    withStyle(SpanStyle(fontFamily = JetBrainsMono, fontSize = 12.5.sp)) {
                        append(text.substring(index + 1, end))
                    }
                    index = end + 1
                } else {
                    append(text[index])
                    index++
                }
            }

            text.startsWith("**", index) -> {
                val end = text.indexOf("**", index + 2)
                if (end > index) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                        append(text.substring(index + 2, end))
                    }
                    index = end + 2
                } else {
                    append(text[index])
                    index++
                }
            }

            text[index] == '*' -> {
                val end = text.indexOf('*', index + 1)
                // "2 * 3 * 4" is multiplication: emphasis needs a non-space
                // character just inside both asterisks.
                if (end > index + 1 && text[index + 1] != ' ' && text[end - 1] != ' ') {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(text.substring(index + 1, end))
                    }
                    index = end + 1
                } else {
                    append(text[index])
                    index++
                }
            }

            else -> {
                append(text[index])
                index++
            }
        }
    }
}
