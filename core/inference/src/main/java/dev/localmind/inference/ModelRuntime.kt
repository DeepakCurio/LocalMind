package dev.localmind.inference

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one place that decides what the model is doing.
 *
 * Before this existed, three things each believed they owned the model:
 * [ModelsViewModel] called `engine.load` from the Models screen, `ChatViewModel`
 * called it again whenever the settings flow emitted, and `activeModelFile` was
 * read as if it were proof that native inference was loaded. A download
 * finishing wrote `activeModelFile`, the settings flow emitted, and the chat
 * screen loaded the model that the Models screen had just loaded — unloading and
 * reloading it, and leaving the UI unsure whether anything was loaded at all.
 *
 * Now both screens call [load], the operation is idempotent, and the state below
 * is the only answer to "is a model loaded". Nothing here is Android-specific,
 * so the lifecycle is driven by tests with a fake engine and a fake file source.
 */
enum class ModelState {
    /** No usable file on disk. */
    NOT_INSTALLED,

    /** A transfer is in flight for this file. */
    DOWNLOADING,

    /** Bytes are complete; the digest and GGUF header are being checked. */
    VERIFYING,

    /** A verified file on disk that nothing has loaded. */
    INSTALLED,

    LOADING,
    LOADED,
    LOAD_FAILED,
    UNLOADING,

    /** The file was deleted on purpose. */
    DELETED,
}

/** What we can say about an installed file's digest without rehashing 1.2 GB. */
enum class DigestStatus {
    /** The recorded digest equals the catalog's pinned digest. */
    VERIFIED,

    /** No digest recorded for this file yet, or no digest pinned in the catalog. */
    UNVERIFIED,

    /** A digest is recorded and it does not match the catalog. */
    MISMATCH,
}

/**
 * Everything [ModelRuntime] needs to know about the filesystem and the catalog.
 *
 * Kept as an interface so the lifecycle can be tested without a device, and so
 * `core:inference` does not have to depend on `core:data`.
 */
interface ModelFileSource {

    fun absolutePath(fileName: String): String

    fun exists(fileName: String): Boolean

    fun sizeBytes(fileName: String): Long

    fun manifest(fileName: String): ModelManifest.Manifest?

    fun digestStatus(fileName: String): DigestStatus

    /** The digest recorded at install time, if any. */
    fun recordedSha256(fileName: String): String?

    /** `general.architecture` the catalog expects, or null when the file is unknown. */
    fun expectedArchitecture(fileName: String): String?
}

/**
 * The facts behind a load attempt. Shown to the user when something fails, and
 * the difference between "it did not work" and a report someone can act on.
 *
 * The absolute path is kept out of the normal UI (it is a local filesystem
 * detail) and shown only in the failure detail.
 */
data class LoadDiagnostics(
    val fileName: String,
    val path: String,
    val exists: Boolean,
    val sizeBytes: Long,
    val digest: DigestStatus,
    val recordedSha256: String?,
    val architecture: String?,
    val expectedArchitecture: String?,
    val chatTemplate: Boolean,
    val blockCount: Int?,
    val tensorCount: Long,
    val contextSize: Int,
    val gpuLayers: Int,
    val availableRamMb: Long,
    val backendAvailable: Boolean,
    val durationMs: Long,
    val failure: String? = null,
) {
    val sizeMb: Long get() = sizeBytes / (1024 * 1024)

    /** One block of text, for the failure card. */
    fun report(): String = buildString {
        appendLine("file      $fileName")
        appendLine("path      $path")
        appendLine("exists    $exists")
        appendLine("size      ${sizeMb} MB")
        appendLine("sha256    ${recordedSha256?.take(16) ?: "not recorded"} (${digest.name.lowercase()})")
        appendLine("arch      ${architecture ?: "unknown"}${expectedArchitecture?.let { " (expected $it)" } ?: ""}")
        appendLine("template  ${if (chatTemplate) "present" else "missing"}")
        appendLine("layers    ${blockCount ?: "unknown"}  tensors ${tensorCount}")
        appendLine("context   $contextSize  gpu layers $gpuLayers")
        appendLine("ram       $availableRamMb MB free")
        append("backend   ${if (backendAvailable) "available" else "not built into this APK"}")
        if (durationMs > 0) append("\nload time $durationMs ms")
        failure?.let { append("\nreason    $it") }
    }
}

