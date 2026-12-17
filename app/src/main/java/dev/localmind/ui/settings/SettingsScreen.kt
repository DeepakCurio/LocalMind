package dev.localmind.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.MetaRow
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.common.ToggleRow
import dev.localmind.ui.theme.LM
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onAutoWrite: (Boolean) -> Unit,
    onConfirmDelete: (Boolean) -> Unit,
    onConfirmShare: (Boolean) -> Unit,
    onAllowNetwork: (Boolean) -> Unit,
    onThinking: (Boolean) -> Unit,
    onLiteMode: (Boolean) -> Unit,
    onContextSize: (Int) -> Unit,
    onExportAudit: () -> Unit,
    onClearAudit: () -> Unit,
    onWipe: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(title = "Settings", subtitle = "Sab kuch phone par")
        Divider()

        Column(Modifier.padding(20.dp)) {
            SectionLabel("AGENT")
            LMCard {
                Column {
                    ToggleRow(
                        label = "File likhna apne aap",
                        description = "Writes run without asking, with a 5 second undo",
                        checked = state.settings.allowAutoWrite,
                        onChange = onAutoWrite,
                    )
                    ToggleRow(
                        label = "Delete par poochho",
                        description = "Every delete waits for a tap",
                        checked = state.settings.confirmDelete,
                        onChange = onConfirmDelete,
                    )
                    ToggleRow(
                        label = "Share par poochho",
                        description = "The share sheet never opens on its own",
                        checked = state.settings.confirmShare,
                        onChange = onConfirmShare,
                    )
                    ToggleRow(
                        label = "Thinking block",
                        description = "Off gives answers about 3x faster",
                        checked = state.settings.thinkingEnabled,
                        onChange = onThinking,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("INTERNET")
            LMCard {
                Column {
                    ToggleRow(
                        label = "Search aur page padhna",
                        description = "Off by default. Nothing leaves the phone while this is off",
                        checked = state.settings.allowNetwork,
                        onChange = onAllowNetwork,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("MODEL")
            LMCard {
                Column {
                    ToggleRow(
                        label = "Lite mode",
                        description = "IQ4_XS + 2048 context when RAM is tight",
                        checked = state.settings.liteMode,
                        onChange = onLiteMode,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Context", style = LM.type.body, color = LM.colors.text)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        ContextChip("2048", state.settings.contextSize == 2048) { onContextSize(2048) }
                        Spacer(Modifier.width(8.dp))
                        ContextChip("4096", state.settings.contextSize == 4096) { onContextSize(4096) }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "4096 is the ceiling on 8 GB. 8192 gets the app killed by the low-memory killer.",
                        style = LM.type.caption,
                        color = LM.colors.text3,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("PHONE")
            LMCard {
                Column {
                    MetaRow("RAM", "${state.health.memoryFreeMb} MB free of ${state.health.memoryTotalMb} MB")
                    MetaRow("Storage", String.format(Locale.ENGLISH, "%.0f GB free", state.health.storageFreeGb))
                    MetaRow(
                        "Battery",
                        "${state.health.batteryPercent}% · ${String.format(Locale.ENGLISH, "%.0f", state.health.batteryTempC)}°C" +
                            if (state.health.charging) " · charging" else "",
                    )
                    MetaRow(
                        "Thermal",
                        when (state.health.thermalStatus) {
                            0 -> "cool"
                            1, 2 -> "warm"
                            3, 4 -> "hot, context will drop"
                            else -> "critical"
                        },
                        tone = if (state.health.thermalStatus >= 3) LM.colors.waiting else null,
                    )
                    if (state.health.powerSaver) {
                        MetaRow("Battery saver", "on", tone = LM.colors.waiting)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("AUDIT LOG")
            LMCard {
                Column {
                    if (state.audit.isEmpty()) {
                        Text(
                            "Kuch nahi hua abhi tak. Har tool call yahan aayega.",
                            style = LM.type.body,
                            color = LM.colors.text2,
                        )
                    } else {
                        val formatter = SimpleDateFormat("d MMM, HH:mm", Locale.ENGLISH)
                        for (record in state.audit.take(10)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(record.tool, style = LM.type.mono, color = LM.colors.text)
                                    Text(
                                        record.summary,
                                        style = LM.type.caption,
                                        color = LM.colors.text3,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    formatter.format(Date(record.at)),
                                    style = LM.type.caption,
                                    color = LM.colors.text3,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row {
                        SecondaryButton("Export", modifier = Modifier.weight(1f), onClick = onExportAudit)
                        Spacer(Modifier.width(8.dp))
                        SecondaryButton("Clear", modifier = Modifier.weight(1f), onClick = onClearAudit)
                    }
                    state.auditExport?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            it.take(400),
                            style = LM.type.mono,
                            color = LM.colors.text3,
                            maxLines = 8,
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("DATA")
            SecondaryButton("Delete all data", modifier = Modifier.fillMaxWidth(), onClick = onWipe)
            Spacer(Modifier.height(6.dp))
            Text(
                "Conversations, memory, audit and trash are deleted. Downloaded models stay.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )

            state.message?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, style = LM.type.caption, color = LM.colors.signal)
            }

            Spacer(Modifier.height(28.dp))
            Text(
                "LocalMind 1.0.0 · on-device, no cloud",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
        }
    }
}

@Composable
private fun ContextChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = LM.type.caption,
        color = if (selected) LM.colors.signal else LM.colors.text2,
        modifier = Modifier
            .padding(end = 8.dp)
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, if (selected) LM.colors.signal else LM.colors.line2, RoundedCornerShape(9.dp))
            .background(LM.colors.surface)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clickable(onClick = onClick),
    )
}
