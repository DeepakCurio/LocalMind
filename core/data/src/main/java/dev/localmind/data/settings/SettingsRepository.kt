package dev.localmind.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore("localmind_settings")

/**
 * User-visible policy. Defaults follow the blueprint's §17 table: network off,
 * auto-write off, patch approval on, 2K context, CPU-first, checksums required,
 * cloud backup off, telemetry local only.
 */
data class AppSettings(
    val activeModelFile: String? = null,
    val contextSize: Int = DEFAULT_CONTEXT,
    /** File names the user accepted without a pinned checksum. Asked once. */
    val unverifiedConsent: Set<String> = emptySet(),
    val gpuLayers: Int = 0,
    val temperature: Float = 0.7f,
    val thinkingEnabled: Boolean = false,

    /** Off by default. When on, writes are still limited by [AutoWritePolicy]. */
    val allowAutoWrite: Boolean = false,
    val confirmDelete: Boolean = true,
    val confirmShare: Boolean = true,
    val requirePatchApproval: Boolean = true,

    /** Web research. Off until the user turns it on; the UI shows the state. */
    val allowNetwork: Boolean = false,
    /** WebView automation is a separate, later grant than plain research. */
    val allowBrowserAutomation: Boolean = false,

    val workspaceUri: String? = null,
    val onboardingDone: Boolean = false,
    val allFilesAccess: Boolean = false,

    val toolRoundsOrdinary: Int = 6,
    val toolRoundsComplex: Int = 10,

    /** Accept a model whose artifact has no recorded checksum. Off by default. */
    val allowUnverifiedModels: Boolean = false,

    val searchEndpoint: String = DEFAULT_SEARCH_ENDPOINT,

    /** "system", "light" or "dark". Applied at the theme, not just stored. */
    val themeMode: String = THEME_SYSTEM,
) {
    companion object {
        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"

        /** True when the theme should render dark for this mode. */
        fun isDark(mode: String, systemIsDark: Boolean): Boolean = when (mode) {
            THEME_LIGHT -> false
            THEME_DARK -> true
            else -> systemIsDark
        }
        const val DEFAULT_SEARCH_ENDPOINT = "https://html.duckduckgo.com/html/?q="
        const val DEFAULT_CONTEXT = 4096
        const val EXTENDED_CONTEXT = 8192
        const val MAX_TOOL_OUTPUT_BYTES = 24_000
    }
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val activeModel = stringPreferencesKey("active_model")
        val contextSize = intPreferencesKey("context_size")
        val unverifiedConsent = stringSetPreferencesKey("unverified_consent")
        val gpuLayers = intPreferencesKey("gpu_layers")
        val temperature = floatPreferencesKey("temperature")
        val thinking = booleanPreferencesKey("thinking")
        val autoWrite = booleanPreferencesKey("auto_write")
        val confirmDelete = booleanPreferencesKey("confirm_delete")
        val confirmShare = booleanPreferencesKey("confirm_share")
        val patchApproval = booleanPreferencesKey("patch_approval")
        val allowNetwork = booleanPreferencesKey("allow_network")
        val browserAutomation = booleanPreferencesKey("browser_automation")
        val workspaceUri = stringPreferencesKey("workspace_uri")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val allFiles = booleanPreferencesKey("all_files")
        val roundsOrdinary = intPreferencesKey("rounds_ordinary")
        val roundsComplex = intPreferencesKey("rounds_complex")
        val allowUnverified = booleanPreferencesKey("allow_unverified_models")
        val searchEndpoint = stringPreferencesKey("search_endpoint")
        val themeMode = stringPreferencesKey("theme_mode")
    }

    val settings: Flow<AppSettings> = context.settingsStore.data.map { prefs ->
        AppSettings(
            activeModelFile = prefs[Keys.activeModel],
            contextSize = prefs[Keys.contextSize] ?: AppSettings.DEFAULT_CONTEXT,
            unverifiedConsent = prefs[Keys.unverifiedConsent] ?: emptySet(),
            gpuLayers = prefs[Keys.gpuLayers] ?: 0,
            temperature = prefs[Keys.temperature] ?: 0.7f,
            thinkingEnabled = prefs[Keys.thinking] ?: false,
            allowAutoWrite = prefs[Keys.autoWrite] ?: false,
            confirmDelete = prefs[Keys.confirmDelete] ?: true,
            confirmShare = prefs[Keys.confirmShare] ?: true,
            requirePatchApproval = prefs[Keys.patchApproval] ?: true,
            allowNetwork = prefs[Keys.allowNetwork] ?: false,
            allowBrowserAutomation = prefs[Keys.browserAutomation] ?: false,
            workspaceUri = prefs[Keys.workspaceUri],
            onboardingDone = prefs[Keys.onboardingDone] ?: false,
            allFilesAccess = prefs[Keys.allFiles] ?: false,
            toolRoundsOrdinary = prefs[Keys.roundsOrdinary] ?: 6,
            toolRoundsComplex = prefs[Keys.roundsComplex] ?: 10,
            allowUnverifiedModels = prefs[Keys.allowUnverified] ?: false,
            searchEndpoint = prefs[Keys.searchEndpoint] ?: AppSettings.DEFAULT_SEARCH_ENDPOINT,
            themeMode = prefs[Keys.themeMode] ?: AppSettings.THEME_SYSTEM,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setActiveModel(fileName: String?) = edit { it[Keys.activeModel] = fileName ?: "" }
    suspend fun setContextSize(size: Int) = edit { it[Keys.contextSize] = size.coerceIn(1024, 8192) }

    /**
     * Remembers that the user accepted this file without a pinned checksum, so
     * the question is asked once instead of on every tap.
     */
    suspend fun setUnverifiedConsent(fileName: String) = edit { prefs ->
        prefs[Keys.unverifiedConsent] = (prefs[Keys.unverifiedConsent] ?: emptySet()) + fileName
    }
    suspend fun setGpuLayers(layers: Int) = edit { it[Keys.gpuLayers] = layers.coerceIn(0, 99) }
    suspend fun setTemperature(value: Float) = edit { it[Keys.temperature] = value.coerceIn(0f, 1.5f) }
    suspend fun setThinking(enabled: Boolean) = edit { it[Keys.thinking] = enabled }
    suspend fun setAutoWrite(enabled: Boolean) = edit { it[Keys.autoWrite] = enabled }
    suspend fun setConfirmDelete(enabled: Boolean) = edit { it[Keys.confirmDelete] = enabled }
    suspend fun setConfirmShare(enabled: Boolean) = edit { it[Keys.confirmShare] = enabled }
    suspend fun setPatchApproval(enabled: Boolean) = edit { it[Keys.patchApproval] = enabled }
    suspend fun setAllowNetwork(enabled: Boolean) = edit { it[Keys.allowNetwork] = enabled }
    suspend fun setBrowserAutomation(enabled: Boolean) = edit { it[Keys.browserAutomation] = enabled }
    suspend fun setWorkspace(uri: String?) = edit { it[Keys.workspaceUri] = uri ?: "" }
    suspend fun setOnboardingDone(done: Boolean) = edit { it[Keys.onboardingDone] = done }
    suspend fun setAllFilesAccess(enabled: Boolean) = edit { it[Keys.allFiles] = enabled }
    suspend fun setToolRounds(ordinary: Int, complex: Int) = edit {
        it[Keys.roundsOrdinary] = ordinary.coerceIn(1, 8)
        it[Keys.roundsComplex] = complex.coerceIn(1, 16)
    }
    suspend fun setAllowUnverifiedModels(enabled: Boolean) = edit { it[Keys.allowUnverified] = enabled }

    suspend fun setThemeMode(mode: String) = edit {
        it[Keys.themeMode] = when (mode) {
            AppSettings.THEME_LIGHT, AppSettings.THEME_DARK -> mode
            else -> AppSettings.THEME_SYSTEM
        }
    }
    suspend fun setSearchEndpoint(endpoint: String) = edit { it[Keys.searchEndpoint] = endpoint }

    suspend fun wipe() {
        context.settingsStore.edit { it.clear() }
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.settingsStore.edit { block(it) }
    }
}
