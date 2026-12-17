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
import dev.localmind.data.model.ModelStore
import dev.localmind.data.settings.SettingsRepository
import dev.localmind.inference.LlamaEngine
import dev.localmind.platform.AndroidSharer
import dev.localmind.platform.WebViewController
import dev.localmind.tools.ApprovalContext
import dev.localmind.tools.ApprovalTokenStore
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
            MemorySaveTool(memory),
            MemoryRecallTool(memory),
        ),
    )

    // --- agent ------------------------------------------------------------
    val gate = PolicyGate(approvalTokens)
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
    )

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
