package dev.localmind

import android.content.Context
import dev.localmind.agent.AgentLoop
import dev.localmind.agent.ContextAssembler
import dev.localmind.agent.PolicyGate
import dev.localmind.agent.ToolRegistry
import dev.localmind.data.audit.AuditRepository
import dev.localmind.data.db.LocalMindDatabase
import dev.localmind.data.device.DeviceProbe
import dev.localmind.data.files.FileStore
import dev.localmind.data.files.TrashStore
import dev.localmind.data.files.UndoStore
import dev.localmind.data.memory.MemoryRepository
import dev.localmind.data.model.ModelStore
import dev.localmind.data.settings.SettingsRepository
import dev.localmind.inference.LlamaEngine
import dev.localmind.platform.AndroidSharer
import dev.localmind.platform.WebViewCapturer
import dev.localmind.tools.CodeApplyTool
import dev.localmind.tools.CodeRunTool
import dev.localmind.tools.FsDeleteTool
import dev.localmind.tools.FsListTool
import dev.localmind.tools.FsReadTool
import dev.localmind.tools.FsSearchTool
import dev.localmind.tools.FsShareTool
import dev.localmind.tools.FsWriteTool
import dev.localmind.tools.MemoryRecallTool
import dev.localmind.tools.MemorySaveTool
import dev.localmind.tools.TextExtract
import dev.localmind.tools.WebOpenTool
import dev.localmind.tools.WebScreenshotTool
import dev.localmind.tools.WebSearchTool
import dev.localmind.tools.buildHttpClient
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Manual dependency graph. One file, no annotation processor, nothing to
 * learn: the app is small enough that Hilt would be more machinery than the
 * thing it wires.
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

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
    val probe = DeviceProbe(appContext)

    val engine = LlamaEngine()

    private val extract = TextExtract(appContext)
    private val http = buildHttpClient()
    private val sharer = AndroidSharer(appContext, files)
    private val capturer = WebViewCapturer(appContext)

    val registry = ToolRegistry(
        listOf(
            FsListTool(files),
            FsReadTool(files, extract),
            FsWriteTool(files, undo, settings),
            FsDeleteTool(files, trash),
            FsShareTool(files, sharer),
            FsSearchTool(files),
            WebSearchTool(http, settings),
            WebOpenTool(http, settings),
            WebScreenshotTool(settings, capturer),
            CodeApplyTool(files, undo),
            CodeRunTool(appContext),
            MemorySaveTool(memory),
            MemoryRecallTool(memory),
        ),
    )

    private val gate = PolicyGate(registry)
    private val assembler = ContextAssembler(engine, budget = 4096)

    val agentLoop = AgentLoop(engine, registry, gate, assembler, audit)

    /** Files and pages the user attached to the next message. */
    val attachments = MutableStateFlow<List<dev.localmind.agent.ContextBlock>>(emptyList())

    fun attach(block: dev.localmind.agent.ContextBlock) {
        attachments.value = (attachments.value + block).takeLast(4)
    }

    fun clearAttachments() {
        attachments.value = emptyList()
    }
}
