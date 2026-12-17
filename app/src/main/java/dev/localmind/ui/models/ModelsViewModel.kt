package dev.localmind.ui.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.data.device.Fit
import dev.localmind.data.model.DownloadState
import dev.localmind.data.model.InstalledModel
import dev.localmind.data.model.ModelCatalog
import dev.localmind.data.model.ModelEntry
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ModelCard(
    val entry: ModelEntry,
    val installed: Boolean = false,
    val active: Boolean = false,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0,
    val speedBytesPerSecond: Long = 0,
    val downloading: Boolean = false,
    val fit: Fit = Fit.COMFORTABLE,
)

data class ModelsUiState(
    val installed: List<InstalledModel> = emptyList(),
    val cards: List<ModelCard> = emptyList(),
    val freeStorageGb: Double = 0.0,
    val freeMemoryMb: Long = 0,
    val activeModel: String? = null,
    val loadingModel: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val engineBuilt: Boolean = true,
    val threadPlan: String = "",
)

class ModelsViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(ModelsUiState())
    val state: StateFlow<ModelsUiState> = _state.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()

    init {
        refresh()
        viewModelScope.launch {
            container.settings.settings.collect { settings ->
                _state.update { it.copy(activeModel = settings.activeModelFile) }
                rebuildCards()
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val storage = container.probe.storage()
            val memory = container.probe.memory()
            _state.update {
                it.copy(
                    installed = container.models.installed(),
                    freeStorageGb = storage.freeGb,
                    freeMemoryMb = memory.availableMb,
                    engineBuilt = dev.localmind.inference.BuildConfig.NATIVE_ENGINE,
                    threadPlan = container.engine.threadPlan.summary,
                )
            }
            rebuildCards()
        }
    }

    private fun rebuildCards() {
        val installed = container.models.installed()
        val active = _state.value.activeModel
        val cards = ModelCatalog.entries.map { entry ->
            val existing = _state.value.cards.firstOrNull { it.entry.id == entry.id }
            ModelCard(
                entry = entry,
                installed = installed.any { it.name == entry.fileName },
                active = active == entry.fileName,
                progress = existing?.progress ?: 0f,
                downloadedBytes = existing?.downloadedBytes ?: 0L,
                speedBytesPerSecond = existing?.speedBytesPerSecond ?: 0L,
                downloading = existing?.downloading ?: false,
                fit = container.probe.fitFor(entry.sizeBytes),
            )
        }
        _state.update { it.copy(cards = cards, installed = installed) }
    }

    fun download(entry: ModelEntry) {
        if (jobs[entry.id]?.isActive == true) return
        jobs[entry.id] = viewModelScope.launch {
            container.models.download(entry).collect { downloadState ->
                when (downloadState) {
                    is DownloadState.Progress -> updateCard(entry.id) {
                        it.copy(
                            downloading = true,
                            progress = downloadState.fraction,
                            downloadedBytes = downloadState.bytes,
                            speedBytesPerSecond = downloadState.bytesPerSecond,
                        )
                    }

                    is DownloadState.Done -> {
                        updateCard(entry.id) { it.copy(downloading = false, progress = 1f) }
                        container.settings.setActiveModel(entry.fileName)
                        _state.update { it.copy(message = "${entry.label} downloaded") }
                        refresh()
                    }

                    is DownloadState.Failed -> {
                        updateCard(entry.id) { it.copy(downloading = false, progress = 0f) }
                        _state.update { it.copy(error = downloadState.message) }
                    }
                }
            }
        }
    }

    fun cancelDownload(entry: ModelEntry) {
        jobs.remove(entry.id)?.cancel()
        updateCard(entry.id) { it.copy(downloading = false, progress = 0f) }
    }

    fun import(uri: Uri, fileName: String) {
        viewModelScope.launch {
            _state.update { it.copy(message = "Copying $fileName…") }
            container.models.importFromUri(uri, fileName)
                .onSuccess { file ->
                    container.settings.setActiveModel(file.name)
                    _state.update { it.copy(message = "${file.name} imported") }
                    refresh()
                }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: "Import failed") }
                }
        }
    }

    fun activate(fileName: String) {
        viewModelScope.launch {
            container.settings.setActiveModel(fileName)
            _state.update { it.copy(loadingModel = true, error = null) }
            val settings = container.settings.current()
            val ctx = if (settings.liteMode) 2048 else settings.contextSize
            runCatching {
                container.engine.load(container.models.file(fileName).absolutePath, ctx, settings.gpuLayers)
            }.onSuccess {
                _state.update { it.copy(loadingModel = false, message = "$fileName loaded") }
            }.onFailure { error ->
                _state.update {
                    it.copy(loadingModel = false, error = error.message ?: "Could not load the model")
                }
            }
            refresh()
        }
    }

    fun delete(fileName: String) {
        viewModelScope.launch {
            container.engine.free()
            container.models.delete(fileName)
            if (_state.value.activeModel == fileName) container.settings.setActiveModel(null)
            _state.update { it.copy(message = "$fileName deleted") }
            refresh()
        }
    }

    fun clearMessages() = _state.update { it.copy(message = null, error = null) }

    private fun updateCard(id: String, transform: (ModelCard) -> ModelCard) {
        _state.update { current ->
            current.copy(cards = current.cards.map { if (it.entry.id == id) transform(it) else it })
        }
    }
}
