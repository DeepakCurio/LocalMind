package dev.localmind.ui.project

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.data.files.FileStore
import dev.localmind.agent.ContextBlock
import dev.localmind.tools.git.GitRepository
import dev.localmind.tools.project.ProjectIndexer
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.EmptyState
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LMIcons
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProjectUiState(
    val hasWorkspace: Boolean = false,
    /** The grant exists but the provider refuses it — access was revoked. */
    val unreadable: Boolean = false,
    val loading: Boolean = false,
    val info: ProjectIndexer.ProjectInfo? = null,
    val files: List<ProjectIndexer.IndexedFile> = emptyList(),
    val query: String = "",
    val searchResults: List<ProjectIndexer.IndexedFile> = emptyList(),
    val symbols: List<ProjectIndexer.SymbolHit> = emptyList(),
    val git: GitRepository.Status? = null,
    val error: String? = null,
    val message: String? = null,
)

class ProjectViewModel(
    private val container: AppContainer,
    private val appContext: android.content.Context,
) : ViewModel() {

    private val _state = MutableStateFlow(ProjectUiState())
    val state: StateFlow<ProjectUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { refresh() }
    }

    fun onFolderPicked(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            container.settings.setWorkspace(uri.toString())
            refresh()
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, message = null) }
            val workspace = runCatching { container.files.workspaceState() }
                .getOrDefault(FileStore.WorkspaceState.NONE)
            val has = workspace == FileStore.WorkspaceState.READY
            if (!has) {
                _state.update {
                    it.copy(
                        loading = false,
                        hasWorkspace = false,
                        unreadable = workspace == FileStore.WorkspaceState.UNREADABLE,
                    )
                }
                return@launch
            }
            val info = runCatching { container.indexer.info() }.getOrNull()
            val (files, _) = runCatching { container.indexer.walk(maxFiles = 400) }
                .getOrDefault(emptyList<ProjectIndexer.IndexedFile>() to false)
            val git = runCatching { container.git.status() }.getOrNull()
            _state.update {
                it.copy(
                    loading = false,
                    hasWorkspace = true,
                    unreadable = false,
                    info = info,
                    files = files,
                    git = git,
                )
            }
        }
    }

    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value, message = null, error = null) }
        if (value.isBlank()) {
            _state.update { it.copy(searchResults = emptyList(), symbols = emptyList()) }
            return
        }
        viewModelScope.launch {
            val lower = value.lowercase()
            val files = _state.value.files.filter { it.path.lowercase().contains(lower) }.take(20)
            val symbols = runCatching { container.indexer.symbols(value) }.getOrDefault(emptyList())
            _state.update { it.copy(searchResults = files, symbols = symbols) }
        }
    }

    /** Hands the file to the chat as context instead of dumping it into the prompt. */
    fun attach(path: String) {
        viewModelScope.launch {
            runCatching {
                val bytes = container.files.read(path, 120_000).bytes
                container.attach(ContextBlock(label = path.substringAfterLast('/'), text = String(bytes, Charsets.UTF_8), source = path))
            }.onSuccess {
                _state.update { it.copy(message = "$path added to chat") }
            }.onFailure {
                _state.update { it.copy(error = it.message ?: "Could not read the file") }
            }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null, error = null) }
}

@Composable
fun ProjectScreen(
    state: ProjectUiState,
    onPickFolder: (Uri) -> Unit,
    onQueryChange: (String) -> Unit,
    onAttach: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onPickFolder(uri)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        ScreenTitle(
            title = "Project",
            icon = LMIcons.Folder,
            subtitle = state.info?.let {
                "${it.fileCount} files · ${it.languages.keys.take(2).joinToString("/")}" +
                    (if (it.truncated) " · partial index" else "")
            } ?: "One folder, approved by you",
        )
        Divider()

        if (!state.hasWorkspace) {
            // A revoked grant used to read as a first run, so the user was told to
            // pick a folder that was already picked.
            EmptyState(
                title = if (state.unreadable) "The project folder is no longer readable" else "No project folder yet",
                icon = LMIcons.Folder,
                body = if (state.unreadable) {
                    "Access was revoked, or the folder was moved or deleted. Pick it again to restore access."
                } else {
                    "LocalMind reads and searches only inside the folder you approve. " +
                        "Nothing outside it is reachable."
                },
                actionLabel = if (state.unreadable) "Pick the folder again" else "Choose a project folder",
                onAction = { picker.launch(null) },
            )
            return@Column
        }

        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .border(1.dp, LM.colors.line2, RoundedCornerShape(11.dp))
                    .background(LM.colors.surface)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                if (state.query.isEmpty()) {
                    Text("Search files and symbols", style = LM.type.body, color = LM.colors.text3)
                }
                BasicTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = LM.type.body.copy(color = LM.colors.text),
                    cursorBrush = SolidColor(LM.colors.signal),
                    modifier = Modifier.weight(1f),
                )
                if (state.query.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable { onQueryChange("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("\u00d7", style = LM.type.body, color = LM.colors.text3)
                    }
                }
            }
        }

        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                // 72dp keeps the last row clear of the floating chat button.
                start = 20.dp, end = 20.dp, bottom = 72.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.git?.let { git ->
                item {
                    LMCard {
                        Column {
                            Text("Git", style = LM.type.caption, color = LM.colors.text3)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (!git.available) git.degraded ?: "Not a repository"
                                else "${git.head?.branch ?: "(detached)"} · ${git.head?.sha?.take(8)} · " +
                                    if (git.clean) "clean" else "${git.changeCount} changed",
                                style = LM.type.body,
                                color = LM.colors.text,
                            )
                            val degraded = git.degraded
                            if (degraded != null && git.available) {
                                Text(degraded, style = LM.type.caption, color = LM.colors.waiting)
                            }
                        }
                    }
                }
            }

            if (state.symbols.isNotEmpty()) {
                item { SectionLabel("SYMBOLS") }
                items(state.symbols, key = { "sym:${it.path}:${it.line}:${it.name}" }) { hit ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onAttach(hit.path) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${hit.kind} ${hit.name}",
                            style = LM.type.mono,
                            color = LM.colors.text,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("${hit.path}:${hit.line}", style = LM.type.caption, color = LM.colors.text3)
                    }
                }
            }

            val listing = if (state.query.isBlank()) state.files else state.searchResults
            item {
                SectionLabel(
                    when {
                        state.query.isNotBlank() -> "FILES MATCHING"
                        else -> "FILES (${listing.size})"
                    },
                )
            }
            items(listing, key = { "file:${it.path}" }) { file ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, LM.colors.line, RoundedCornerShape(10.dp))
                        .background(LM.colors.surface)
                        .clickable { onAttach(file.path) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(LM.colors.signal),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(file.path, style = LM.type.mono, color = LM.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${file.language ?: "text"} · ${file.sizeBytes / 1024} KB",
                            style = LM.type.caption,
                            color = LM.colors.text3,
                        )
                    }
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Refresh", modifier = Modifier.weight(1f), onClick = onRefresh)
                    SecondaryButton("Change folder", modifier = Modifier.weight(1f), onClick = { picker.launch(null) })
                }
            }

            (state.message ?: state.error)?.let { text ->
                item {
                    Text(
                        text,
                        style = LM.type.caption,
                        color = if (state.error != null) LM.colors.danger else LM.colors.text2,
                    )
                }
            }
        }
    }
}
