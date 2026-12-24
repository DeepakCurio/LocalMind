package dev.localmind.ui.settings

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.localmind.BuildConfig
import dev.localmind.data.settings.AppSettings
import dev.localmind.ui.common.DangerButton
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.common.Space
import dev.localmind.ui.common.ToggleRow
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LMIcons

/**
 * Settings, as a category index with a page per category.
 *
 * It used to be one long scroll that mixed agent permissions, runtime knobs, the
 * workspace links and destructive actions in the order they were written. That
 * is not a settings screen, it is a list of everything the app can do. Now:
 * eight categories, each with a one-line summary of its current state, and one
 * page behind each.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    notificationPermissionGranted: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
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
    onTheme: (String) -> Unit,
    onAllFiles: () -> Unit,
    onClose: () -> Unit,
) {
    var page by remember { mutableStateOf(SettingsPage.Index) }

    // Back from a sub-page goes to the index; back from the index leaves
    // Settings. Before this, the second one fell through to the Activity and
    // closed the app, because Settings is not a NavHost destination.
    BackHandler {
        if (page != SettingsPage.Index) page = SettingsPage.Index else onClose()
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        if (page == SettingsPage.Index) {
            ScreenTitle(
                title = "Settings",
                subtitle = "Everything on this device",
                icon = LMIcons.Chip,
            )
        } else {
            ScreenTitle(
                title = page.title,
                subtitle = page.summary,
                icon = page.icon,
            )
        }
        Divider()

        Column(Modifier.padding(Space.xl)) {
            when (page) {
                SettingsPage.Index -> CategoryIndex(state, onSelect = { page = it })

                SettingsPage.General -> GeneralPage(state, onTheme)
                SettingsPage.Model -> ModelPage(
                    state = state,
                    onContext = onContext,
                    onGpuLayers = onGpuLayers,
                    onThinking = onThinking,
                    onUnload = onUnloadModel,
                    onOpenModels = onOpenModels,
                )
                SettingsPage.Agent -> AgentPage(
                    state = state,
                    onPatchApproval = onPatchApproval,
                    onAutoWrite = onAutoWrite,
                    onConfirmDelete = onConfirmDelete,
                    onConfirmShare = onConfirmShare,
                    onUnverifiedModels = onUnverifiedModels,
                )
                SettingsPage.Workspace -> WorkspacePage(
                    state = state,
                    onOpenProject = onOpenProject,
                    onOpenChanges = onOpenChanges,
                    onOpenJobs = onOpenJobs,
                    onAllFiles = onAllFiles,
                )
                SettingsPage.Network -> NetworkPage(
                    state = state,
                    onNetwork = onNetwork,
                    onBrowserAutomation = onBrowserAutomation,
                    onOpenBrowser = onOpenBrowser,
                )
                SettingsPage.Storage -> StoragePage(
                    state = state,
                    onExportAudit = onExportAudit,
                    onClearAudit = onClearAudit,
                    onWipe = onWipe,
                    onBatteryExemption = onBatteryExemption,
                    onOpenModels = onOpenModels,
                )
                SettingsPage.Diagnostics -> DiagnosticsPage(
                    state = state,
                    notificationPermissionGranted = notificationPermissionGranted,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                )
                SettingsPage.About -> AboutPage(state)
            }
        }
    }
}

/** The eight categories, and what each one currently says about itself. */
enum class SettingsPage(val title: String, val icon: ImageVector, val summary: String) {
    Index("Settings", LMIcons.Chip, ""),
    General("General", LMIcons.Cog, "Appearance and language"),
    Model("AI & Model", LMIcons.Chip, "Model, context and memory"),
    Agent("Agent", LMIcons.Terminal, "Approvals and tool permissions"),
    Workspace("Workspace", LMIcons.Folder, "Project folder and index"),
    Network("Network & Browser", LMIcons.Globe, "Web research and automation"),
    Storage("Storage & Data", LMIcons.Trash, "Audit log, cache and local data"),
    Diagnostics("Diagnostics", LMIcons.Warning, "Device, memory and engine"),
    About("About", LMIcons.Info, "Version, licences and privacy"),
}

