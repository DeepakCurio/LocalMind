package dev.localmind.inference

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The model lifecycle, driven deterministically with a fake engine and a fake
 * file source. No device, no native library, no real 1.2 GB file.
 *
 * Every test here corresponds to a way the shipped app got the lifecycle wrong:
 * a download that loaded the model by itself, two screens loading it at once,
 * a repeated Load that unloaded and reloaded, and `activeModelFile` being read
 * as proof that native inference was ready.
 */
class ModelRuntimeTest {

    // ------------------------------------------------------------ fakes

    private class FakeEngine(
        var available: Boolean = true,
        private val failWith: Throwable? = null,
        private val loadDelayMs: Long = 0,
    ) : InferenceEngine {
        override var isLoaded: Boolean = false
            private set
        var loadCalls = 0
            private set
        var unloadCalls = 0
            private set
        var lastPath: String? = null
            private set

        override val engineState: StateFlow<EngineState> = MutableStateFlow(EngineState())

        override suspend fun load(modelPath: String, ctx: Int, gpuLayers: Int) {
            loadCalls++
            lastPath = modelPath
            if (loadDelayMs > 0) delay(loadDelayMs)
            failWith?.let { throw it }
            isLoaded = true
        }

        override fun chat(
            messages: List<ChatMessage>,
            tools: List<ToolSpec>,
            params: SamplingParams,
        ): Flow<Chunk> = emptyFlow()

        override fun stop() = Unit

        override suspend fun unload() {
            unloadCalls++
            isLoaded = false
        }

        override fun stats(): Stats = Stats()
        override fun countTokens(text: String): Int = 0
        override fun describe(): String = "fake"
    }

    private class FakeFile(
        val exists: Boolean = true,
        val sizeBytes: Long = 1_280_835_840L,
        val manifest: ModelManifest.Manifest? = ggufManifest(),
        val digest: DigestStatus = DigestStatus.VERIFIED,
        val recordedSha256: String? = "aaf42c8b",
        val expectedArchitecture: String? = "qwen35",
    )

    private class FakeFiles(private val files: MutableMap<String, FakeFile> = mutableMapOf()) : ModelFileSource {
        fun put(fileName: String, file: FakeFile) {
            files[fileName] = file
        }

        fun remove(fileName: String) {
            files.remove(fileName)
        }

        private fun get(fileName: String) = files[fileName]

        override fun absolutePath(fileName: String) = "/data/user/0/dev.localmind.debug/files/models/$fileName"
        override fun exists(fileName: String) = get(fileName)?.exists == true
        override fun sizeBytes(fileName: String) = get(fileName)?.sizeBytes ?: 0L
        override fun manifest(fileName: String) = get(fileName)?.manifest
        override fun digestStatus(fileName: String) = get(fileName)?.digest ?: DigestStatus.UNVERIFIED
        override fun recordedSha256(fileName: String) = get(fileName)?.recordedSha256
        override fun expectedArchitecture(fileName: String) = get(fileName)?.expectedArchitecture
    }

    private val fileName = "Qwen3.5-2B-Q4_K_M.gguf"

    private fun runtime(
        engine: FakeEngine = FakeEngine(),
        files: FakeFiles = FakeFiles().apply { put(fileName, FakeFile()) },
        ramMb: Long = 3000,
        backend: () -> Boolean = { true },
        blockers: suspend (String, ModelManifest.Manifest?) -> List<String> = { _, _ -> emptyList() },
        onLoaded: (String) -> Unit = {},
        onUnloaded: () -> Unit = {},
    ) = ModelRuntime(
        engine = engine,
        files = files,
        availableRamMb = { ramMb },
        backendAvailable = backend,
        blockers = blockers,
        onLoaded = onLoaded,
        onUnloaded = onUnloaded,
        now = { tick += 5; tick },
    )

    private var tick = 0L

    // ------------------------------------------------------------ tests

    @Test
    fun `a finished download is installed, not loaded`() {
        val engine = FakeEngine()
        val subject = runtime(engine = engine)

        subject.onDownloadStarted(fileName)
        assertEquals(ModelState.DOWNLOADING, subject.state.value.state)

        subject.onDownloadVerifying(fileName)
        assertEquals(ModelState.VERIFYING, subject.state.value.state)

        subject.onDownloadFinished(fileName, succeeded = true)

        assertEquals(ModelState.INSTALLED, subject.state.value.state)
        assertEquals("a download must never load the model", 0, engine.loadCalls)
        assertFalse(subject.state.value.isLoaded)
    }

