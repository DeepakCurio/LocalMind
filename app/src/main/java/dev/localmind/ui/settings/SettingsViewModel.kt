package dev.localmind.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.data.db.AuditEntity
import dev.localmind.data.settings.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DeviceHealth(
    val memoryFreeMb: Long = 0,
    val memoryTotalMb: Long = 0,
    val storageFreeGb: Double = 0.0,
    val batteryPercent: Int = 0,
    val batteryTempC: Float = 0f,
    val charging: Boolean = false,
    val thermalStatus: Int = 0,
    val powerSaver: Boolean = false,
)

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val health: DeviceHealth = DeviceHealth(),
    val audit: List<AuditEntity> = emptyList(),
    val auditExport: String? = null,
    val message: String? = null,
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.settings.settings.collect { settings ->
                _state.update { it.copy(settings = settings) }
            }
        }
        viewModelScope.launch {
            container.audit.observe(120).collect { records ->
                _state.update { it.copy(audit = records) }
            }
        }
        viewModelScope.launch { refreshHealth() }
    }

    private suspend fun refreshHealth() {
        while (true) {
            val memory = container.probe.memory()
            val storage = container.probe.storage()
            val battery = container.probe.battery()
            _state.update {
                it.copy(
                    health = DeviceHealth(
                        memoryFreeMb = memory.availableMb,
                        memoryTotalMb = memory.totalMb,
                        storageFreeGb = storage.freeGb,
                        batteryPercent = battery.percent,
                        batteryTempC = battery.temperatureC,
                        charging = battery.charging,
                        thermalStatus = container.probe.thermalStatus(),
                        powerSaver = container.probe.isPowerSaverOn(),
                    ),
                )
            }
            kotlinx.coroutines.delay(5000)
        }
    }

    fun setAutoWrite(value: Boolean) = launch { container.settings.setAutoWrite(value) }
    fun setConfirmDelete(value: Boolean) = launch { container.settings.setConfirmDelete(value) }
    fun setConfirmShare(value: Boolean) = launch { container.settings.setConfirmShare(value) }
    fun setAllowNetwork(value: Boolean) = launch { container.settings.setAllowNetwork(value) }
    fun setThinking(value: Boolean) = launch { container.settings.setThinking(value) }

    fun setLiteMode(value: Boolean) = launch {
        container.settings.setLiteMode(value)
        container.settings.setContextSize(if (value) 2048 else 4096)
        _state.update {
            it.copy(message = if (value) "Lite mode: IQ4_XS + 2048 context" else "Full mode: 4096 context")
        }
    }

    fun setContextSize(size: Int) = launch { container.settings.setContextSize(size) }

    fun exportAudit() = launch {
        val json = container.audit.exportJson()
        _state.update { it.copy(auditExport = json, message = "${json.length} bytes of audit log ready") }
    }

    fun clearAudit() = launch {
        container.audit.clear()
        _state.update { it.copy(auditExport = null, message = "Audit log cleared") }
    }

    /** Everything the app stored, gone. Models stay: they are 3 GB of download. */
    fun wipeData() = launch {
        container.engine.free()
        container.messages.clear(dev.localmind.ui.chat.ChatViewModel.CONVERSATION_ID)
        container.memory.clear()
        container.audit.clear()
        container.trash.empty()
        container.undo.clear()
        container.settings.wipe()
        _state.update { it.copy(message = "Conversations, memory and audit are gone") }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { runCatching { block() } }
    }
}
