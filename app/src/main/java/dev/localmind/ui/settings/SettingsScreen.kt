package dev.localmind.ui.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import dev.localmind.inference.EngineState
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.MetaRow
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.common.ToggleRow
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LMIcons
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onAutoWrite: (Boolean) -> Unit,
    onConfirmDelete: (Boolean) -> Unit,
    onConfirmShare: (Boolean) -> Unit,
    onPatchApproval: (Boolean) -> Unit,
    onNetwork: (Boolean) -> Unit,
    onBrowserAutomation: (Boolean) -> Unit,
    onThinking: (Boolean) -> Unit,
    onContext: (Int) -> Unit,
    onGpuLayers: (Int) -> Unit,
    onUnverifiedModels: (Boolean) -> Unit,
    onExportAudit: () -> Unit,
    onClearAudit: () -> Unit,
    onUnloadModel: () -> Unit,
    onWipe: () -> Unit,
    onBatteryExemption: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenProject: () -> Unit,
    onOpenChanges: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenJobs: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(title = "Settings", subtitle = "Everything on this device", icon = LMIcons.Chip)
        Divider()

        Column(Modifier.padding(20.dp)) {
            // The drawer no longer lists the work surfaces; they live here.
            SectionLabel("WORKSPACE")
            LMCard {
                Column {
                    SettingsLink("Model", "Download, verify and load a GGUF", LMIcons.Chip, onOpenModels)
                    SettingsLink("Project", "Choose the folder the agent may touch", LMIcons.Folder, onOpenProject)
                    SettingsLink("Changes", "Patches waiting for your approval", LMIcons.Diff, onOpenChanges)
                    SettingsLink("Browser", "Controlled web pages and research", LMIcons.Globe, onOpenBrowser)
                    SettingsLink("Jobs", "Builds, tests and their real exit codes", LMIcons.Terminal, onOpenJobs)
                }
            }

            SectionLabel("AGENT PERMISSIONS")
            LMCard {
                Column {
                    ToggleRow(
                        label = "Patch approval",
                        description = "Every diff waits for your tap. Leave this on.",
                        checked = state.settings.requirePatchApproval,
                        onChange = onPatchApproval,
                    )
                    ToggleRow(
                        label = "Auto-write (narrow)",
                        description = "Only text files inside the workspace, under 64 KB, never .git or secrets",
                        checked = state.settings.allowAutoWrite,
                        onChange = onAutoWrite,
                    )
                    ToggleRow(
                        label = "Delete par poochho",
                        description = "Deletes always ask, even in auto-write",
                        checked = state.settings.confirmDelete,
                        onChange = onConfirmDelete,
                    )
                    ToggleRow(
                        label = "Share par poochho",
                        description = "The share sheet never opens on its own",
                        checked = state.settings.confirmShare,
                        onChange = onConfirmShare,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("NETWORK")
            LMCard {
                Column {
                    ToggleRow(
                        label = "Web research",
                        description = "Search and read pages. Off by default; nothing leaves the phone while off",
                        checked = state.settings.allowNetwork,
                        onChange = onNetwork,
                    )
                    ToggleRow(
                        label = "Browser automation",
                        description = "A second, separate grant: lets the agent click and type on a live page",
                        checked = state.settings.allowBrowserAutomation,
                        onChange = onBrowserAutomation,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("MODEL")
            LMCard {
                Column {
                    MetaRow(
                        "Engine",
                        when (state.engine.phase) {
                            EngineState.Phase.UNLOADED -> "unloaded"
                            EngineState.Phase.LOADING -> "loading"
                            EngineState.Phase.READY -> "ready"
                            EngineState.Phase.GENERATING -> "generating"
                            EngineState.Phase.UNLOADING -> "unloading"
                            EngineState.Phase.FAILED -> "failed"
                        },
                    )
                    MetaRow("Load time", "${state.engine.loadDurationMs} ms")
                    ToggleRow(
                        label = "Thinking block",
                        description = "Off is faster. Benchmark it before turning it on",
                        checked = state.settings.thinkingEnabled,
                        onChange = onThinking,
                    )
                    ToggleRow(
                        label = "Accept unverified models",
                        description = "Allow a download whose SHA-256 is not recorded. Off is safer",
                        checked = state.settings.allowUnverifiedModels,
                        onChange = onUnverifiedModels,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Background", style = LM.type.body, color = LM.colors.text)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Inference and jobs run in a foreground service. Some phones stop even that; " +
                            "ask the system to leave LocalMind alone.",
                        style = LM.type.caption,
                        color = LM.colors.text3,
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        "Allow background running",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onBatteryExemption,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("Context", style = LM.type.body, color = LM.colors.text)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Chip("2048", state.settings.contextSize == 2048) { onContext(2048) }
                        Spacer(Modifier.width(8.dp))
                        Chip("4096", state.settings.contextSize == 4096) { onContext(4096) }
                        Spacer(Modifier.width(8.dp))
                        Chip("8192", state.settings.contextSize == 8192) { onContext(8192) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "4096 is the default. 8192 gives the model room to write a longer file, " +
                            "and costs more RAM for the KV cache.",
                        style = LM.type.caption,
                        color = LM.colors.text3,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("GPU layers: ${state.settings.gpuLayers}", style = LM.type.body, color = LM.colors.text)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        Chip("CPU (0)", state.settings.gpuLayers == 0) { onGpuLayers(0) }
                        Spacer(Modifier.width(8.dp))
                        Chip("All (99)", state.settings.gpuLayers == 99) { onGpuLayers(99) }
                    }
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton("Unload model", modifier = Modifier.fillMaxWidth(), onClick = onUnloadModel)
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
                        "${state.health.batteryPercent}% · " +
                            String.format(Locale.ENGLISH, "%.0f", state.health.batteryTempC) + "°C" +
                            if (state.health.charging) " · charging" else "",
                    )
                    MetaRow(
                        "Thermal",
                        state.health.thermalLabel,
                        tone = if (state.health.thermalThrottle) LM.colors.waiting else null,
                    )
                    if (state.health.lowRam) MetaRow("Low-RAM device", "yes", tone = LM.colors.waiting)
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("AUDIT LOG")
            LMCard {
                Column {
                    if (state.audit.isEmpty()) {
                        Text(
                            "Nothing yet. Every tool call will appear here.",
                            style = LM.type.body,
                            color = LM.colors.text2,
                        )
                    } else {
                        val formatter = SimpleDateFormat("d MMM HH:mm", Locale.ENGLISH)
                        for (record in state.audit.take(8)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(record.tool, style = LM.type.mono, color = LM.colors.text)
                                    Text(record.summary, style = LM.type.caption, color = LM.colors.text3, maxLines = 1)
                                }
                                Text(formatter.format(Date(record.at)), style = LM.type.caption, color = LM.colors.text3)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Export", modifier = Modifier.weight(1f), onClick = onExportAudit)
                        SecondaryButton("Clear", modifier = Modifier.weight(1f), onClick = onClearAudit)
                    }
                    state.auditExport?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it.take(300), style = LM.type.mono, color = LM.colors.text3, maxLines = 8)
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("DATA AND PRIVACY")
            LMCard {
                Column {
                    Text(
                        "Nothing is backed up. The chat database, audit log, memory, browser " +
                            "session and models are excluded from cloud backup and device transfer.",
                        style = LM.type.caption,
                        color = LM.colors.text2,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            SecondaryButton("Delete all local data", modifier = Modifier.fillMaxWidth(), onClick = onWipe)
            Spacer(Modifier.height(6.dp))
            Text(
                "Conversations, memory, audit, trash and the browser session are deleted. Downloaded models stay.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )

            state.message?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, style = LM.type.caption, color = LM.colors.signal)
            }

            Spacer(Modifier.height(24.dp))
            Text("LocalMind 1.1.0 · on-device · no cloud", style = LM.type.caption, color = LM.colors.text3)
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = LM.type.caption,
        color = if (selected) LM.colors.signal else LM.colors.text2,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, if (selected) LM.colors.signal else LM.colors.line2, RoundedCornerShape(9.dp))
            .background(LM.colors.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** A row that opens another screen. */
@Composable
private fun SettingsLink(
    title: String,
    detail: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = LM.colors.text3, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = LM.type.body, color = LM.colors.text)
            Text(detail, style = LM.type.caption, color = LM.colors.text3)
        }
        Icon(LMIcons.Chevron, contentDescription = null, tint = LM.colors.text3, modifier = Modifier.size(14.dp))
    }
}
