package dev.localmind.ui.code

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.tools.CodeApplyTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class CodeUiState(
    val path: String = "",
    val diff: String = "",
    val preview: String? = null,
    val status: String? = null,
    val error: String? = null,
    val busy: Boolean = false,
    val applied: Boolean = false,
)

/**
 * Code mode is deliberately narrow: one file, one diff, preview, apply.
 * A 4B model asked to refactor a project produces something that looks right
 * and is not, so the UI never offers that.
 */
class CodeViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(CodeUiState())
    val state: StateFlow<CodeUiState> = _state.asStateFlow()

    private val tool: CodeApplyTool?
        get() = container.registry.find("code_apply") as? CodeApplyTool

    fun onPathChange(value: String) = _state.update { it.copy(path = value, preview = null) }

    fun onDiffChange(value: String) = _state.update { it.copy(diff = value, preview = null) }

    fun preview() {
        val current = _state.value
        if (current.path.isBlank() || current.diff.isBlank()) {
            _state.update { it.copy(error = "A file path and a diff are both needed") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, status = null) }
            val result = runCatching {
                tool?.preview(
                    buildJsonObject {
                        put("path", current.path.trim())
                        put("diff", current.diff)
                    },
                )
            }.getOrNull()
            _state.update {
                it.copy(
                    busy = false,
                    preview = result,
                    error = if (result == null) "Could not read ${current.path}" else null,
                )
            }
        }
    }

    fun apply() {
        val current = _state.value
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            val result = runCatching {
                tool?.run(
                    buildJsonObject {
                        put("path", current.path.trim())
                        put("diff", current.diff)
                    },
                )
            }.getOrNull()
            _state.update {
                it.copy(
                    busy = false,
                    applied = result?.ok == true,
                    status = result?.summary,
                    error = if (result == null || !result.ok) result?.summary ?: "Could not apply" else null,
                )
            }
        }
    }

    fun reset() = _state.update { CodeUiState() }
}
