package dev.localmind.ui.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.data.device.ResourceManager
import dev.localmind.data.model.DownloadState
import dev.localmind.data.model.Integrity
import dev.localmind.data.model.InstalledModel
import dev.localmind.data.model.ModelCatalog
import dev.localmind.data.model.ModelEntry
import dev.localmind.inference.ChatTemplateRegistry
import dev.localmind.inference.ModelCompatibility
import dev.localmind.inference.ModelManifest
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ModelCardState(
    val entry: ModelEntry,
    val installed: Boolean = false,
    val integrity: Integrity? = null,
    val active: Boolean = false,
    val downloading: Boolean = false,
    val progress: Float = 0f,
    val bytes: Long = 0,
    val total: Long = 0,
    val speed: Long = 0,
    val stage: DownloadState.Stage? = null,
    val budget: ResourceManager.Budget? = null,
)

data class ModelsUiState(
    val cards: List<ModelCardState> = emptyList(),
    val installed: List<InstalledModel> = emptyList(),
    val freeStorageGb: Double = 0.0,
    val freeMemoryMb: Long = 0,
    val profile: ResourceManager.Profile = ResourceManager.Profile.STANDARD,
    val contextSize: Int = 2048,
    val engineBuilt: Boolean = true,
    val loadingModel: Boolean = false,
    val verifying: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    val needsUnverifiedConfirm: ModelEntry? = null,
    /** Compatibility verdict for the installed file, when one has been checked. */
    val compatibility: String? = null,
    /** Chat template family and whether it understands tool calls. */
    val templateInfo: String? = null,
    /** Cached by refresh(): the index walk is suspend and must not run on a draw. */
    val indexedFiles: Int = 0,
    /** Free-form URL for a GGUF the catalog does not know about. */
    val directUrl: String = "",
    /** The model whose download failed, so Retry targets it exactly. */
    val lastAttempt: ModelEntry? = null,
    /** Waiting for the user to accept an artifact with no pinned checksum. */
    val consentEntry: ModelEntry? = null,
    /** Where the last attempt stopped, for the banner. */
    val failureStage: DownloadState.Stage? = null,
)