    @Test
    fun `download completion then Load loads exactly once`() = runBlocking {
        val engine = FakeEngine()
        val loadedFiles = mutableListOf<String>()
        val subject = runtime(engine = engine, onLoaded = { loadedFiles += it })

        subject.onDownloadFinished(fileName, succeeded = true)
        val result = subject.load(fileName, 2048, 0)

        assertEquals(LoadResult.Loaded, result)
        assertEquals(ModelState.LOADED, subject.state.value.state)
        assertEquals(1, engine.loadCalls)
        assertEquals(listOf(fileName), loadedFiles)
    }

    @Test
    fun `two simultaneous Load requests load the model once`() = runBlocking {
        val engine = FakeEngine(loadDelayMs = 60)
        val subject = runtime(engine = engine)

        val first = async { subject.load(fileName, 2048, 0) }
        val second = async { subject.load(fileName, 2048, 0) }
        val results = listOf(first.await(), second.await())

        assertEquals("only one load may reach the engine", 1, engine.loadCalls)
        assertEquals(1, results.count { it == LoadResult.Loaded })
        assertEquals(1, results.count { it == LoadResult.AlreadyLoaded })
        assertEquals(ModelState.LOADED, subject.state.value.state)
    }

    @Test
    fun `repeated Load on an already loaded model does not unload and reload`() = runBlocking {
        val engine = FakeEngine()
        val subject = runtime(engine = engine)

        assertEquals(LoadResult.Loaded, subject.load(fileName, 2048, 0))
        assertEquals(LoadResult.AlreadyLoaded, subject.load(fileName, 2048, 0))
        assertEquals(LoadResult.AlreadyLoaded, subject.load(fileName, 2048, 0))

        assertEquals(1, engine.loadCalls)
        assertEquals("an already loaded model must not be unloaded", 0, engine.unloadCalls)
    }

    @Test
    fun `changing the context size reloads the model`() = runBlocking {
        val engine = FakeEngine()
        val subject = runtime(engine = engine)

        assertEquals(LoadResult.Loaded, subject.load(fileName, 2048, 0))
        assertEquals(LoadResult.Loaded, subject.load(fileName, 4096, 0))
        assertEquals(2, engine.loadCalls)
        assertEquals(4096, subject.state.value.contextSize)
    }

