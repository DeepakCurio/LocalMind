package dev.localmind.ui.code

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.theme.LM

@Composable
fun CodeScreen(
    state: CodeUiState,
    onPathChange: (String) -> Unit,
    onDiffChange: (String) -> Unit,
    onPreview: () -> Unit,
    onApply: () -> Unit,
    onReset: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(
            title = "Code",
            subtitle = "One file, one diff, preview before it is written",
        )
        Divider()

        Column(Modifier.padding(20.dp)) {
            Field(
                label = "File",
                value = state.path,
                placeholder = "notes/app.kt",
                onChange = onPathChange,
                singleLine = true,
            )
            Spacer(Modifier.height(12.dp))
            Field(
                label = "Diff",
                value = state.diff,
                placeholder = "@@ -12,4 +12,6 @@\n val ctx = assemble(prompt)\n+val res = gate.check(call)\n+ctx += res.observe()",
                onChange = onDiffChange,
                singleLine = false,
            )

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Preview", modifier = Modifier.weight(1f), onClick = onPreview)
                PrimaryButton(
                    "Apply",
                    modifier = Modifier.weight(1f),
                    enabled = state.preview != null && !state.busy,
                    onClick = onApply,
                )
            }

            state.preview?.let { preview ->
                Spacer(Modifier.height(14.dp))
                LMCard {
                    Column {
                        Text("Preview", style = LM.type.caption, color = LM.colors.text3)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            preview,
                            style = LM.type.mono,
                            color = LM.colors.text2,
                            maxLines = 40,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            (state.status ?: state.error)?.let { message ->
                Spacer(Modifier.height(12.dp))
                Text(
                    message,
                    style = LM.type.body,
                    color = if (state.error != null) LM.colors.danger else LM.colors.signal,
                )
            }

            if (state.applied) {
                Spacer(Modifier.height(12.dp))
                SecondaryButton("Start another", modifier = Modifier.fillMaxWidth(), onClick = onReset)
            }

            Spacer(Modifier.height(20.dp))
            Text(
                "The model proposes; the diff is the contract. Anything the applier cannot place " +
                    "exactly is rejected rather than half written.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    placeholder: String,
    onChange: (String) -> Unit,
    singleLine: Boolean,
) {
    Column {
        Text(label, style = LM.type.caption, color = LM.colors.text3)
        Spacer(Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(11.dp))
                .border(1.dp, LM.colors.line2, RoundedCornerShape(11.dp))
                .background(LM.colors.surface)
                .padding(12.dp),
        ) {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    style = LM.type.mono,
                    color = LM.colors.text3,
                    maxLines = if (singleLine) 1 else 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = singleLine,
                textStyle = LM.type.mono.copy(color = LM.colors.text),
                cursorBrush = SolidColor(LM.colors.signal),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 24.dp, max = if (singleLine) 40.dp else 240.dp),
            )
        }
    }
}