class ModelsViewModel(
    private val container: AppContainer,
    private val appContext: android.content.Context,
) : ViewModel() {

    private val _state = MutableStateFlow(ModelsUiState())
    val state: StateFlow<ModelsUiState> = _state.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()

    init {
        refresh()
        viewModelScope.launch {
            container.settings.settings.collect { settings ->
                _state.update { it.copy(contextSize = settings.contextSize) }
                rebuild()
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val storage = container.probe.storage()
            val indexedFiles = runCatching {
                container.indexer.walk(maxFiles = 400).first.size
            }.getOrDefault(0)
            _state.update {
                it.copy(
                    indexedFiles = indexedFiles,
                    freeStorageGb = storage.freeGb,
                    freeMemoryMb = container.probe.memory().availableMb,
                    profile = container.resources.profile(),
                    engineBuilt = container.engine.engineAvailable,
                    installed = container.models.installed(),
                )
            }
            rebuild()
        }
    }

    private fun rebuild() {
        val installed = container.models.installed()
        val entries = ModelCatalog.all()
        val cards = entries.map { entry ->
            val existing = _state.value.cards.firstOrNull { it.entry.id == entry.id }
            val file = installed.firstOrNull { it.name == entry.fileName }
            val manifest = file?.manifest
            ModelCardState(
                entry = entry,
                installed = file != null,
                integrity = file?.integrity,
                active = existing?.active ?: false,
                downloading = existing?.downloading ?: false,
                progress = existing?.progress ?: 0f,
                bytes = existing?.bytes ?: 0L,
                speed = existing?.speed ?: 0L,
                budget = container.resources.budget(
                    manifest = manifest,
                    fileBytes = entry.sizeBytes,
                    contextSize = _state.value.contextSize,
                    extra = currentLoad(),
                ),
            )
        }
        _state.update { it.copy(cards = cards, installed = installed, needsUnverifiedConfirm = null) }
    }

    /**
     * The parts of the peak that are not the model file: the measured engine
     * peak from the last run, the browser if a page is attached, the project
     * index, and a job if one would run alongside.
     */
    private fun currentLoad(): ResourceManager.ExtraLoad {
        val stats = container.engine.stats()
        val browserAttached = container.webController.isAttached()
        return ResourceManager.ExtraLoad(
            measuredPeakMb = stats.peakRssMb,
            browserMb = if (browserAttached) 220 else 0,
            // ~3 MB per indexed file, capped: the index is metadata, not content.
            indexMb = (_state.value.indexedFiles * 3L).coerceIn(0, 120),
            concurrentJobMb = 0,
        )
    }

    fun onDirectUrlChange(value: String) = _state.update { it.copy(directUrl = value) }

    /**
     * Downloads any GGUF by URL. The catalog is a convenience, not a gate: if a
     * host serves a file the user wants, they can name it directly.
     */
    fun downloadFromUrl(url: String) {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            _state.update { it.copy(error = "Paste a full https URL to a .gguf file") }
            return
        }
        val fileName = clean.substringAfterLast('/').substringBefore('?')
            .takeIf { it.endsWith(".gguf", true) }
            ?: "imported-${System.currentTimeMillis()}.gguf"
        val entry = ModelEntry(
            id = "direct-${fileName.hashCode()}",
            label = fileName,
            fileName = fileName,
            sizeBytes = 0L,
            quant = "unknown",
            sourceRepo = "",
            directUrl = clean,
            sha256 = null,
            license = "from the URL you provided",
            architecture = "unknown",
            role = dev.localmind.data.model.Role.EXPERIMENTAL,
            notes = "Downloaded from a URL you provided. No checksum is recorded, so it is unverified.",
        )
        download(entry, allowUnverified = true)
    }

    fun download(entry: ModelEntry, allowUnverified: Boolean = false) {
        if (jobs[entry.id]?.isActive == true) return
        // Consent is asked BEFORE any byte is requested. Asking after a full
        // transfer is what made every unverified download fail after 1.3 GB.
        if (entry.sha256 == null && !allowUnverified) {
            viewModelScope.launch {
                val remembered = container.settings.current().unverifiedConsent.contains(entry.fileName)
                if (remembered) {
                    download(entry, allowUnverified = true)
                } else {
                    _state.update {
                        it.copy(consentEntry = entry, error = null, lastAttempt = entry)
                    }
                }
            }
            return
        }
        _state.update {
            it.copy(
                error = null,
                message = "Starting ${entry.label}…",
                lastAttempt = entry,
                consentEntry = null,
                failureStage = null,
            )
        }
        jobs[entry.id] = viewModelScope.launch {
            container.models.download(entry, allowUnverified).collect { downloadState ->
                when (downloadState) {
                    is DownloadState.Progress -> updateCard(entry.id) {
                        it.copy(
                            downloading = true,
                            progress = downloadState.fraction,
                            bytes = downloadState.bytes,
                            total = downloadState.total,
                            speed = downloadState.bytesPerSecond,
                            stage = downloadState.stage,
                        )
                    }

                    is DownloadState.Verifying -> updateCard(entry.id) {
                        it.copy(downloading = true, progress = 1f, stage = downloadState.stage)
                    }

                    is DownloadState.Validating -> updateCard(entry.id) {
                        it.copy(downloading = true, progress = 1f, stage = downloadState.stage)
                    }

                    is DownloadState.Installing -> updateCard(entry.id) {
                        it.copy(downloading = true, progress = 1f, stage = downloadState.stage)
                    }

                    is DownloadState.Done -> {
                        updateCard(entry.id) { it.copy(downloading = false, progress = 1f) }
                        container.settings.setActiveModel(entry.fileName)
                        _state.update {
                            it.copy(message = "${entry.label} downloaded and verified (${if (downloadState.verified) "checksum ok" else "unverified"})")
                        }
                        refresh()
                    }

                    is DownloadState.Failed -> {
                        updateCard(entry.id) {
                            it.copy(downloading = false, progress = 0f, stage = downloadState.stage)
                        }
                        _state.update {
                            it.copy(
                                // No stale "Starting…" left behind a failure.
                                message = null,
                                error = downloadState.message,
                                lastAttempt = entry,
                                failureStage = downloadState.stage,
                                consentEntry = if (downloadState.consentRequired) entry else null,
                            )
                        }
                    }

                    is DownloadState.Cancelled -> {
                        updateCard(entry.id) {
                            it.copy(downloading = false, progress = 0f, stage = DownloadState.Stage.CANCELLED)
                        }
                        _state.update { it.copy(message = "Download cancelled", error = null) }
                    }
                }
            }
        }
    }

    fun cancelDownload(entry: ModelEntry) {
        jobs.remove(entry.id)?.cancel()
        updateCard(entry.id) { it.copy(downloading = false) }
    }

    fun dismissUnverified() = _state.update { it.copy(needsUnverifiedConfirm = null) }

    fun clearError() = _state.update { it.copy(error = null) }

    /** Accepts an unverified artifact and starts the transfer. Remembered per file. */
    fun acceptUnverified() {
        val entry = _state.value.consentEntry ?: return
        viewModelScope.launch {
            container.settings.setUnverifiedConsent(entry.fileName)
            download(entry, allowUnverified = true)
        }
    }

    fun declineUnverified() = _state.update { it.copy(consentEntry = null) }

    /** Retries the download that failed, exactly as it was configured. */
    fun retryLast() {
        val entry = _state.value.lastAttempt ?: return
        download(entry, allowUnverified = true)
    }

    fun import(uri: Uri, name: String) {
        viewModelScope.launch {
            container.models.importFromUri(uri, name)
                .onSuccess { file ->
                    container.settings.setActiveModel(file.name)
                    _state.update { it.copy(message = "${file.name} imported") }
                    refresh()
                }
                .onFailure { _state.update { s -> s.copy(error = it.message ?: "Import failed") } }
        }
    }

    fun verify(fileName: String) {
        viewModelScope.launch {
            _state.update { it.copy(verifying = true) }
            val entry = ModelCatalog.byFileName(fileName)
            val (integrity, digest) = container.models.verify(fileName, entry)
            _state.update {
                it.copy(
                    verifying = false,
                    message = when (integrity) {
                        Integrity.VERIFIED -> "$fileName: checksum matches the catalog"
                        Integrity.UNVERIFIED -> "$fileName: GGUF ok, no checksum recorded. sha256 ${digest?.take(16)}…"
                        Integrity.MISMATCH -> "$fileName: checksum does not match. Do not load it."
                        Integrity.UNREADABLE -> "$fileName: not a readable GGUF"
                    },
                    error = if (integrity == Integrity.MISMATCH) "Checksum mismatch" else null,
                )
            }
            refresh()
        }
    }

    fun activate(fileName: String) {
        viewModelScope.launch {
            val entry = ModelCatalog.byFileName(fileName)
            val installed = container.models.installed().firstOrNull { it.name == fileName }

            // Refuse a file the engine would load into garbage: wrong
            // architecture, no chat template, or no layer metadata.
            val manifest = installed?.manifest
            if (manifest == null) {
                _state.update {
                    it.copy(error = "$fileName is not a readable GGUF. Verify or delete it.")
                }
                return@launch
            }
            val budgetNow = container.resources.budget(
                manifest,
                installed.sizeBytes,
                _state.value.contextSize,
                currentLoad(),
            )
            val verdict = ModelCompatibility.check(
                manifest = manifest,
                expectedArchitecture = entry?.architecture,
                requestedContext = _state.value.contextSize,
                availableRamMb = budgetNow.availableMb,
                estimatedPeakMb = budgetNow.totalMb,
            )
            val template = ChatTemplateRegistry.inspect(manifest)
            _state.update {
                it.copy(
                    compatibility = verdict.summary,
                    templateInfo = "${template.family} template · " +
                        if (template.supportsToolCalls) "native tool calls" else "text tool protocol",
                )
            }
            if (!verdict.ok) {
                _state.update { it.copy(error = verdict.blockers.first()) }
                return@launch
            }
            if (installed != null && entry?.sha256 != null && installed.integrity == Integrity.MISMATCH) {
                _state.update { it.copy(error = "Refusing to load: the checksum does not match.") }
                return@launch
            }
            val fit = budgetNow
            if (fit.verdict == ResourceManager.Verdict.WONT_FIT) {
                _state.update {
                    it.copy(error = "Not enough free memory: estimated peak ${fit.totalMb} MB, free ${fit.availableMb} MB")
                }
                return@launch
            }

            _state.update { it.copy(loadingModel = true, error = null) }
            val settings = container.settings.current()
            runCatching {
                container.engine.load(
                    container.models.file(fileName).absolutePath,
                    settings.contextSize,
                    settings.gpuLayers,
                )
            }.onSuccess {
                container.settings.setActiveModel(fileName)
                _state.update { s -> s.copy(loadingModel = false, message = "$fileName loaded") }
            }.onFailure { error ->
                _state.update { s -> s.copy(loadingModel = false, error = error.message ?: "Load failed") }
            }
            refresh()
        }
    }

    fun delete(fileName: String) {
        viewModelScope.launch {
            container.engine.unload()
            dev.localmind.service.InferenceService.stop(appContext)
            container.models.delete(fileName)
            _state.update { it.copy(message = "$fileName deleted") }
            refresh()
        }
    }

    fun clearMessages() = _state.update { it.copy(message = null, error = null) }

    private fun updateCard(id: String, transform: (ModelCardState) -> ModelCardState) {
        _state.update { current ->
            current.copy(cards = current.cards.map { if (it.entry.id == id) transform(it) else it })
        }
    }
}