@Composable
private fun CategoryIndex(state: SettingsUiState, onSelect: (SettingsPage) -> Unit) {
    val loaded = state.engine.phase.name.lowercase()
    val mode = when (state.settings.themeMode) {
        AppSettings.THEME_LIGHT -> "Light"
        AppSettings.THEME_DARK -> "Dark"
        else -> "System"
    }

    LMCard {
        Column {
            CategoryRow(SettingsPage.General, "Appearance · $mode", onSelect)
            CategoryRow(SettingsPage.Model, "$loaded · ${state.settings.contextSize} ctx", onSelect)
            CategoryRow(
                SettingsPage.Agent,
                if (state.settings.requirePatchApproval) "approval required" else "approval off",
                onSelect,
            )
            CategoryRow(
                SettingsPage.Workspace,
                if (state.settings.workspaceUri.isNullOrBlank()) "no folder" else "folder chosen",
                onSelect,
            )
            CategoryRow(
                SettingsPage.Network,
                when {
                    state.settings.allowBrowserAutomation -> "research + automation"
                    state.settings.allowNetwork -> "research on"
                    else -> "offline"
                },
                onSelect,
            )
            CategoryRow(SettingsPage.Storage, "audit log and local data", onSelect)
            CategoryRow(SettingsPage.Diagnostics, "${state.health.memoryFreeMb} MB free", onSelect)
            CategoryRow(SettingsPage.About, "${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE}", onSelect)
        }
    }

    Spacer(Modifier.height(Space.m))
    Text(
        "Everything here is stored on this device and applied immediately. " +
            "Nothing is synced, and there is no account.",
        style = LM.type.caption,
        color = LM.colors.text3,
    )
}