data class ModelRuntimeState(
    val state: ModelState = ModelState.NOT_INSTALLED,
    /** The model [state] describes. */
    val fileName: String? = null,
    val contextSize: Int = 0,
    val gpuLayers: Int = 0,
    val diagnostics: LoadDiagnostics? = null,
    /** Human-readable detail for the current state; never the only source of truth. */
    val message: String? = null,
    val loadedAtMillis: Long = 0,
    /**
     * A transfer running alongside a loaded model. Kept separate because one
     * model can be loaded while another is downloading, and a download must not
     * erase the fact that something is loaded.
     */
    val transferFile: String? = null,
    val transferState: ModelState? = null,
) {
    val isLoaded: Boolean get() = state == ModelState.LOADED
    val isBusy: Boolean get() = state == ModelState.LOADING || state == ModelState.UNLOADING
    val isTransferring: Boolean
        get() = transferState == ModelState.DOWNLOADING || transferState == ModelState.VERIFYING
}

sealed interface LoadResult {
    /** This call loaded the model. */
    data object Loaded : LoadResult

    /** The same model was already loaded with the same settings; nothing happened. */
    data object AlreadyLoaded : LoadResult

    data class Failed(val reason: String, val diagnostics: LoadDiagnostics?) : LoadResult
}

/**
 * Owns the model lifecycle: what is installed, what is loading, what is loaded,
 * and why a load failed.
 *
 * Guarantees, each one covered by a test:
 *   * one load at a time — a [Mutex] serialises load and unload;
 *   * [load] is idempotent — asking twice for the model that is already loaded
 *     returns [LoadResult.AlreadyLoaded] and does not unload and reload it;
 *   * a download finishing never loads anything;
 *   * a failed load never throws and always leaves a reason plus diagnostics;
 *   * [ModelState] is the only answer to "is a model loaded" — never a setting.
 */
