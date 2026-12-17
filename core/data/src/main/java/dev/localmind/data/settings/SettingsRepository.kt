package dev.localmind.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore("localmind_settings")

/** Everything the user can change, in one immutable object. */
data class AppSettings(
    val activeModelFile: String? = null,
    val contextSize: Int = 4096,
    val gpuLayers: Int = 99,
    val temperature: Float = 0.7f,
    val thinkingEnabled: Boolean = true,
    /** fs.write runs without asking. Off by default: the blueprint's rule is
     *  "auto + undo", and undo only exists if we keep the old bytes. */
    val allowAutoWrite: Boolean = false,
    val confirmDelete: Boolean = true,
    val confirmShare: Boolean = true,
    /** Off means the web tools refuse to run at all. */
    val allowNetwork: Boolean = false,
    val liteMode: Boolean = false,
    val workspaceUri: String? = null,
    val onboardingDone: Boolean = false,
    val allFilesAccess: Boolean = false,
    val maxRounds: Int = 8,
    val searchEndpoint: String = DEFAULT_SEARCH_ENDPOINT,
) {
    companion object {
        const val DEFAULT_SEARCH_ENDPOINT = "https://html.duckduckgo.com/html/?q="
        /** Lite mode drops to this so a 8 GB phone under pressure still answers. */
        const val LITE_CONTEXT = 2048
        const val FULL_CONTEXT = 4096
    }
}

class SettingsRepository(private val context: Context) {

    private object Keys {
        val activeModel = stringPreferencesKey("active_model")
        val contextSize = intPreferencesKey("context_size")
        val gpuLayers = intPreferencesKey("gpu_layers")
        val temperature = floatPreferencesKey("temperature")
        val thinking = booleanPreferencesKey("thinking")
        val autoWrite = booleanPreferencesKey("auto_write")
        val confirmDelete = booleanPreferencesKey("confirm_delete")
        val confirmShare = booleanPreferencesKey("confirm_share")
        val allowNetwork = booleanPreferencesKey("allow_network")
        val liteMode = booleanPreferencesKey("lite_mode")
        val workspaceUri = stringPreferencesKey("workspace_uri")
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val allFiles = booleanPreferencesKey("all_files")
        val maxRounds = intPreferencesKey("max_rounds")
        val searchEndpoint = stringPreferencesKey("search_endpoint")
    }

    val settings: Flow<AppSettings> = context.settingsStore.data.map { prefs ->
        AppSettings(
            activeModelFile = prefs[Keys.activeModel],
            contextSize = prefs[Keys.contextSize] ?: AppSettings.FULL_CONTEXT,
            gpuLayers = prefs[Keys.gpuLayers] ?: 99,
            temperature = prefs[Keys.temperature] ?: 0.7f,
            thinkingEnabled = prefs[Keys.thinking] ?: true,
            allowAutoWrite = prefs[Keys.autoWrite] ?: false,
            confirmDelete = prefs[Keys.confirmDelete] ?: true,
            confirmShare = prefs[Keys.confirmShare] ?: true,
            allowNetwork = prefs[Keys.allowNetwork] ?: false,
            liteMode = prefs[Keys.liteMode] ?: false,
            workspaceUri = prefs[Keys.workspaceUri],
            onboardingDone = prefs[Keys.onboardingDone] ?: false,
            allFilesAccess = prefs[Keys.allFiles] ?: false,
            maxRounds = prefs[Keys.maxRounds] ?: 8,
            searchEndpoint = prefs[Keys.searchEndpoint] ?: AppSettings.DEFAULT_SEARCH_ENDPOINT,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setActiveModel(fileName: String?) = edit { it[Keys.activeModel] = fileName ?: "" }
    suspend fun setContextSize(size: Int) = edit { it[Keys.contextSize] = size }
    suspend fun setGpuLayers(layers: Int) = edit { it[Keys.gpuLayers] = layers }
    suspend fun setTemperature(value: Float) = edit { it[Keys.temperature] = value }
    suspend fun setThinking(enabled: Boolean) = edit { it[Keys.thinking] = enabled }
    suspend fun setAutoWrite(enabled: Boolean) = edit { it[Keys.autoWrite] = enabled }
    suspend fun setConfirmDelete(enabled: Boolean) = edit { it[Keys.confirmDelete] = enabled }
    suspend fun setConfirmShare(enabled: Boolean) = edit { it[Keys.confirmShare] = enabled }
    suspend fun setAllowNetwork(enabled: Boolean) = edit { it[Keys.allowNetwork] = enabled }
    suspend fun setLiteMode(enabled: Boolean) = edit { it[Keys.liteMode] = enabled }
    suspend fun setWorkspace(uri: String?) = edit { it[Keys.workspaceUri] = uri ?: "" }
    suspend fun setOnboardingDone(done: Boolean) = edit { it[Keys.onboardingDone] = done }
    suspend fun setAllFilesAccess(enabled: Boolean) = edit { it[Keys.allFiles] = enabled }
    suspend fun setMaxRounds(rounds: Int) = edit { it[Keys.maxRounds] = rounds.coerceIn(1, 16) }
    suspend fun setSearchEndpoint(endpoint: String) = edit { it[Keys.searchEndpoint] = endpoint }

    /** Wipes every preference, including the workspace grant. Used by "Delete all data". */
    suspend fun wipe() = context.settingsStore.edit { it.clear() }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.settingsStore.edit { block(it) }
    }
}