@Composable
private fun CategoryRow(page: SettingsPage, detail: String, onSelect: (SettingsPage) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onSelect(page) }
            .padding(vertical = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(page.icon, contentDescription = null, tint = LM.colors.text3, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(page.title, style = LM.type.body, color = LM.colors.text)
            Text(detail, style = LM.type.caption, color = LM.colors.text3)
        }
        Icon(LMIcons.Chevron, contentDescription = null, tint = LM.colors.text3, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun GeneralPage(state: SettingsUiState, onTheme: (String) -> Unit) {
    SectionLabel("Appearance")
    LMCard {
        Column {
            Text("Theme", style = LM.type.body, color = LM.colors.text)
            Spacer(Modifier.height(Space.s))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Option("System", state.settings.themeMode == AppSettings.THEME_SYSTEM) {
                    onTheme(AppSettings.THEME_SYSTEM)
                }
                Option("Light", state.settings.themeMode == AppSettings.THEME_LIGHT) {
                    onTheme(AppSettings.THEME_LIGHT)
                }
                Option("Dark", state.settings.themeMode == AppSettings.THEME_DARK) {
                    onTheme(AppSettings.THEME_DARK)
                }
            }
            Spacer(Modifier.height(Space.s))
            Text(
                "System follows the phone. Light is the same palette inverted, not a second design.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
        }
    }

    SectionLabel("Language")
    LMCard {
        Text(
            "The interface is English. The agent understands Hindi, Hinglish and English prompts.",
            style = LM.type.caption,
            color = LM.colors.text2,
        )
    }
}

@Composable
private fun ModelPage(
    state: SettingsUiState,
    onContext: (Int) -> Unit,
    onGpuLayers: (Int) -> Unit,
    onThinking: (Boolean) -> Unit,
    onUnload: () -> Unit,
    onOpenModels: () -> Unit,
) {
    SectionLabel("Model")
    LMCard {
        Column {
            Text(
                state.settings.activeModelFile?.takeIf { it.isNotBlank() } ?: "No model selected",
                style = LM.type.body,
                color = LM.colors.text,
            )
            Text(
                "Engine: ${state.engine.phase.name.lowercase()}" +
                    if (state.engine.error.isNullOrBlank()) "" else " · ${state.engine.error}",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
            Spacer(Modifier.height(Space.m))
            SecondaryButton("Open the model catalog", Modifier.fillMaxWidth(), onClick = onOpenModels)
            Spacer(Modifier.height(Space.s))
            SecondaryButton("Unload the model", Modifier.fillMaxWidth(), onClick = onUnload)
        }
    }

    SectionLabel("Context window")
    LMCard {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                for (size in listOf(2048, 4096, 8192)) {
                    Option("$size", state.settings.contextSize == size) { onContext(size) }
                }
            }
            Spacer(Modifier.height(Space.s))
            Text(
                "4096 is the default. 8192 gives the model room to write a longer file and costs " +
                    "more RAM for the KV cache. The prompt assembler uses this number, not a fixed one.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
        }
    }

    SectionLabel("Thinking")
    LMCard {
        ToggleRow(
            label = "Thinking mode",
            description = "Use the model's own reasoning block before the answer. Slower, better on hard code.",
            checked = state.settings.thinkingEnabled,
            onChange = onThinking,
        )
    }

    SectionLabel("GPU layers")
    LMCard {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                for (layers in listOf(0, 10, 99)) {
                    Option(if (layers == 0) "CPU" else "$layers", state.settings.gpuLayers == layers) {
                        onGpuLayers(layers)
                    }
                }
            }
            Spacer(Modifier.height(Space.s))
            Text(
                "0 is CPU, and is what every device has been tested with. A non-zero value is passed " +
                    "to llama.cpp as-is; if the backend cannot use it, the load fails with the reason " +
                    "on the Models screen rather than silently falling back.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
        }
    }
}

@Composable
private fun AgentPage(
    state: SettingsUiState,
    onPatchApproval: (Boolean) -> Unit,
    onAutoWrite: (Boolean) -> Unit,
    onConfirmDelete: (Boolean) -> Unit,
    onConfirmShare: (Boolean) -> Unit,
    onUnverifiedModels: (Boolean) -> Unit,
) {
    SectionLabel("Approvals")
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
                label = "Confirm before delete",
                description = "Ask before removing a file in the workspace",
                checked = state.settings.confirmDelete,
                onChange = onConfirmDelete,
            )
            ToggleRow(
                label = "Confirm before sharing",
                description = "Ask before sending a file out of the app",
                checked = state.settings.confirmShare,
                onChange = onConfirmShare,
            )
        }
    }

    SectionLabel("Model trust")
    LMCard {
        ToggleRow(
            label = "Accept models without a pinned checksum",
            description = "Off means only artifacts with a SHA-256 in the catalog can be installed. " +
                "Turning this on asks once per file and shows the artifact as UNVERIFIED.",
            checked = state.settings.allowUnverifiedModels,
            onChange = onUnverifiedModels,
        )
    }

    Spacer(Modifier.height(Space.m))
    Text(
        "These are the only switches that change what the agent may do. They are enforced in " +
            "PolicyGate, not by the model's cooperation.",
        style = LM.type.caption,
        color = LM.colors.text3,
    )
}

