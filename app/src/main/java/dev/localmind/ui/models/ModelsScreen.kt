package dev.localmind.ui.models

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.localmind.data.device.ResourceManager
import dev.localmind.data.model.Integrity
import dev.localmind.data.model.ModelCatalog
import dev.localmind.data.model.ModelEntry
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.MetaRow
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.EmptyState
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LMIcons
import java.util.Locale

@Composable
fun ModelsScreen(
    state: ModelsUiState,
    onDownload: (ModelEntry, Boolean) -> Unit,
    onCancel: (ModelEntry) -> Unit,
    onVerify: (String) -> Unit,
    onActivate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onImport: (Uri, String) -> Unit,
    onUnload: () -> Unit,
    onClearError: () -> Unit,
    onRetry: () -> Unit,
    onAcceptUnverified: () -> Unit,
    onDeclineUnverified: () -> Unit,
    onDirectUrlChange: (String) -> Unit,
    onDownloadUrl: () -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri, "imported-model.gguf")
    }
    // Deleting a model frees up to 1.3 GB and cannot be undone: ask first, like
    // every other destructive action in the app does.
    var confirmDelete by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(
            title = "Models",
            icon = LMIcons.Chip,
            subtitle = String.format(
                Locale.ENGLISH,
                "%.0f GB free · %d MB RAM · %s",
                state.freeStorageGb, state.freeMemoryMb, state.profile.label,
            ),
        )
        Divider()

        Column(Modifier.padding(20.dp)) {
            if (!state.engineBuilt) {
                LMCard {
                    Column {
                        Text("Engine not built", style = LM.type.heading, color = LM.colors.danger)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "This APK has no llama.cpp, so no model can load. Run " +
                                "scripts/fetch-llama-cpp.sh and rebuild.",
                            style = LM.type.caption,
                            color = LM.colors.text2,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            // Consent is asked before any byte is downloaded, and remembered, so
            // the same model never asks twice.
            state.consentEntry?.let { entry ->
                LMCard {
                    Column {
                        Text("Checksum not recorded", style = LM.type.heading, color = LM.colors.waiting)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "${entry.label} has no pinned SHA-256. The file will be hashed " +
                                "locally and must parse as GGUF with the right architecture, but " +
                                "that proves it is intact, not that it matches the upstream artifact.",
                            style = LM.type.caption,
                            color = LM.colors.text2,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PrimaryButton("Download anyway", modifier = Modifier.weight(1f), onClick = onAcceptUnverified)
                            SecondaryButton("Cancel", modifier = Modifier.weight(1f), onClick = onDeclineUnverified)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            // A failed download must be impossible to miss: the message stays on
            // screen until the next attempt, with the model that caused it.
            state.error?.let { message ->
                LMCard {
                    Column {
                        // The title says what failed: a download, an import or a URL.
                        Text(state.errorTitle, style = LM.type.heading, color = LM.colors.danger)
                        Spacer(Modifier.height(6.dp))
                        Text(message, style = LM.type.caption, color = LM.colors.text2)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // Retry is offered only when the same artifact could
                            // plausibly arrive intact next time. A wrong digest or
                            // a wrong architecture fails identically on every
                            // attempt, so the button would be a lie.
                            if (state.failureRetryable) {
                                PrimaryButton("Retry", modifier = Modifier.weight(1f), onClick = onRetry)
                                SecondaryButton("Dismiss", modifier = Modifier.weight(1f), onClick = onClearError)
                            } else {
                                PrimaryButton("Dismiss", modifier = Modifier.fillMaxWidth(), onClick = onClearError)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            // A load failure is its own card with its own words. It used to be
            // written into the download banner, which told the user the download
            // had failed when the file was on disk and the engine had refused it.
            state.loadError?.let { message ->
                LMCard {
                    Column {
                        Text("Model load failed", style = LM.type.heading, color = LM.colors.danger)
                        Spacer(Modifier.height(6.dp))
                        Text(message, style = LM.type.caption, color = LM.colors.text2)
                        state.loadDiagnostics?.let { diagnostics ->
                            Spacer(Modifier.height(8.dp))
                            Text(
                                diagnostics.report(),
                                style = LM.type.mono,
                                color = LM.colors.text3,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("Dismiss", modifier = Modifier.fillMaxWidth(), onClick = onClearError)
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            SectionLabel("CATALOG", trailing = "${state.cards.size}")
            for (card in state.cards) {
                ModelCardView(
                    card = card,
                    loaded = state.runtime.isLoaded && state.runtime.fileName == card.entry.fileName,
                    onDownload = onDownload,
                    onCancel = onCancel,
                    onVerify = onVerify,
                    onActivate = onActivate,
                    onDelete = onDelete,
                    onUnload = onUnload,
                )
                Spacer(Modifier.height(8.dp))
            }

            Spacer(Modifier.height(10.dp))
            SecondaryButton("Import a GGUF file", modifier = Modifier.fillMaxWidth()) { picker.launch(arrayOf("*/*")) }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .border(1.dp, LM.colors.line2, RoundedCornerShape(11.dp))
                    .background(LM.colors.surface)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                if (state.directUrl.isEmpty()) {
                    Text(
                        "https://host/path/model.gguf",
                        style = LM.type.body,
                        color = LM.colors.text3,
                        maxLines = 1,
                    )
                }
                androidx.compose.foundation.text.BasicTextField(
                    value = state.directUrl,
                    onValueChange = onDirectUrlChange,
                    singleLine = true,
                    textStyle = LM.type.body.copy(color = LM.colors.text),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(LM.colors.signal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(6.dp))
            SecondaryButton("Download from URL", modifier = Modifier.fillMaxWidth(), onClick = onDownloadUrl)

            // A catalog entry that is installed is already shown above, with its
            // Load / Verify / Delete. Listing it again here was the same model
            // twice on one screen, with a different set of buttons each time.
            val catalogFiles = state.cards.map { it.entry.fileName }.toSet()
            val otherInstalled = state.installed.filter { it.name !in catalogFiles }

            if (state.installed.isEmpty()) {
                SectionLabel("INSTALLED")
                EmptyState(
                    title = "No model yet",
                    body = "Download the recommended model from the catalog, or import a GGUF file you already have.",
                    icon = LMIcons.Download,
                )
            } else if (otherInstalled.isNotEmpty()) {
                SectionLabel("OTHER INSTALLED FILES", trailing = "${otherInstalled.size}")
                for (model in otherInstalled) {
                    LMCard {
                        Column {
                            Text(model.name, style = LM.type.body, color = LM.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                String.format(
                                    Locale.ENGLISH,
                                    "%s · %.2f GB · %s%s",
                                    model.quant,
                                    model.sizeGb,
                                    model.integrity.name.lowercase(),
                                    // The coordinator's state, not a guess from the file.
                                    if (state.runtime.isLoaded && state.runtime.fileName == model.name) " · loaded" else "",
                                ),
                                style = LM.type.caption,
                                color = when (model.integrity) {
                                    Integrity.VERIFIED -> LM.colors.ok
                                    Integrity.MISMATCH -> LM.colors.danger
                                    else -> LM.colors.text3
                                },
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryButton("Load", modifier = Modifier.weight(1f), enabled = !state.loadingModel) {
                                    onActivate(model.name)
                                }
                                SecondaryButton("Verify", modifier = Modifier.weight(1f)) { onVerify(model.name) }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (state.runtime.isLoaded && state.runtime.fileName == model.name) {
                                    SecondaryButton("Unload", modifier = Modifier.weight(1f), onClick = onUnload)
                                }
                                SecondaryButton("Delete", modifier = Modifier.weight(1f)) { confirmDelete = model.name }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }

            SectionLabel("CONTEXT AND QUANT LADDER")
            LMCard {
                Column {
                    MetaRow("Context", "${state.contextSize} tokens")
                    MetaRow("Simultaneous models", "1")
                    Spacer(Modifier.height(6.dp))
                    for (row in ModelCatalog.quantLadder) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                row.quant,
                                style = LM.type.mono,
                                color = if (row.fit == dev.localmind.data.model.Fit.BEST) LM.colors.signal else LM.colors.text,
                                modifier = Modifier.weight(0.35f),
                            )
                            Text(
                                String.format(Locale.ENGLISH, "%.2f GB", row.sizeGb),
                                style = LM.type.caption,
                                color = LM.colors.text3,
                                modifier = Modifier.weight(0.25f),
                            )
                            Text(
                                row.advice,
                                style = LM.type.caption,
                                color = LM.colors.text2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(0.9f),
                            )
                        }
                    }
                }
            }

            state.templateInfo?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, style = LM.type.caption, color = LM.colors.text3)
            }
            state.compatibility?.let {
                Text(it, style = LM.type.caption, color = LM.colors.text2)
            }

            // The error and load-error cards above already print their message;
            // repeating it here was the same sentence twice on one screen.
            if (state.error == null && state.loadError == null) {
                state.message?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, style = LM.type.caption, color = LM.colors.ok)
                }
            }
            // Clearance for the floating chat button.
            Spacer(Modifier.height(72.dp))
        }
    }

    confirmDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = LM.colors.surface2,
            title = { Text("Delete this model?", style = LM.type.heading) },
            text = {
                Text(
                    "$name is removed from this phone. It is a download you already paid for, " +
                        "so getting it back means downloading it again.",
                    style = LM.type.body,
                    color = LM.colors.text2,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    onDelete(name)
                }) { Text("Delete", color = LM.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Keep", color = LM.colors.text2) }
            },
        )
    }
}

@Composable
private fun ModelCardView(
    card: ModelCardState,
    loaded: Boolean,
    onDownload: (ModelEntry, Boolean) -> Unit,
    onCancel: (ModelEntry) -> Unit,
    onVerify: (String) -> Unit,
    onActivate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onUnload: () -> Unit,
) {
    LMCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(card.entry.label, style = LM.type.heading, color = LM.colors.text)
                    Text(
                        String.format(Locale.ENGLISH, "%s · %.2f GB · %s", card.entry.quant, card.entry.sizeGb, card.entry.role.name.lowercase()),
                        style = LM.type.caption,
                        color = LM.colors.text3,
                    )
                    // The exact URL, so a 404 is diagnosable instead of mysterious.
                    Text(
                        card.entry.downloadUrl,
                        style = LM.type.mono,
                        color = LM.colors.text3,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    when {
                        card.downloading -> when (card.stage) {
                            dev.localmind.data.model.DownloadState.Stage.VERIFYING_CHECKSUM -> "checking"
                            dev.localmind.data.model.DownloadState.Stage.VALIDATING_GGUF -> "validating"
                            dev.localmind.data.model.DownloadState.Stage.INSTALLING -> "installing"
                            else -> String.format(Locale.ENGLISH, "%.0f%%", card.progress * 100)
                        }
                        card.installed -> card.integrity?.name?.lowercase() ?: "installed"
                        !card.entry.checksumKnown -> "no checksum"
                        else -> ""
                    },
                    style = LM.type.caption,
                    color = when {
                        card.downloading -> LM.colors.waiting
                        card.integrity == Integrity.MISMATCH -> LM.colors.danger
                        !card.entry.checksumKnown -> LM.colors.waiting
                        else -> LM.colors.text3
                    },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(card.entry.notes, style = LM.type.caption, color = LM.colors.text2)

            card.budget?.let { budget ->
                Spacer(Modifier.height(6.dp))
                Text(
                    buildString {
                        append("Peak ")
                        append(if (budget.usedMeasuredPeak) "measured" else "estimated")
                        append(" ${budget.totalMb} MB (weights ${budget.weightsMb}")
                        if (!budget.usedMeasuredPeak) append(" + kv ${budget.kvCacheMb} + compute ${budget.computeMb}")
                        append(" + app ${budget.appMb}")
                        if (budget.browserMb > 0) append(" + browser ${budget.browserMb}")
                        if (budget.indexMb > 0) append(" + index ${budget.indexMb}")
                        append(") · free ${budget.availableMb} MB")
                    },
                    style = LM.type.caption,
                    color = when (budget.verdict) {
                        ResourceManager.Verdict.WONT_FIT -> LM.colors.danger
                        ResourceManager.Verdict.TIGHT -> LM.colors.waiting
                        else -> LM.colors.text3
                    },
                )
            }

            if (card.downloading) {
                Spacer(Modifier.height(10.dp))
                val progress by animateFloatAsState(
                    targetValue = card.progress.coerceIn(0f, 1f),
                    animationSpec = tween(300, easing = LinearEasing),
                    label = "download-progress",
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(LM.colors.surface2),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress)
                            .height(4.dp)
                            .background(LM.colors.signal),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        buildString {
                            // The stage first: "connecting" and "installing" have no
                            // meaningful speed, and a percentage alone hides that.
                            append(card.stage?.name?.lowercase()?.replace('_', ' ') ?: "downloading")
                            append(
                                String.format(
                                    Locale.ENGLISH, " · %.1f MB/s · %.0f of %.0f MB",
                                    card.speed / 1048576.0,
                                    card.bytes / 1048576.0,
                                    (if (card.total > 0) card.total else card.entry.sizeBytes) / 1048576.0,
                                ),
                            )
                        },
                        style = LM.type.caption,
                        color = LM.colors.text3,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onCancel(card.entry) }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Stop", style = LM.type.caption, color = LM.colors.danger)
                    }
                }
            } else if (!card.installed) {
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    "Download model",
                    enabled = card.budget?.verdict != ResourceManager.Verdict.WONT_FIT,
                    onClick = { onDownload(card.entry, false) },
                )
            } else {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(if (loaded) "Loaded" else "Load", modifier = Modifier.weight(1f), enabled = !loaded) {
                        onActivate(card.entry.fileName)
                    }
                    SecondaryButton("Verify", modifier = Modifier.weight(1f)) { onVerify(card.entry.fileName) }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (loaded) {
                        SecondaryButton("Unload", modifier = Modifier.weight(1f), onClick = onUnload)
                    }
                    SecondaryButton("Delete", modifier = Modifier.weight(1f)) { onDelete(card.entry.fileName) }
                }
            }
        }
    }
}
