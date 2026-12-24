package dev.localmind

import android.content.Context
import dev.localmind.agent.AgentOrchestrator
import dev.localmind.agent.ContextAssembler
import dev.localmind.agent.ContextBlock
import dev.localmind.agent.PolicyGate
import dev.localmind.agent.ResultVerifier
import dev.localmind.agent.ToolCallValidator
import dev.localmind.agent.ToolRegistry
import dev.localmind.data.audit.AuditRepository
import dev.localmind.data.db.LocalMindDatabase
import dev.localmind.data.device.DeviceProbe
import dev.localmind.data.device.ResourceManager
import dev.localmind.data.device.ThermalMonitor
import dev.localmind.data.files.FileStore
import dev.localmind.data.files.TrashStore
import dev.localmind.data.files.UndoStore
import dev.localmind.data.memory.MemoryRepository
import dev.localmind.data.model.ModelCatalog
import dev.localmind.data.model.ModelStore
import dev.localmind.data.settings.SettingsRepository
import dev.localmind.inference.LlamaEngine
import dev.localmind.inference.ModelCompatibility
import dev.localmind.inference.ModelManifest
import dev.localmind.inference.ModelRuntime
import dev.localmind.platform.AndroidSharer
import dev.localmind.platform.WebViewController
import dev.localmind.tools.ApprovalContext
import dev.localmind.tools.ApprovalTokenStore
import dev.localmind.tools.browser.ApiDiscoverTool
import dev.localmind.tools.browser.ApiProbeTool
import dev.localmind.tools.browser.DocsSearchTool
import dev.localmind.tools.browser.SafeFetcher
import dev.localmind.tools.browser.WebFetchDocumentTool
import dev.localmind.tools.browser.WebFindInPageTool
import dev.localmind.tools.browser.WebOpenTool
import dev.localmind.tools.browser.WebSearchTool
import dev.localmind.tools.execution.ExecutionCoordinator
import dev.localmind.tools.execution.BuildProjectTool
import dev.localmind.tools.execution.JobRegistry
import dev.localmind.tools.execution.LintProjectTool
import dev.localmind.tools.execution.RunTestsTool
import dev.localmind.tools.execution.TaskCommands
import dev.localmind.tools.execution.TestResultReadTool
import dev.localmind.tools.filesystem.FsDeleteTool
import dev.localmind.tools.filesystem.FsListTool
import dev.localmind.tools.filesystem.FsReadTool
import dev.localmind.tools.filesystem.FsSearchTool
import dev.localmind.tools.filesystem.FsShareTool
import dev.localmind.tools.filesystem.FsWriteTool
import dev.localmind.tools.filesystem.PatchApplyTool
import dev.localmind.tools.filesystem.PatchEngine
import dev.localmind.tools.filesystem.PatchPreviewTool
import dev.localmind.tools.filesystem.ProposalStore
import dev.localmind.tools.filesystem.UndoPatchTool
import dev.localmind.tools.git.GitDiffTool
import dev.localmind.tools.git.GitLogTool
import dev.localmind.tools.git.GitRepository
import dev.localmind.tools.git.GitStatusTool
import dev.localmind.tools.memory.MemoryRecallTool
import dev.localmind.tools.memory.MemorySaveTool
import dev.localmind.tools.project.DependencyInspectTool
import dev.localmind.tools.project.ProjectIndexer
import dev.localmind.tools.project.ProjectInfoTool
import dev.localmind.tools.project.SymbolSearchTool
import dev.localmind.tools.text.TextExtract
import dev.localmind.service.InferenceService
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Manual dependency graph, wired in one place.
 *
 * Order matters: the approval store and proposal store are created before the
 * tools that use them, and the orchestrator is created last because it needs
 * everything else.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    // --- storage ----------------------------------------------------------
    val settings = SettingsRepository(appContext)
    private val database = LocalMindDatabase.build(appContext)
    val audit = AuditRepository(database.audit())
    val memory = MemoryRepository(database.memory(), database.chunks())
    val conversations = database.conversations()
    val messages = database.messages()
    val files = FileStore(appContext, settings)
    val trash = TrashStore(appContext)
    val undo = UndoStore()
    val models = ModelStore(appContext)

    // --- device -----------------------------------------------------------
    val probe = DeviceProbe(appContext)
    val resources = ResourceManager(probe)
    val thermal = ThermalMonitor(appContext)

    // --- inference --------------------------------------------------------
    val engine = LlamaEngine()

    /**
     * The one authority on whether a model is loaded.
     *
     * Both screens load through this, a repeated Load is a no-op, and a finished
     * download installs the file without loading it. The service start/stop sits
     * here because it is the only place that knows a load actually succeeded.
     */
    val modelRuntime = ModelRuntime(
        engine = engine,
        files = models,
        availableRamMb = { probe.memory().availableMb },
        backendAvailable = { engine.engineAvailable },
        blockers = { fileName, manifest -> modelBlockers(fileName, manifest) },
        onLoaded = { fileName ->
            InferenceService.start(
                appContext,
                "$fileName loaded, ${probe.memory().availableMb} MB free",
            )
        },
        onUnloaded = { InferenceService.stop(appContext) },
    )

    /**
     * Refusals the app knows and `core:inference` does not: the memory budget,
     * the browser holding RAM, and the model's own compatibility verdict.
     */
    private suspend fun modelBlockers(fileName: String, manifest: ModelManifest.Manifest?): List<String> {
        if (manifest == null) return emptyList()
        val contextSize = settings.current().contextSize
        val budget = resources.budget(
            manifest = manifest,
            fileBytes = models.file(fileName).length(),
            contextSize = contextSize,
            extra = ResourceManager.ExtraLoad(
                measuredPeakMb = engine.stats().peakRssMb,
                browserMb = if (webController.isAttached()) 220 else 0,
                indexMb = 0,
                concurrentJobMb = 0,
            ),
        )
        val verdict = ModelCompatibility.check(
            manifest = manifest,
            expectedArchitecture = ModelCatalog.byFileName(fileName)?.architecture,
            requestedContext = contextSize,
            availableRamMb = budget.availableMb,
            estimatedPeakMb = budget.totalMb,
        )
        return buildList {
            addAll(verdict.blockers)
            if (budget.verdict == ResourceManager.Verdict.WONT_FIT) {
                add(
                    "Not enough free memory: estimated peak ${budget.totalMb} MB, " +
                        "free ${budget.availableMb} MB",
                )
            }
        }
    }

    // --- tools ------------------------------------------------------------
    private val extract = TextExtract(appContext)
    private val fetcher = SafeFetcher()
    private val sharer = AndroidSharer(appContext, files)
    /** One-time browser approvals, bound to origin + snapshot + element. */
    val browserApprovals = dev.localmind.tools.browser.BrowserApprovalStore()
    val webController = WebViewController(appContext, fetcher, browserApprovals)

    val indexer = ProjectIndexer(files)
    val git = GitRepository(files)

    val approvalTokens = ApprovalTokenStore()
    val approvalContext = ApprovalContext()
    val proposals = ProposalStore()
    val patchEngine = PatchEngine(files, undo, approvalTokens)

    val jobRegistry = JobRegistry()
    private val execution = ExecutionCoordinator(appContext, jobRegistry, files, indexer)
    private val taskCommands = TaskCommands(indexer, execution)

    val registry = ToolRegistry(
        listOf(
            ProjectInfoTool(indexer),
            SymbolSearchTool(indexer),
            DependencyInspectTool(indexer, files),
            FsListTool(files),
            FsReadTool(files, extract),
            FsWriteTool(files, undo),
            FsDeleteTool(files, trash),
            FsShareTool(files, sharer),
            FsSearchTool(files),
            GitStatusTool(git),
            GitDiffTool(git, files),
            GitLogTool(git),
            PatchPreviewTool(patchEngine, proposals),
            PatchApplyTool(patchEngine, proposals, approvalContext),
            UndoPatchTool(undo, files),
            BuildProjectTool(taskCommands),
            RunTestsTool(taskCommands),
            LintProjectTool(taskCommands),
            TestResultReadTool(jobRegistry),
            WebSearchTool(settings, fetcher),
            WebOpenTool(settings, fetcher),
            WebFindInPageTool(settings, fetcher),
            WebFetchDocumentTool(settings, fetcher, extract),
            DocsSearchTool(settings, fetcher),
            ApiDiscoverTool(settings, fetcher),
            ApiProbeTool(settings, fetcher),
            MemorySaveTool(memory),
            MemoryRecallTool(memory),
        ),
    )

    // --- agent ------------------------------------------------------------
    val gate = PolicyGate(approvalTokens).also {
        // Scoped path rules narrow what auto-write may touch.
        dev.localmind.agent.AutoWritePolicy.scopeEffect = { path ->
            files.scopedEffect(path).name.lowercase()
        }
    }
    private val assembler = ContextAssembler(engine, budget = 2048)

    val orchestrator = AgentOrchestrator(
        engine = engine,
        registry = registry,
        gate = gate,
        assembler = assembler,
        audit = audit,
        validator = ToolCallValidator(),
        patches = patchEngine,
        proposals = proposals,
        approvalContext = approvalContext,
        tokens = approvalTokens,
        verifier = ResultVerifier(),
        // Pause between rounds while the phone is hot; resume by itself.
        thermal = dev.localmind.data.device.BatteryThermalGate(
            temperatureC = { runCatching { probe.battery().temperatureC }.getOrNull() },
        ),
    )

    /**
     * Reads a document the user picked into the next message's context.
     *
     * PDFs and plain text both come through [TextExtract], which is the same
     * reader the file tools use, so an attachment and an `fs_read` of the same
     * file produce the same text.
     */
    suspend fun attachDocument(uri: android.net.Uri): Result<String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                // Keep the grant: a chip that survives a rotation must still be
                // readable when the message is finally sent.
                runCatching {
                    appContext.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                val name = androidx.documentfile.provider.DocumentFile
                    .fromSingleUri(appContext, uri)?.name ?: "attachment"
                val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw java.io.IOException("Could not open $name")
                val extraction = extract.extract(
                    bytes = bytes,
                    name = name,
                    mimeType = appContext.contentResolver.getType(uri),
                )
                if (extraction.text.isBlank()) {
                    throw java.io.IOException("$name has no readable text")
                }
                attach(
                    ContextBlock(
                        label = name,
                        text = extraction.text,
                        source = uri.toString(),
                    ),
                )
                name
            }
        }

    /** Files and pages attached to the next message. */
    val attachments = MutableStateFlow<List<ContextBlock>>(emptyList())

    fun attach(block: ContextBlock) {
        attachments.value = (attachments.value + block).takeLast(4)
    }

    fun clearAttachments() {
        attachments.value = emptyList()
    }

    fun availableBackends(): List<String> = execution.availableBackendNames()

    /** Runs a job through the same coordinator the tools use. */
    suspend fun runLocalJob(kind: dev.localmind.tools.execution.TaskKind, command: List<String>) =
        execution.run(kind, command)

    /** Cancels a running job. Termux owns its own process; the result says so. */
    fun cancelJob(jobId: String): Boolean = execution.cancel(jobId)
}
