package dev.localmind.ui.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.agent.ContextBlock
import dev.localmind.data.files.FileEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FilesUiState(
    val path: String = "",
    val entries: List<FileEntry> = emptyList(),
    val loading: Boolean = false,
    val hasWorkspace: Boolean = false,
    val error: String? = null,
    val selected: FileEntry? = null,
    val message: String? = null,
)

class FilesViewModel(
    private val container: AppContainer,
    private val appContext: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(FilesUiState())
    val state: StateFlow<FilesUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val has = container.files.hasWorkspace()
            _state.update { it.copy(hasWorkspace = has) }
            if (has) refresh("")
        }
    }

    /**
     * Takes a persistable grant on the tree the user picked. Without
     * FLAG_GRANT_PERSISTABLE the access dies with the process, and the app would
     * silently lose the folder after every restart.
     */
    fun onFolderPicked(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            container.settings.setWorkspace(uri.toString())
            _state.update { it.copy(hasWorkspace = true) }
            refresh("")
        }
    }

    fun refresh(path: String = _state.value.path) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            runCatching { container.files.list(path) }
                .onSuccess { entries ->
                    _state.update { it.copy(entries = entries, path = path, loading = false) }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(loading = false, error = error.message ?: "Could not read the folder")
                    }
                }
        }
    }

    fun open(entry: FileEntry) {
        if (entry.isDirectory) refresh(entry.path) else select(entry)
    }

    fun up() {
        val path = _state.value.path
        if (path.isEmpty()) return
        refresh(path.substringBeforeLast('/', ""))
    }

    fun select(entry: FileEntry?) = _state.update { it.copy(selected = entry) }

    /** Reads the file and hands it to the chat as context. */
    fun attachToChat(entry: FileEntry) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            runCatching {
                val result = container.files.read(entry.path, 120_000)
                val text = String(result.bytes, Charsets.UTF_8)
                container.attach(ContextBlock(label = entry.name, text = text, source = entry.path))
            }.onSuccess {
                _state.update {
                    it.copy(loading = false, selected = null, message = "${entry.name} added to chat")
                }
            }.onFailure { error ->
                _state.update {
                    it.copy(loading = false, error = error.message ?: "Could not read the file")
                }
            }
        }
    }

    fun delete(entry: FileEntry) {
        viewModelScope.launch {
            runCatching {
                val bytes = container.files.read(entry.path, 8_000_000).bytes
                container.trash.put(entry.name, entry.path, bytes)
                container.files.delete(entry.path)
            }.onSuccess {
                _state.update {
                    it.copy(selected = null, message = "${entry.name} moved to trash")
                }
                refresh()
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "Could not delete") }
            }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null, error = null) }
}
