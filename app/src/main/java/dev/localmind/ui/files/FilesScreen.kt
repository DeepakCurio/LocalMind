package dev.localmind.ui.files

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.localmind.data.files.FileEntry
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.EmptyState
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.theme.LM

@Composable
fun FilesScreen(
    state: FilesUiState,
    onPickFolder: (Uri) -> Unit,
    onOpen: (FileEntry) -> Unit,
    onUp: () -> Unit,
    onAttach: (FileEntry) -> Unit,
    onDelete: (FileEntry) -> Unit,
    onSelect: (FileEntry?) -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onPickFolder(uri)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.path.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .padding(start = 8.dp, top = 8.dp)
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable { onUp() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Up",
                        tint = LM.colors.text2,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            ScreenTitle(
                title = if (state.path.isEmpty()) "Files" else state.path.substringAfterLast('/'),
                subtitle = state.path.ifEmpty { "One folder, approved by you" },
                modifier = Modifier.weight(1f),
            )
        }
        Divider()

        when {
            !state.hasWorkspace -> EmptyState(
                title = "Koi folder nahi — folder chuno",
                body = "Pick one folder and LocalMind can read, write and search inside it. " +
                    "Nothing outside that folder is reachable.",
                actionLabel = "Choose a folder",
                onAction = { picker.launch(null) },
            )

            state.entries.isEmpty() && !state.loading -> EmptyState(
                title = "This folder is empty",
                body = "Files you add here show up in chat too.",
                actionLabel = "Pick a different folder",
                onAction = { picker.launch(null) },
            )

            else -> LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.entries, key = { it.path }) { entry ->
                    FileRow(entry, onClick = { onOpen(entry) })
                }
            }
        }

        state.selected?.let { entry ->
            ActionSheet(
                entry = entry,
                onAttach = { onAttach(entry) },
                onDelete = { onDelete(entry) },
                onDismiss = { onSelect(null) },
            )
        }

        (state.message ?: state.error)?.let { message ->
            Text(
                message,
                style = LM.type.caption,
                color = if (state.error != null) LM.colors.danger else LM.colors.text2,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun FileRow(entry: FileEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, LM.colors.line, RoundedCornerShape(12.dp))
            .background(LM.colors.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (entry.isDirectory) {
            Icon(
                Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = LM.colors.signal,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(10.dp))
        } else {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(LM.colors.text3),
            )
            Spacer(Modifier.size(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = LM.type.body, color = LM.colors.text)
            Text(entry.displaySize, style = LM.type.caption, color = LM.colors.text3)
        }
    }
}

@Composable
private fun ActionSheet(
    entry: FileEntry,
    onAttach: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.padding(20.dp)) {
        LMCard {
            Column {
                Text(entry.name, style = LM.type.heading, color = LM.colors.text)
                Text(
                    "What should happen to this file?",
                    style = LM.type.caption,
                    color = LM.colors.text3,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Padho", modifier = Modifier.weight(1f), onClick = onAttach)
                    SecondaryButton("Delete", modifier = Modifier.weight(1f), onClick = onDelete)
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Delete moves the file to LocalMind's trash. It stays recoverable for 30 days.",
                    style = LM.type.caption,
                    color = LM.colors.text3,
                )
            }
        }
    }
}
