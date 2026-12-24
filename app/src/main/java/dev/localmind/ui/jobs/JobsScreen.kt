package dev.localmind.ui.jobs

import androidx.compose.foundation.background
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
import dev.localmind.tools.execution.ExecutionResult
import dev.localmind.tools.execution.JobRecord
import dev.localmind.tools.execution.JobState
import dev.localmind.tools.execution.TaskKind
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.EmptyState
import dev.localmind.ui.common.LMCard
import dev.localmind.ui.common.MetaRow
import dev.localmind.ui.common.ScreenTitle
import dev.localmind.ui.common.SecondaryButton
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LMIcons
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class JobsUiState(
    val jobs: List<JobRecord> = emptyList(),
    val backends: List<String> = emptyList(),
    val running: Boolean = false,
    val message: String? = null,
)

class JobsViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(JobsUiState())
    val state: StateFlow<JobsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.jobRegistry.jobs.collect { jobs ->
                _state.update { it.copy(jobs = jobs.asReversed()) }
            }
        }
        refresh()
    }

    fun refresh() {
        _state.update { it.copy(backends = container.availableBackends(), message = null) }
    }

    /** Proves the pipeline end to end without needing Termux. */
    fun runLocalTree() {
        viewModelScope.launch {
            _state.update { it.copy(running = true) }
            val result = container.runLocalJob(TaskKind.CUSTOM, listOf("tree"))
            _state.update {
                it.copy(running = false, message = result.summary)
            }
        }
    }

    fun cancel(jobId: String) {
        val requested = container.cancelJob(jobId)
        _state.update {
            it.copy(message = if (requested) "Cancel requested for $jobId" else "Job $jobId is not running")
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }
}

@Composable
fun JobsScreen(
    state: JobsUiState,
    onRefresh: () -> Unit,
    onRunTree: () -> Unit,
    onCancel: (String) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        ScreenTitle(
            title = "Jobs",
            icon = LMIcons.Terminal,
            subtitle = if (state.backends.isEmpty()) "no execution backend" else state.backends.joinToString(" + "),
        )
        Divider()

        Column(Modifier.padding(20.dp)) {
            LMCard {
                Column {
                    Text("Execution backend", style = LM.type.caption, color = LM.colors.text3)
                    Spacer(Modifier.height(6.dp))
                    MetaRow("Termux", if ("termux" in state.backends) "available" else "not installed")
                    MetaRow("Local", if ("local" in state.backends) "available (grep, find, tree)" else "off")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Builds and tests need Termux with allow-external-apps. Without it a job is " +
                            "reported as not run, never as passed.",
                        style = LM.type.caption,
                        color = LM.colors.text3,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Refresh", modifier = Modifier.weight(1f), onClick = onRefresh)
                        SecondaryButton("Run tree", modifier = Modifier.weight(1f), onClick = onRunTree)
                    }
                    state.message?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = LM.type.caption, color = LM.colors.text2)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel("RUNS")

            if (state.jobs.isEmpty()) {
                EmptyState(
                    title = "No jobs yet",
                    body = "Builds, tests and commands appear here with their real exit code and output.",
                    icon = LMIcons.Terminal,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (record in state.jobs) {
                        JobCard(record, onCancel)
                    }
                }
            }
            // Clearance for the floating chat button.
            Spacer(Modifier.height(58.dp))
        }
    }
}

@Composable
private fun JobCard(record: JobRecord, onCancel: (String) -> Unit) {
    val result = record.result
    val tone = when (result?.state) {
        // Green means "this worked" — the accent is reserved for anything
        // interactive, so a finished job must not be blue.
        JobState.SUCCEEDED -> LM.colors.ok
        JobState.RUNNING, JobState.QUEUED -> LM.colors.waiting
        else -> LM.colors.danger
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, LM.colors.line, RoundedCornerShape(12.dp))
            .background(LM.colors.surface)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                "${record.job.kind.name.lowercase()} · ${record.job.id}",
                style = LM.type.mono,
                color = LM.colors.text,
                modifier = Modifier.weight(1f),
            )
            Text(record.state.name.lowercase(), style = LM.type.caption, color = tone)
        }
        Text(
            record.job.command.joinToString(" "),
            style = LM.type.caption,
            color = LM.colors.text3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (record.state == JobState.RUNNING || record.state == JobState.QUEUED) {
            Spacer(Modifier.height(6.dp))
            SecondaryButton("Cancel", modifier = Modifier.fillMaxWidth()) { onCancel(record.job.id) }
        }
        result?.let {
            Spacer(Modifier.height(6.dp))
            Text(
                "${it.summary} · exit ${it.exitCode ?: "not received"} · ${it.backend} · ${it.durationMs} ms" +
                    if (it.cancelled && !it.terminated) " · process may still run" else "",
                style = LM.type.caption,
                color = LM.colors.text2,
            )
            val output = buildString {
                if (it.stdout.isNotBlank()) append(it.stdout.trim())
                if (it.stderr.isNotBlank()) {
                    if (isNotEmpty()) append("\n")
                    append(it.stderr.trim())
                }
            }.take(1200)
            if (output.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    output,
                    style = LM.type.mono,
                    color = LM.colors.text2,
                    maxLines = 16,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
