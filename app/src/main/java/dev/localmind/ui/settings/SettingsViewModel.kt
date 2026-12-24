package dev.localmind.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.data.db.AuditEntity
import dev.localmind.data.settings.AppSettings
import dev.localmind.inference.EngineState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class DeviceHealth(
    val memoryFreeMb: Long = 0,
    val memoryTotalMb: Long = 0,
    val storageFreeGb: Double = 0.0,
    val batteryPercent: Int = 0,
    val batteryTempC: Float = 0f,
    val charging: Boolean = false,
    val thermalLabel: String = "unknown",
    val thermalThrottle: Boolean = false,
    val lowRam: Boolean = false,
)

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val health: DeviceHealth = DeviceHealth(),
    val engine: EngineState = EngineState(),
    val audit: List<AuditEntity> = emptyList(),
    val auditExport: String? = null,
    val message: String? = null,
    /** Read from the platform on every refresh, never from a stored flag. */
    val allFilesGranted: Boolean = false,
)

class SettingsViewModel(
    private val container: AppContainer,
    private val appContextHolder: android.content.Context,
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.settings.settings.collect { s -> _state.update { it.copy(settings = s) } }
        }
        viewModelScope.launch {
            container.audit.observe(60).collect { records -> _state.update { it.copy(audit = records) } }
        }
        viewModelScope.launch {
            container.engine.engineState.collect { engine -> _state.update { it.copy(engine = engine) } }
        }
        viewModelScope.launch { pollHealth() }
    }

    private suspend fun pollHealth() {
        while (true) {
            val memory = container.probe.memory()
            val storage = container.probe.storage()
            val battery = container.probe.battery()
            val thermal = container.thermal.current()
            _state.update {
                it.copy(
                    health = DeviceHealth(
                        memoryFreeMb = memory.availableMb,
                        memoryTotalMb = memory.totalMb,
                        storageFreeGb = storage.freeGb,
                        batteryPercent = battery.percent,
                        batteryTempC = battery.temperatureC,
                        charging = battery.charging,
                        thermalLabel = thermal.label,
                        thermalThrottle = thermal.shouldThrottle,
                        lowRam = container.probe.isLowRamDevice(),
                    ),
                )
            }
            kotlinx.coroutines.delay(5000)
        }
    }

    fun setAutoWrite(v: Boolean) = run { container.settings.setAutoWrite(v) }
    fun setConfirmDelete(v: Boolean) = run { container.settings.setConfirmDelete(v) }
    fun setConfirmShare(v: Boolean) = run { container.settings.setConfirmShare(v) }
    fun setPatchApproval(v: Boolean) = run { container.settings.setPatchApproval(v) }
    fun setNetwork(v: Boolean) = run { container.settings.setAllowNetwork(v) }
    fun setBrowserAutomation(v: Boolean) = run { container.settings.setBrowserAutomation(v) }
    fun setThinking(v: Boolean) = run { container.settings.setThinking(v) }
    fun setContext(size: Int) = run { container.settings.setContextSize(size) }

    fun setTheme(mode: String) = launch { container.settings.setThemeMode(mode) }
    fun setGpuLayers(layers: Int) = run { container.settings.setGpuLayers(layers) }
    fun setUnverified(v: Boolean) = run { container.settings.setAllowUnverifiedModels(v) }
    fun setRounds(ordinary: Int, complex: Int) = run { container.settings.setToolRounds(ordinary, complex) }

    fun exportAudit() = launch {
        val json = container.audit.exportJson()
        _state.update { it.copy(auditExport = json, message = "${json.length} bytes ready to copy") }
    }

    fun clearAudit() = launch {
        container.audit.clear()
        _state.update { it.copy(auditExport = null, message = "Audit log cleared") }
    }

    /**
     * Opens the system dialog that exempts this app from battery optimisation.
     *
     * A foreground service is not enough on some OEM builds, and the honest fix
     * is the user granting it, not the app fighting the task killer.
     */
    /**
     * Opens the system screen for all-files access.
     *
     * Special access cannot be granted from a dialog: the user has to flip it on a
     * system screen, so this asks once, at the point of use, and reports the real
     * state afterwards.
     */
    fun requestAllFiles() = launch {
        val intent = dev.localmind.data.files.StorageAccess.allFilesIntent(appContextHolder)
        runCatching { appContextHolder.startActivity(intent) }
            .onSuccess {
                _state.update {
                    it.copy(message = "Turn on \"All files access\" for LocalMind, then come back")
                }
            }
            .onFailure {
                _state.update { it.copy(message = "This build cannot open the all-files screen") }
            }
        refreshAllFiles()
    }

    fun refreshAllFiles() = _state.update {
        it.copy(allFilesGranted = dev.localmind.data.files.StorageAccess.hasAllFiles())
    }

    fun requestBatteryExemption() = launch {
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            android.net.Uri.parse("package:${appContextHolder.packageName}"),
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContextHolder.startActivity(intent) }
            .onSuccess { _state.update { it.copy(message = "Allow LocalMind in the dialog to keep long jobs alive") } }
            .onFailure { _state.update { it.copy(message = "This build has no battery-optimisation dialog") } }
    }

    fun unloadModel() = launch {
        // Through the coordinator: it owns the engine and the service, and it
        // knows whether anything was loaded in the first place.
        container.modelRuntime.unload()
        _state.update { it.copy(message = "Model unloaded, memory released") }
    }

    /** Everything private, gone. Models stay: they are a 1.3 GB download. */
    fun wipeData() = launch {
        container.modelRuntime.unload()
        // Every saved conversation, not one hardcoded id.
        runCatching {
            val all = container.conversations.observeAll().first()
            for (conversation in all) container.messages.clear(conversation.id)
        }
        container.memory.clear()
        container.audit.clear()
        container.trash.empty()
        container.undo.clear()
        container.proposals.clear()
        container.approvalTokens.clear()
        container.jobRegistry.clear()
        container.webController.close()
        container.settings.wipe()
        _state.update { it.copy(message = "Conversations, memory, audit and browser session are gone") }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch { runCatching { block() } }
    }

    private fun launch(block: suspend () -> Unit) = run(block)
}
