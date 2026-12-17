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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.localmind.data.device.Fit
import dev.localmind.data.model.ModelCatalog
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.MetaRow
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.theme.LM
import java.util.Locale

@Composable
fun ModelsScreen(
    state: ModelsUiState,
    onDownload: (dev.localmind.data.model.ModelEntry) -> Unit,
    onCancel: (dev.localmind.data.model.ModelEntry) -> Unit,
    onActivate: (String) -> Unit,
    onDelete: (String) -> Unit,
    onImport: (Uri, String) -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri, "imported-model.gguf")
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(
            title = "Models",
            subtitle = String.format(Locale.ENGLISH, "%.0f GB free · %d MB RAM free",
                state.freeStorageGb, state.freeMemoryMb),
        )
        Divider()

        Column(Modifier.padding(20.dp)) {
            if (!state.engineBuilt) {
                LMCard {
                    Column {
                        Text("Engine not built", style = LM.type.heading, color = LM.colors.danger)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "This APK was built without llama.cpp, so no model can load. Run " +
                                "scripts/fetch-llama-cpp.sh and rebuild.",
                            style = LM.type.caption,
                            color = LM.colors.text2,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            SectionLabel("INSTALLED")
            if (state.installed.isEmpty()) {
                Text(
                    "Koi model nahi. Download karo ya apna GGUF import karo.",
                    style = LM.type.body,
                    color = LM.colors.text2,
                )
            } else {
                for (model in state.installed) {
                    InstalledRow(
                        name = model.name,
                        detail = String.format(Locale.ENGLISH, "%s · %.2f GB", model.quant, model.sizeGb),
                        active = state.activeModel == model.name,
                        loading = state.loadingModel && state.activeModel == model.name,
                        onActivate = { onActivate(model.name) },
                        onDelete = { onDelete(model.name) },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            Spacer(Modifier.height(18.dp))
            SectionLabel("DISCOVER")
            for (card in state.cards) {
                ModelDownloadCard(
                    card = card,
                    onDownload = { onDownload(card.entry) },
                    onCancel = { onCancel(card.entry) },
                )
                Spacer(Modifier.height(8.dp))
            }

            Spacer(Modifier.height(18.dp))
            SecondaryButton(
                "Apna GGUF import karo",
                modifier = Modifier.fillMaxWidth(),
                onClick = { picker.launch(arrayOf("*/*")) },
            )

            Spacer(Modifier.height(22.dp))
            SectionLabel("QUANT LADDER")
            LMCard {
                Column {
                    for (row in ModelCatalog.quantLadder) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                row.quant,
                                style = LM.type.mono,
                                color = if (row.fit == Fit.BEST) LM.colors.signal else LM.colors.text,
                                modifier = Modifier.width(74.dp),
                            )
                            Text(
                                String.format(Locale.ENGLISH, "%.2f GB", row.sizeGb),
                                style = LM.type.caption,
                                color = LM.colors.text3,
                                modifier = Modifier.width(66.dp),
                            )
                            Text(
                                row.advice,
                                style = LM.type.caption,
                                color = LM.colors.text2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            if (state.threadPlan.isNotBlank()) {
                Text(state.threadPlan, style = LM.type.caption, color = LM.colors.text3)
            }
            (state.message ?: state.error)?.let { message ->
                Spacer(Modifier.height(10.dp))
                Text(
                    message,
                    style = LM.type.caption,
                    color = if (state.error != null) LM.colors.danger else LM.colors.signal,
                )
            }
        }
    }
}

@Composable
private fun InstalledRow(
    name: String,
    detail: String,
    active: Boolean,
    loading: Boolean,
    onActivate: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, if (active) LM.colors.signal else LM.colors.line, RoundedCornerShape(12.dp))
            .background(LM.colors.surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = LM.type.body, color = LM.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = LM.type.caption, color = LM.colors.text3)
        }
        if (active) {
            Text(
                if (loading) "loading" else "active",
                style = LM.type.caption,
                color = LM.colors.signal,
            )
        } else {
            Text(
                "Load",
                style = LM.type.caption,
                color = LM.colors.text2,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onActivate() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        Text(
            "Delete",
            style = LM.type.caption,
            color = LM.colors.danger,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { onDelete() }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun ModelDownloadCard(
    card: ModelCard,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    LMCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(card.entry.label, style = LM.type.heading, color = LM.colors.text)
                    Text(
                        String.format(Locale.ENGLISH, "%s · %.2f GB", card.entry.quant, card.entry.sizeBytes / 1073741824.0),
                        style = LM.type.caption,
                        color = LM.colors.text3,
                    )
                }
                Text(
                    when {
                        card.downloading -> String.format(Locale.ENGLISH, "%.0f%%", card.progress * 100)
                        card.installed -> "installed"
                        card.fit == Fit.WILL_NOT_FIT -> "too big"
                        card.fit == Fit.TIGHT -> "tight"
                        else -> ""
                    },
                    style = LM.type.caption,
                    color = when {
                        card.downloading -> LM.colors.waiting
                        card.fit == Fit.WILL_NOT_FIT -> LM.colors.danger
                        else -> LM.colors.text3
                    },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(card.entry.notes, style = LM.type.caption, color = LM.colors.text2)

            if (card.downloading) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(LM.colors.surface2),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(card.progress.coerceIn(0f, 1f))
                            .height(4.dp)
                            .background(LM.colors.signal),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        String.format(Locale.ENGLISH, "%.1f MB/s · %.0f MB of %.0f MB",
                            card.speedBytesPerSecond / 1048576.0,
                            card.downloadedBytes / 1048576.0,
                            card.entry.sizeBytes / 1048576.0),
                        style = LM.type.caption,
                        color = LM.colors.text3,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "Stop",
                        style = LM.type.caption,
                        color = LM.colors.danger,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onCancel() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            } else if (!card.installed) {
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    "Model download karo",
                    enabled = card.fit != Fit.WILL_NOT_FIT,
                    onClick = onDownload,
                )
            }
        }
    }
}