@Composable
private fun WorkspacePage(
    state: SettingsUiState,
    onOpenProject: () -> Unit,
    onOpenChanges: () -> Unit,
    onOpenJobs: () -> Unit,
    onAllFiles: () -> Unit,
) {
    SectionLabel("Project")
    LMCard {
        Column {
            Text(
                if (state.settings.workspaceUri.isNullOrBlank()) "No folder selected" else "Folder granted",
                style = LM.type.body,
                color = LM.colors.text,
            )
            Text(
                "Access arrives through the system folder picker and covers exactly that tree. " +
                    "Revoking it in the system settings makes every file tool fail with a clear message.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
            Spacer(Modifier.height(Space.m))
            SecondaryButton("Choose or change the folder", Modifier.fillMaxWidth(), onClick = onOpenProject)
        }
    }

    SectionLabel("File access")
    LMCard {
        Column {
            MetricRow("All files access", if (state.allFilesGranted) "Granted" else "Not granted")
            Spacer(Modifier.height(Space.s))
            Text(
                "The folder picker grants one tree, which is enough for most projects. Some folders " +
                    "cannot be read that way — a project inside Download, or under Android/data on some " +
                    "phones — and the Project screen shows 0 files for them. This is the permission that " +
                    "fixes that case. It is never requested at launch; Android grants it on its own screen.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
            Spacer(Modifier.height(Space.m))
            SecondaryButton(
                if (state.allFilesGranted) "Manage all files access" else "Allow all files access",
                Modifier.fillMaxWidth(),
                onClick = onAllFiles,
            )
        }
    }

    SectionLabel("Work")
    LMCard {
        Column {
            LinkRow("Changes", "Patches waiting for approval", LMIcons.Diff, onOpenChanges)
            LinkRow("Jobs", "Builds, tests and their real exit codes", LMIcons.Terminal, onOpenJobs)
        }
    }
}

@Composable
private fun NetworkPage(
    state: SettingsUiState,
    onNetwork: (Boolean) -> Unit,
    onBrowserAutomation: (Boolean) -> Unit,
    onOpenBrowser: () -> Unit,
) {
    SectionLabel("Network")
    LMCard {
        Column {
            ToggleRow(
                label = "Web research",
                description = "Fetch pages for answers. Off by default; the model is local either way.",
                checked = state.settings.allowNetwork,
                onChange = onNetwork,
            )
            ToggleRow(
                label = "Browser automation",
                description = "A second, later grant. Clicking on a page is not the same as reading it.",
                checked = state.settings.allowBrowserAutomation,
                onChange = onBrowserAutomation,
            )
        }
    }

    SectionLabel("Checks")
    LMCard {
        Column {
            Text(
                "Requests are https-only, credentials in a URL are refused, and every host is " +
                    "resolved and checked against loopback, private ranges and the metadata endpoints " +
                    "before a byte is fetched — on the first request and on every redirect.",
                style = LM.type.caption,
                color = LM.colors.text2,
            )
            Spacer(Modifier.height(Space.m))
            SecondaryButton("Open the browser", Modifier.fillMaxWidth(), onClick = onOpenBrowser)
        }
    }
}

@Composable
private fun StoragePage(
    state: SettingsUiState,
    onExportAudit: () -> Unit,
    onClearAudit: () -> Unit,
    onWipe: () -> Unit,
    onBatteryExemption: () -> Unit,
    onOpenModels: () -> Unit,
) {
    SectionLabel("Audit log")
    LMCard {
        Column {
            Text(
                "Every tool call, approval and refusal is recorded locally. It never leaves the device " +
                    "unless you copy it out.",
                style = LM.type.caption,
                color = LM.colors.text2,
            )
            Spacer(Modifier.height(Space.m))
            SecondaryButton("Export as JSON", Modifier.fillMaxWidth(), onClick = onExportAudit)
            Spacer(Modifier.height(Space.s))
            SecondaryButton("Clear the audit log", Modifier.fillMaxWidth(), onClick = onClearAudit)
        }
    }

    SectionLabel("Models")
    LMCard {
        Column {
            Text(
                "Models live in the app's private folder. Deleting one frees its full size; " +
                    "a partial download keeps its .part file so it can resume.",
                style = LM.type.caption,
                color = LM.colors.text2,
            )
            Spacer(Modifier.height(Space.m))
            SecondaryButton("Manage models", Modifier.fillMaxWidth(), onClick = onOpenModels)
        }
    }

    SectionLabel("Background")
    LMCard {
        Column {
            Text(
                "Inference and jobs run in a foreground service. Some phones stop even that; " +
                    "ask the system to leave LocalMind alone.",
                style = LM.type.caption,
                color = LM.colors.text2,
            )
            Spacer(Modifier.height(Space.m))
            SecondaryButton("Allow background running", Modifier.fillMaxWidth(), onClick = onBatteryExemption)
        }
    }

    SectionLabel("Delete")
    LMCard(emphasis = dev.localmind.ui.common.Emphasis.Flat) {
        Column {
            Text(
                "Removes every conversation, the audit log, the memory store and the project index. " +
                    "Models stay, because they are a download you already paid for.",
                style = LM.type.caption,
                color = LM.colors.text2,
            )
            Spacer(Modifier.height(Space.m))
            DangerButton("Delete all local data", onClick = onWipe)
        }
    }
}

@Composable
private fun DiagnosticsPage(
    state: SettingsUiState,
    notificationPermissionGranted: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
) {
    SectionLabel("Device")
    LMCard {
        Column {
            MetricRow("RAM free", "${state.health.memoryFreeMb} MB")
            MetricRow("RAM total", "${state.health.memoryTotalMb} MB")
            MetricRow("Storage free", String.format(java.util.Locale.ENGLISH, "%.1f GB", state.health.storageFreeGb))
            MetricRow("Battery", "${state.health.batteryPercent}% · ${String.format(java.util.Locale.ENGLISH, "%.1f", state.health.batteryTempC)} °C")
            MetricRow("Thermal", state.health.thermalLabel)
            MetricRow("Low-RAM device", if (state.health.lowRam) "yes" else "no")
        }
    }

    SectionLabel("Engine")
    LMCard {
        Column {
            MetricRow("Phase", state.engine.phase.name.lowercase())
            MetricRow("Model", state.engine.modelPath?.substringAfterLast('/') ?: "none")
            MetricRow("Context", "${state.engine.contextSize}")
            MetricRow("Backend", state.engine.description.ifBlank { "not in this build" })
            state.engine.error?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(Space.s))
                Text(it, style = LM.type.mono, color = LM.colors.danger)
            }
        }
    }

    SectionLabel("Notifications")
    LMCard {
        Column {
            val notificationStatus = when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> "Not required on this Android version"
                notificationPermissionGranted -> "Allowed"
                else -> "Not allowed"
            }
            MetricRow("Permission", notificationStatus)
            Spacer(Modifier.height(Space.s))
            Text(
                "Used for the ongoing notification while a long model or build job runs. " +
                    "Chat and local work remain available if you decline.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationPermissionGranted) {
                Spacer(Modifier.height(Space.m))
                SecondaryButton(
                    "Allow notifications",
                    Modifier.fillMaxWidth(),
                    onClick = onRequestNotificationPermission,
                )
                Spacer(Modifier.height(Space.s))
                SecondaryButton(
                    "Open notification settings",
                    Modifier.fillMaxWidth(),
                    onClick = onOpenNotificationSettings,
                )
            }
        }
    }
}

