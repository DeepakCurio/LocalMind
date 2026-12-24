package dev.localmind.ui.changes

import androidx.compose.foundation.background
import androidx.compose.runtime.remember
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.localmind.AppContainer
import dev.localmind.tools.filesystem.PatchEngine
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.EmptyState
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.PrimaryButton
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LMIcons
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChangesUiState(
    val proposals: List<PatchEngine.Proposal> = emptyList(),
    val undoAvailable: Boolean = false,
    val lastResult: String? = null,
    val error: String? = null,
)

/**
 * The approval surface for patches.
 *
 * Applying here issues the one-time token, so the same file cannot be written
 * by the model without passing through this screen or the chat card that mirrors
 * it.
 */
class ChangesViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(ChangesUiState())
    val state: StateFlow<ChangesUiState> = _state.asStateFlow()

    fun refresh() {
        _state.update {
            it.copy(proposals = container.proposals.all(), undoAvailable = container.undo.last() != null)
        }
    }

    fun apply(proposal: PatchEngine.Proposal) {
        viewModelScope.launch {
            _state.update { it.copy(error = null) }
            val token = container.gate.issueApproval(
                toolName = "patch_apply",
                argsJson = """{"proposal_id":"${proposal.id}"}""",
                targetPath = proposal.path,
                baseFileHash = proposal.baseHash,
            )
            when (val result = container.patchEngine.apply(proposal, token.id, container.patchEngine.argsHashFor(proposal.id))) {
                is PatchEngine.ApplyResult.Applied -> {
                    container.proposals.remove(proposal.id)
                    _state.update {
                        it.copy(
                            proposals = container.proposals.all(),
                            undoAvailable = true,
                            lastResult = "Applied ${result.path}: +${result.added} -${result.removed}, verified",
                            error = null,
                        )
                    }
                }

                is PatchEngine.ApplyResult.Rejected -> _state.update {
                    it.copy(error = result.reason)
                }
            }
        }
    }

    fun discard(proposal: PatchEngine.Proposal) {
        container.proposals.remove(proposal.id)
        _state.update { it.copy(proposals = container.proposals.all()) }
    }

    fun undo() {
        viewModelScope.launch {
            _state.update { it.copy(error = null) }
            val entry = container.undo.pop()
            if (entry == null) {
                _state.update { it.copy(error = "Nothing to undo") }
                return@launch
            }
            val previous = entry.previous
            runCatching {
                if (previous == null) container.files.delete(entry.path)
                else container.files.write(entry.path, previous)
            }.onSuccess {
                _state.update {
                    it.copy(undoAvailable = container.undo.last() != null, lastResult = "Restored ${entry.path}")
                }
            }.onFailure {
                _state.update { s -> s.copy(error = "Undo failed: ${it.message}") }
            }
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }
}

@Composable
fun ChangesScreen(
    state: ChangesUiState,
    onApply: (PatchEngine.Proposal) -> Unit,
    onDiscard: (PatchEngine.Proposal) -> Unit,
    onUndo: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(
            title = "Changes",
            icon = LMIcons.Diff,
            subtitle = "${state.proposals.size} pending · approval required before any write",
        )
        Divider()

        if (state.proposals.isEmpty()) {
            EmptyState(
                title = "No pending patches",
                body = "When the agent proposes an edit it appears here with the exact diff. " +
                    "Nothing is written until you approve it.",
                icon = LMIcons.Diff,
            )
        } else {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (proposal in state.proposals) {
                    LMCard {
                        Column {
                            Text(
                                proposal.path,
                                style = LM.type.mono,
                                color = LM.colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "+${proposal.added} -${proposal.removed} · base ${proposal.baseHash.take(8)}",
                                style = LM.type.caption,
                                color = LM.colors.text3,
                            )
                            Spacer(Modifier.height(8.dp))
                            DiffPreview(proposal.preview)
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryButton("Apply", modifier = Modifier.weight(1f)) { onApply(proposal) }
                                SecondaryButton("Discard", modifier = Modifier.weight(1f)) { onDiscard(proposal) }
                            }
                        }
                    }
                }
            }
        }

        Column(Modifier.padding(20.dp)) {
            if (state.undoAvailable) {
                SecondaryButton("Undo last write", modifier = Modifier.fillMaxWidth(), onClick = onUndo)
                Spacer(Modifier.height(8.dp))
            }
            state.lastResult?.let {
                Text(it, style = LM.type.caption, color = LM.colors.ok)
                Spacer(Modifier.height(6.dp))
            }
            state.error?.let {
                Text(it, style = LM.type.caption, color = LM.colors.danger)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "A patch is rejected if the file changed after the diff was generated. " +
                    "That is the check that stops a stale edit from overwriting your work.",
                style = LM.type.caption,
                color = LM.colors.text3,
            )
            // Clearance for the floating chat button.
            Spacer(Modifier.height(58.dp))
        }
    }
}

/**
 * A unified diff, coloured per line.
 *
 * Added lines get a green wash, removed lines a red one, and the marker stays in
 * the text so the meaning does not depend on colour alone.
 */
@Composable
private fun DiffPreview(preview: String) {
    val lines = remember(preview) { preview.lines().take(80) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(LM.colors.surface2)
            .border(1.dp, LM.colors.line, RoundedCornerShape(10.dp))
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
    ) {
        for (line in lines) {
            val added = line.startsWith("+") && !line.startsWith("+++")
            val removed = line.startsWith("-") && !line.startsWith("---")
            val tint = when {
                added -> LM.colors.ok
                removed -> LM.colors.danger
                else -> LM.colors.text2
            }
            Text(
                line.ifEmpty { " " },
                style = LM.type.code,
                color = tint,
                softWrap = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        when {
                            added -> LM.colors.addBg
                            removed -> LM.colors.delBg
                            else -> androidx.compose.ui.graphics.Color.Transparent
                        },
                    )
                    .padding(horizontal = 10.dp, vertical = 1.dp),
            )
        }
    }
}