class ModelRuntime(
    private val engine: InferenceEngine,
    private val files: ModelFileSource,
    private val availableRamMb: () -> Long,
    private val backendAvailable: () -> Boolean,
    /**
     * Extra refusals the app knows about and this module does not: the memory
     * budget, the browser competing for RAM, and so on. Suspending because the
     * settings it reads are a flow.
     */
    private val blockers: suspend (String, ModelManifest.Manifest?) -> List<String> = { _, _ -> emptyList() },
    private val onLoaded: (String) -> Unit = {},
    private val onUnloaded: () -> Unit = {},
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    private val mutex = Mutex()
    private val _state = MutableStateFlow(ModelRuntimeState())
    val state: StateFlow<ModelRuntimeState> = _state.asStateFlow()

    /**
     * Startup reconciliation: what the saved setting says versus what is on disk.
     *
     * Never downloads and never loads. A model the user already has is reported
     * as [ModelState.INSTALLED]; a setting that points at a file which is gone is
     * reported as [ModelState.NOT_INSTALLED] with a reason, instead of failing
     * later on the first Load tap.
     */
    fun reconcile(activeModelFile: String?) {
        val fileName = activeModelFile?.takeIf { it.isNotBlank() }
        val current = _state.value
        if (current.state == ModelState.LOADED && current.fileName == fileName) return
        when {
            fileName == null -> _state.value = ModelRuntimeState(state = ModelState.NOT_INSTALLED)
            files.exists(fileName) -> _state.value = ModelRuntimeState(
                state = ModelState.INSTALLED,
                fileName = fileName,
                message = "$fileName is installed and has not been loaded",
            )
            else -> _state.value = ModelRuntimeState(
                state = ModelState.NOT_INSTALLED,
                fileName = fileName,
                message = "$fileName was the selected model but is no longer on disk",
            )
        }
    }

    /**
     * Loads [fileName], or reports why it cannot be loaded.
     *
     * Idempotent for the same file and the same settings. A second caller that
     * arrives while a load is in flight waits for it and then sees the result,
     * instead of starting a competing load.
     */
    suspend fun load(fileName: String, contextSize: Int, gpuLayers: Int): LoadResult {
        if (isSameModelLoaded(fileName, contextSize, gpuLayers)) return LoadResult.AlreadyLoaded
        return mutex.withLock {
            // Re-checked under the lock: the wait above may have been for a load
            // of this exact model by another caller.
            if (isSameModelLoaded(fileName, contextSize, gpuLayers)) {
                return@withLock LoadResult.AlreadyLoaded
            }
            loadLocked(fileName, contextSize, gpuLayers)
        }
    }

    private fun isSameModelLoaded(fileName: String, contextSize: Int, gpuLayers: Int): Boolean {
        val current = _state.value
        return current.state == ModelState.LOADED &&
            current.fileName == fileName &&
            current.contextSize == contextSize &&
            current.gpuLayers == gpuLayers &&
            engine.isLoaded
    }

    private suspend fun loadLocked(fileName: String, contextSize: Int, gpuLayers: Int): LoadResult {
        val started = now()
        val path = files.absolutePath(fileName)
        val exists = files.exists(fileName)
        val size = files.sizeBytes(fileName)
        val manifest = if (exists) files.manifest(fileName) else null
        val digest = files.digestStatus(fileName)
        val expected = files.expectedArchitecture(fileName)

        fun diagnostics(failure: String?, durationMs: Long = 0): LoadDiagnostics = LoadDiagnostics(
            fileName = fileName,
            path = path,
            exists = exists,
            sizeBytes = size,
            digest = digest,
            recordedSha256 = files.recordedSha256(fileName),
            architecture = manifest?.architecture,
            expectedArchitecture = expected,
            chatTemplate = manifest?.hasChatTemplate ?: false,
            blockCount = manifest?.blockCount,
            tensorCount = manifest?.tensorCount ?: 0,
            contextSize = contextSize,
            gpuLayers = gpuLayers,
            availableRamMb = availableRamMb(),
            backendAvailable = backendAvailable(),
            durationMs = durationMs,
            failure = failure,
        )

        fun refuse(state: ModelState, reason: String, durationMs: Long = 0): LoadResult {
            _state.value = ModelRuntimeState(
                state = state,
                fileName = fileName,
                contextSize = contextSize,
                gpuLayers = gpuLayers,
                diagnostics = diagnostics(reason, durationMs),
                message = reason,
            )
            return LoadResult.Failed(reason, _state.value.diagnostics)
        }

        // 1. Can this build run a model at all?
        if (!backendAvailable()) {
            return refuse(
                ModelState.LOAD_FAILED,
                "This APK has no native engine, so no model can be loaded. Build with " +
                    "scripts/build-native.sh and repackage.",
            )
        }
        // 2. Is there a file?
        if (!exists || size <= 0) {
            return refuse(ModelState.NOT_INSTALLED, "$fileName is not installed. Download or import it first.")
        }
        // 3. Is it the file the catalog pins?
        if (digest == DigestStatus.MISMATCH) {
            return refuse(
                ModelState.LOAD_FAILED,
                "Refusing to load $fileName: the recorded SHA-256 does not match the catalog. " +
                    "Delete it and download again.",
            )
        }
        // 4. Does it parse as GGUF?
        if (manifest == null) {
            return refuse(ModelState.LOAD_FAILED, "$fileName is not a readable GGUF file.")
        }
        // 5. Is it the architecture this engine was built for?
        if (expected != null && manifest.architecture != expected) {
            return refuse(
                ModelState.LOAD_FAILED,
                "$fileName is a ${manifest.architecture} model, but the catalog expects $expected. " +
                    "The engine would load it into garbage.",
            )
        }
        // 6. Can we format a conversation for it?
        if (!manifest.hasChatTemplate) {
            return refuse(ModelState.LOAD_FAILED, "$fileName has no chat template inside the GGUF.")
        }
        // 7. Does the app's own budget allow it right now?
        val extra = blockers(fileName, manifest)
        if (extra.isNotEmpty()) {
            return refuse(ModelState.LOAD_FAILED, extra.first())
        }

        // 8. Load, and never throw.
        _state.value = ModelRuntimeState(
            state = ModelState.LOADING,
            fileName = fileName,
            contextSize = contextSize,
            gpuLayers = gpuLayers,
            diagnostics = diagnostics(null),
            message = "Loading $fileName…",
        )
        val outcome = runCatching { engine.load(path, contextSize, gpuLayers) }
        val duration = now() - started
        return outcome.fold(
            onSuccess = {
                if (!engine.isLoaded) {
                    // The engine returned without loading and without throwing.
                    return refuse(
                        ModelState.LOAD_FAILED,
                        "The engine returned without a model. It may have refused the file.",
                        duration,
                    )
                }
                _state.value = ModelRuntimeState(
                    state = ModelState.LOADED,
                    fileName = fileName,
                    contextSize = contextSize,
                    gpuLayers = gpuLayers,
                    diagnostics = diagnostics(null, duration),
                    message = "$fileName loaded",
                    loadedAtMillis = now(),
                )
                runCatching { onLoaded(fileName) }
                LoadResult.Loaded
            },
            onFailure = { error ->
                refuse(
                    ModelState.LOAD_FAILED,
                    error.message?.takeIf { it.isNotBlank() }
                        ?: "${error::class.java.simpleName} while loading $fileName",
                    duration,
                )
            },
        )
    }

    /** Frees the model. Safe to call when nothing is loaded. */
    suspend fun unload(): ModelRuntimeState = mutex.withLock {
        val current = _state.value
        if (current.state != ModelState.LOADED && !engine.isLoaded) {
            val settled = settleAfterUnload(current.fileName)
            _state.value = settled
            return@withLock settled
        }
        _state.value = current.copy(state = ModelState.UNLOADING, message = "Unloading…")
        runCatching { engine.unload() }
        runCatching { onUnloaded() }
        val settled = settleAfterUnload(current.fileName)
        _state.value = settled
        settled
    }

    private fun settleAfterUnload(fileName: String?): ModelRuntimeState {
        val name = fileName ?: _state.value.fileName
        return when {
            name == null -> ModelRuntimeState(state = ModelState.NOT_INSTALLED)
            files.exists(name) -> ModelRuntimeState(
                state = ModelState.INSTALLED,
                fileName = name,
                message = "$name is installed and has not been loaded",
            )
            else -> ModelRuntimeState(state = ModelState.NOT_INSTALLED, fileName = name)
        }
    }

    // ------------------------------------------------------------- transfers

    fun onDownloadStarted(fileName: String) = updateTransfer(fileName, ModelState.DOWNLOADING)

    fun onDownloadVerifying(fileName: String) = updateTransfer(fileName, ModelState.VERIFYING)

    /**
     * A download finished. This never loads anything: completing a transfer is
     * not a request to run the model, and the old code treated it as one.
     */
    fun onDownloadFinished(fileName: String, succeeded: Boolean) {
        val current = _state.value
        if (succeeded) {
            if (current.isLoaded) {
                _state.value = current.copy(transferFile = null, transferState = null)
            } else {
                _state.value = ModelRuntimeState(
                    state = ModelState.INSTALLED,
                    fileName = fileName,
                    message = "$fileName downloaded and verified; tap Load to run it",
                )
            }
        } else {
            _state.value = current.copy(
                transferFile = null,
                transferState = null,
                message = current.message ?: "$fileName did not finish downloading",
            )
        }
    }

    private fun updateTransfer(fileName: String, state: ModelState) {
        val current = _state.value
        if (current.isLoaded) {
            _state.value = current.copy(transferFile = fileName, transferState = state)
        } else {
            _state.value = ModelRuntimeState(
                state = state,
                fileName = fileName,
                message = if (state == ModelState.VERIFYING) {
                    "Checking $fileName…"
                } else {
                    "Downloading $fileName…"
                },
            )
        }
    }

    /** The file is gone on purpose. Unload first if it is the loaded one. */
    suspend fun onDeleted(fileName: String): ModelRuntimeState = mutex.withLock {
        val current = _state.value
        if (current.isLoaded && current.fileName == fileName) {
            runCatching { engine.unload() }
            runCatching { onUnloaded() }
            val next = ModelRuntimeState(state = ModelState.DELETED, fileName = fileName, message = "$fileName deleted")
            _state.value = next
            return@withLock next
        }
        // Deleting a file that is neither loaded nor tracked must not overwrite
        // the state of the model that *is* loaded. The old code wrote DELETED
        // over the top of it.
        if (current.fileName != fileName && current.transferFile != fileName) {
            return@withLock current
        }
        val next = ModelRuntimeState(state = ModelState.DELETED, fileName = fileName, message = "$fileName deleted")
        _state.value = next
        next
    }
}