@Composable
private fun AboutPage(state: SettingsUiState) {
    SectionLabel("Build")
    LMCard {
        Column {
            MetricRow("Version", BuildConfig.VERSION_NAME)
            MetricRow("Version code", "${BuildConfig.VERSION_CODE}")
            MetricRow("Package", BuildConfig.APPLICATION_ID)
            MetricRow("Engine", state.engine.description.ifBlank { "not in this build" })
        }
    }

    SectionLabel("Licences")
    LMCard {
        Text(
            "llama.cpp is MIT, and JetBrains Mono is under the SIL Open Font License. Each model " +
                "in the catalog names its own licence and revision, and they are not all the same.",
            style = LM.type.caption,
            color = LM.colors.text2,
        )
    }

    SectionLabel("Privacy")
    LMCard {
        Text(
            "Nothing leaves the device unless you turn on web research or press export. There is no " +
                "account, no telemetry and no cloud backup — the manifest sets allowBackup to false.",
            style = LM.type.caption,
            color = LM.colors.text2,
        )
    }
}

// --- small pieces -----------------------------------------------------------

@Composable
private fun Option(label: String, selected: Boolean, onClick: () -> Unit) {
    // selectable + Role.RadioButton: without it TalkBack reads "Light" and never
    // says it is the selected one of three.
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) LM.colors.signalSoft else LM.colors.surface3)
            .border(1.dp, if (selected) LM.colors.signalLine else LM.colors.line, RoundedCornerShape(9.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Space.m),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = LM.type.caption,
            color = if (selected) LM.colors.signal else LM.colors.text2,
        )
    }
}

@Composable
private fun LinkRow(title: String, detail: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = LM.colors.text3, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Text(title, style = LM.type.body, color = LM.colors.text)
            Text(detail, style = LM.type.caption, color = LM.colors.text3)
        }
        Icon(LMIcons.Chevron, contentDescription = null, tint = LM.colors.text3, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, style = LM.type.caption, color = LM.colors.text3, modifier = Modifier.weight(1f))
        Text(value, style = LM.type.mono, color = LM.colors.text)
    }
}