    @Test
    fun `a native load failure is reported with diagnostics and never throws`() = runBlocking {
        val engine = FakeEngine(failWith = IllegalStateException("llama_model_load: tensor mismatch"))
        val subject = runtime(engine = engine)

        val result = subject.load(fileName, 2048, 0)

        assertTrue(result is LoadResult.Failed)
        val failure = result as LoadResult.Failed
        assertTrue(failure.reason.contains("tensor mismatch"))
        assertEquals(ModelState.LOAD_FAILED, subject.state.value.state)
        val diagnostics = subject.state.value.diagnostics
        assertNotNull(diagnostics)
        assertTrue(diagnostics!!.report().contains("tensor mismatch"))
        assertEquals(320L, diagnostics.tensorCount)
        assertEquals("qwen35", diagnostics.architecture)
        assertTrue("a load that ran must report its duration", diagnostics.durationMs > 0)
        assertTrue(diagnostics.backendAvailable)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `a missing file is NOT_INSTALLED, not a generic load failure`() = runBlocking {
        val files = FakeFiles().apply { put(fileName, FakeFile(exists = false)) }
        val subject = runtime(files = files)

        val result = subject.load(fileName, 2048, 0)

        assertTrue(result is LoadResult.Failed)
        assertEquals(ModelState.NOT_INSTALLED, subject.state.value.state)
        assertTrue((result as LoadResult.Failed).reason.contains("not installed"))
    }

    @Test
    fun `a corrupted file is refused before the engine is touched`() = runBlocking {
        val engine = FakeEngine()
        val files = FakeFiles().apply { put(fileName, FakeFile(manifest = null)) }
        val subject = runtime(engine = engine, files = files)

        val result = subject.load(fileName, 2048, 0)

        assertTrue(result is LoadResult.Failed)
        assertEquals(ModelState.LOAD_FAILED, subject.state.value.state)
        assertTrue((result as LoadResult.Failed).reason.contains("not a readable GGUF"))
        assertEquals(0, engine.loadCalls)
    }

    @Test
    fun `a digest mismatch is refused before the engine is touched`() = runBlocking {
        val engine = FakeEngine()
        val files = FakeFiles().apply { put(fileName, FakeFile(digest = DigestStatus.MISMATCH)) }
        val subject = runtime(engine = engine, files = files)

        val result = subject.load(fileName, 2048, 0)

        assertTrue(result is LoadResult.Failed)
        assertTrue((result as LoadResult.Failed).reason.contains("does not match the catalog"))
        assertEquals(0, engine.loadCalls)
    }

    @Test
    fun `a wrong architecture is refused`() = runBlocking {
        val engine = FakeEngine()
        val files = FakeFiles().apply { put(fileName, FakeFile(expectedArchitecture = "qwen3")) }
        val subject = runtime(engine = engine, files = files)

        val result = subject.load(fileName, 2048, 0)

        assertTrue(result is LoadResult.Failed)
        assertTrue((result as LoadResult.Failed).reason.contains("qwen3"))
        assertEquals(0, engine.loadCalls)
    }

    @Test
    fun `a missing chat template is refused`() = runBlocking {
        val engine = FakeEngine()
        val templateLess = FakeFile(
            manifest = ggufManifest().copy(hasChatTemplate = false, chatTemplate = null),
        )
        val files = FakeFiles().apply { put(fileName, templateLess) }
        val subject = runtime(engine = engine, files = files)

        val result = subject.load(fileName, 2048, 0)

        assertTrue(result is LoadResult.Failed)
        assertTrue((result as LoadResult.Failed).reason.contains("chat template"))
        assertEquals(0, engine.loadCalls)
    }

    @Test
    fun `a build without the native engine refuses to load`() = runBlocking {
        val engine = FakeEngine()
        val subject = runtime(engine = engine, backend = { false })

        val result = subject.load(fileName, 2048, 0)

        assertTrue(result is LoadResult.Failed)
        assertTrue((result as LoadResult.Failed).reason.contains("no native engine"))
        assertEquals(0, engine.loadCalls)
        assertEquals(false, subject.state.value.diagnostics?.backendAvailable)
    }

    @Test
    fun `not enough memory refuses the load without starting it`() = runBlocking {
        val engine = FakeEngine()
        val subject = runtime(
            engine = engine,
            ramMb = 400,
            blockers = { _, _ -> listOf("Not enough free memory: estimated peak 2100 MB, free 400 MB") },
        )

        val result = subject.load(fileName, 2048, 0)

        assertTrue(result is LoadResult.Failed)
        assertTrue((result as LoadResult.Failed).reason.contains("Not enough free memory"))
        assertEquals(0, engine.loadCalls)
        assertEquals(400L, subject.state.value.diagnostics?.availableRamMb)
    }

    @Test
    fun `deleting the loaded model unloads it first`() = runBlocking {
        val engine = FakeEngine()
        val files = FakeFiles().apply { put(fileName, FakeFile()) }
        val subject = runtime(engine = engine, files = files)

        subject.load(fileName, 2048, 0)
        files.remove(fileName)
        subject.onDeleted(fileName)

        assertEquals(ModelState.DELETED, subject.state.value.state)
        assertEquals(1, engine.unloadCalls)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `deleting another model leaves the loaded one alone`() = runBlocking {
        val engine = FakeEngine()
        val other = "Qwen3.5-4B-Q4_K_M.gguf"
        val files = FakeFiles().apply {
            put(fileName, FakeFile())
            put(other, FakeFile())
        }
        val subject = runtime(engine = engine, files = files)

        subject.load(fileName, 2048, 0)
        subject.onDeleted(other)

        assertEquals(0, engine.unloadCalls)
        assertTrue(engine.isLoaded)
        assertEquals(fileName, subject.state.value.fileName)
    }

    @Test
    fun `switching models unloads the first one`() = runBlocking {
        val engine = FakeEngine()
        val other = "Qwen3.5-4B-Q4_K_M.gguf"
        val files = FakeFiles().apply {
            put(fileName, FakeFile())
            put(other, FakeFile())
        }
        val subject = runtime(engine = engine, files = files)

        assertEquals(LoadResult.Loaded, subject.load(fileName, 2048, 0))
        assertEquals(LoadResult.Loaded, subject.load(other, 2048, 0))

        assertEquals(2, engine.loadCalls)
        assertEquals(other, subject.state.value.fileName)
        assertTrue(engine.lastPath!!.endsWith(other))
    }

    @Test
    fun `unload returns to INSTALLED and keeps the file`() = runBlocking {
        val engine = FakeEngine()
        val unloaded = mutableListOf<Unit>()
        val subject = runtime(engine = engine, onUnloaded = { unloaded += Unit })

        subject.load(fileName, 2048, 0)
        val settled = subject.unload()

        assertEquals(ModelState.INSTALLED, settled.state)
        assertEquals(fileName, settled.fileName)
        assertEquals(1, unloaded.size)
        assertFalse(engine.isLoaded)
    }

    @Test
    fun `unload when nothing is loaded is safe`() = runBlocking {
        val engine = FakeEngine()
        val subject = runtime(engine = engine)

        val settled = subject.unload()

        assertEquals(ModelState.NOT_INSTALLED, settled.state)
        assertEquals(0, engine.unloadCalls)
    }

    // ------------------------------------------------------- reconciliation

    @Test
    fun `a restart detects the installed model without loading or downloading`() {
        val engine = FakeEngine()
        val subject = runtime(engine = engine)

        subject.reconcile(fileName)

        assertEquals(ModelState.INSTALLED, subject.state.value.state)
        assertEquals(fileName, subject.state.value.fileName)
        assertEquals("nothing may be loaded by reconciliation", 0, engine.loadCalls)
    }

    @Test
    fun `a restart after a successful load reports INSTALLED, not LOADED`() = runBlocking {
        val files = FakeFiles().apply { put(fileName, FakeFile()) }
        val first = runtime(files = files)
        first.load(fileName, 2048, 0)
        assertEquals(ModelState.LOADED, first.state.value.state)

        // A new process: same disk, new runtime, nothing in memory.
        val second = runtime(files = files)
        second.reconcile(fileName)

        assertEquals(ModelState.INSTALLED, second.state.value.state)
        assertFalse(second.state.value.isLoaded)
    }

    @Test
    fun `a setting pointing at a missing file is reported, not silently ignored`() {
        val files = FakeFiles().apply { put(fileName, FakeFile(exists = false)) }
        val subject = runtime(files = files)

        subject.reconcile(fileName)

        assertEquals(ModelState.NOT_INSTALLED, subject.state.value.state)
        assertTrue(subject.state.value.message!!.contains("no longer on disk"))
    }

    @Test
    fun `reconcile with no saved model reports NOT_INSTALLED`() {
        val subject = runtime()
        subject.reconcile(null)
        assertEquals(ModelState.NOT_INSTALLED, subject.state.value.state)
        assertNull(subject.state.value.fileName)
    }

    @Test
    fun `a failure replaces the previous success message`() = runBlocking {
        val engine = FakeEngine()
        val subject = runtime(engine = engine)

        subject.load(fileName, 2048, 0)
        assertEquals("$fileName loaded", subject.state.value.message)

        val files = FakeFiles().apply { put(fileName, FakeFile(exists = false)) }
        val failing = runtime(engine = FakeEngine(), files = files)
        failing.load(fileName, 2048, 0)

        assertEquals(ModelState.NOT_INSTALLED, failing.state.value.state)
        assertTrue(failing.state.value.message!!.contains("not installed"))
    }

    @Test
    fun `a transfer during a loaded model does not erase the loaded state`() = runBlocking {
        val engine = FakeEngine()
        val other = "Qwen3.5-4B-Q4_K_M.gguf"
        val subject = runtime(engine = engine)

        subject.load(fileName, 2048, 0)
        subject.onDownloadStarted(other)

        assertEquals(ModelState.LOADED, subject.state.value.state)
        assertEquals(other, subject.state.value.transferFile)
        assertEquals(ModelState.DOWNLOADING, subject.state.value.transferState)
        assertTrue(subject.state.value.isTransferring)

        subject.onDownloadFinished(other, succeeded = true)
        assertEquals("the loaded model must survive a download finishing", ModelState.LOADED, subject.state.value.state)
        assertNull(subject.state.value.transferState)
        assertEquals(1, engine.loadCalls)
    }

}

/** A GGUF header shaped like the real Qwen3.5-2B file. */
private fun ggufManifest(architecture: String = "qwen35") = ModelManifest.Manifest(
    version = 3,
    tensorCount = 320,
    metadataCount = 46,
    architecture = architecture,
    name = "Qwen3.5-2B",
    blockCount = 24,
    contextLength = 262144,
    embeddingLength = 2048,
    headCount = 8,
    headCountKv = 2,
    keyLength = null,
    valueLength = null,
    hasChatTemplate = true,
    chatTemplate = "{{ messages }}",
)
