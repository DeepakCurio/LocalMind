package dev.localmind.data

import dev.localmind.data.model.DownloadState
import dev.localmind.data.model.Integrity
import dev.localmind.data.model.ModelCatalog
import dev.localmind.data.model.ModelDownloader
import dev.localmind.data.model.ModelEntry
import dev.localmind.data.model.Role
import dev.localmind.data.model.SourceUrlPolicy
import dev.localmind.inference.ModelManifest
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * The download pipeline driven end to end against a real HTTP server.
 *
 * Nothing here is mocked except the disk's free space: the transfer, the
 * redirect handling, the `Range`/`If-Range` resume, the SHA-256 gate, the GGUF
 * header gate and the atomic install all run as they do on the phone.
 *
 * The server is MockWebServer, which speaks HTTP over a real socket. It is a
 * stand-in for Hugging Face's CDN, not for the code under test, so it can
 * produce the failures a real host produces: 404, an HTML page with status 200,
 * an ignored `Range`, a wrong resume offset, a mid-body disconnect.
 */
class ModelDownloadIntegrationTest {

    private lateinit var server: MockWebServer
    private lateinit var modelsDir: File

    /** The artifact under test: a real GGUF header, small enough to inline. */
    private lateinit var gguf: ByteArray

    private var freeSpace: Long = 4L * 1024 * 1024 * 1024

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        modelsDir = File.createTempFile("models", "").let { file ->
            file.delete()
            file.mkdirs()
            file
        }
        gguf = TestGguf.build()
    }

    @After
    fun tearDown() {
        server.shutdown()
        modelsDir.deleteRecursively()
    }

    // ------------------------------------------------------------------ setup

    private fun downloader(): ModelDownloader = ModelDownloader(
        modelsDir = modelsDir,
        freeSpace = { freeSpace },
        // The test server is on loopback, which the real guard blocks by design.
        // The guard itself is covered by DnsGuardTest.
        dnsCheck = { dev.localmind.data.model.DnsGuard.Verdict.Allowed },
        urlPolicy = { url ->
            // The test server is loopback http. Everything else is still judged
            // by the real policy, so a redirect to plain http is refused below.
            if (url.startsWith(server.url("/").toString())) null else SourceUrlPolicy.check(url)
        },
    )

    private fun entry(
        path: String = "/model.gguf",
        fileName: String = "test-model.gguf",
        bytes: ByteArray? = gguf,
        sha256: String? = sha256(bytes ?: gguf),
        architecture: String = "qwen35",
        sizeBytes: Long? = null,
    ) = ModelEntry(
        id = "test-entry",
        label = "Test model",
        fileName = fileName,
        sizeBytes = sizeBytes ?: (bytes?.size?.toLong() ?: 0L),
        quant = "Q4_K_M",
        sourceRepo = "",
        directUrl = server.url(path).toString(),
        sha256 = sha256,
        license = "Apache-2.0",
        architecture = architecture,
        role = Role.EXPERIMENTAL,
        notes = "test",
    )

    private fun collect(entry: ModelEntry, allowUnverified: Boolean = true): List<DownloadState> =
        runBlocking { downloader().download(entry, allowUnverified).toList() }

    private fun respond(body: ByteArray, code: Int = 200, contentType: String = "application/octet-stream") =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", contentType)
            .setBody(Buffer().write(body))

    private fun partialOf(name: String) = File(modelsDir, "$name.part")
    private fun installedOf(name: String) = File(modelsDir, name)

    // ------------------------------------------------------------------ tests

    @Test
    fun `consent is required before a single byte is requested`() {
        server.enqueue(respond(gguf))

        // No pinned digest and the user has not accepted: this is the exact
        // case that used to transfer 1.3 GB and then delete the file.
        val states = collect(entry(sha256 = null), allowUnverified = false)

        val failure = states.last() as DownloadState.Failed
        assertEquals(DownloadState.Category.CONSENT_REQUIRED, failure.category)
        assertTrue(failure.consentRequired)
        assertEquals("no request may be sent before consent", 0, server.requestCount)
        assertFalse(partialOf("test-model.gguf").exists())
    }

    @Test
    fun `a pinned artifact downloads, verifies and installs`() {
        server.enqueue(respond(gguf))
        val pinned = sha256(gguf)

        val states = collect(entry(sha256 = pinned))

        val done = states.last() as DownloadState.Done
        assertTrue("digest matched the pinned value", done.verified)
        assertEquals(pinned, done.sha256)
        assertTrue(done.file.isFile)
        assertEquals(gguf.size.toLong(), done.file.length())
        assertFalse("the .part must be gone", partialOf("test-model.gguf").exists())
        assertArrayEquals(gguf, done.file.readBytes())

        // The header gate ran on the real bytes, and the token array that comes
        // before the chat template did not desynchronise the parse.
        val manifest = (ModelManifest.read(done.file) as ModelManifest.Result.Valid).manifest
        assertEquals("qwen35", manifest.architecture)
        assertTrue("chat template survived the array skip", manifest.hasChatTemplate)
        assertEquals(24, manifest.blockCount)
        assertEquals(262144, manifest.contextLength)

        val stages = states.map { it.stage }
        assertTrue(stages.contains(DownloadState.Stage.VERIFYING_CHECKSUM))
        assertTrue(stages.contains(DownloadState.Stage.VALIDATING_GGUF))
        assertTrue(stages.contains(DownloadState.Stage.INSTALLING))
    }

    @Test
    fun `resume continues from the bytes already on disk`() {
        val head = gguf.size / 2
        partialOf("test-model.gguf").writeBytes(gguf.copyOfRange(0, head))

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.getHeader("Range")
                assertNotNull("a partial file must produce a Range request", range)
                val start = range!!.removePrefix("bytes=").removeSuffix("-").toInt()
                assertEquals(head, start)
                return MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Type", "application/octet-stream")
                    .setHeader("Content-Range", "bytes $start-${gguf.size - 1}/${gguf.size}")
                    .setBody(Buffer().write(gguf, start, gguf.size - start))
            }
        }

        val done = collect(entry(sha256 = sha256(gguf))).last() as DownloadState.Done

        assertTrue(done.verified)
        assertArrayEquals("the resumed file is byte-identical", gguf, done.file.readBytes())
        assertEquals(gguf.size.toLong(), done.file.length())
    }

    @Test
    fun `a host that ignores Range restarts from zero instead of splicing`() {
        partialOf("test-model.gguf").writeBytes(gguf.copyOfRange(0, 500))
        server.enqueue(respond(gguf, code = 200))

        val done = collect(entry(sha256 = sha256(gguf))).last() as DownloadState.Done

        assertEquals(gguf.size.toLong(), done.file.length())
        assertArrayEquals("a 200 must replace the partial, not append to it", gguf, done.file.readBytes())
        assertNotNull(server.takeRequest().getHeader("Range"))
    }

    @Test
    fun `a resume at the wrong offset is refused and the partial is removed`() {
        partialOf("test-model.gguf").writeBytes(gguf.copyOfRange(0, 500))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "application/octet-stream")
                // Server answers with a different start than we asked for.
                .setHeader("Content-Range", "bytes 0-${gguf.size - 1}/${gguf.size}")
                .setBody(Buffer().write(gguf)),
        )

        val failure = collect(entry()).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.HTTP, failure.category)
        assertTrue(failure.message.contains("Resume mismatch"))
        assertFalse(partialOf("test-model.gguf").exists())
        assertFalse(installedOf("test-model.gguf").exists())
    }

    @Test
    fun `a partial response without Content-Range is refused`() {
        partialOf("test-model.gguf").writeBytes(gguf.copyOfRange(0, 500))
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(Buffer().write(gguf, 500, gguf.size - 500)),
        )

        val failure = collect(entry()).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.HTTP, failure.category)
        assertTrue(failure.message.contains("Content-Range"))
        assertFalse(partialOf("test-model.gguf").exists())
    }

    @Test
    fun `an html page with status 200 is not a model`() {
        server.enqueue(respond("<html><body>sign in</body></html>".toByteArray(), contentType = "text/html"))

        val failure = collect(entry(sha256 = null)).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.FORMAT, failure.category)
        assertFalse(failure.retryable)
        assertFalse(partialOf("test-model.gguf").exists())
    }

    @Test
    fun `a 404 says the file moved rather than reporting a network error`() {
        server.enqueue(MockResponse().setResponseCode(404))

        val failure = collect(entry()).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.HTTP, failure.category)
        assertEquals(404, failure.httpStatus)
        assertTrue(failure.message.contains("not at that URL"))
        assertTrue(failure.retryable)
    }

    @Test
    fun `a digest mismatch deletes the file and is not retryable`() {
        server.enqueue(respond(gguf))

        val failure = collect(entry(sha256 = "0".repeat(64))).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.INTEGRITY, failure.category)
        assertFalse(failure.retryable)
        assertFalse(partialOf("test-model.gguf").exists())
        assertFalse(installedOf("test-model.gguf").exists())
    }

    @Test
    fun `a model of the wrong architecture is refused before it is installed`() {
        server.enqueue(respond(gguf))

        // The catalog expects a qwen3 build; the bytes are qwen35.
        val failure = collect(entry(architecture = "qwen3")).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.ARCHITECTURE, failure.category)
        assertTrue(failure.message.contains("qwen35"))
        assertFalse(installedOf("test-model.gguf").exists())
    }

    @Test
    fun `a gguf without a chat template is refused`() {
        val templateLess = TestGguf.build(chatTemplate = null)
        server.enqueue(respond(templateLess))

        val failure = collect(entry(bytes = templateLess)).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.FORMAT, failure.category)
        assertTrue(failure.message.contains("chat template"))
    }

    @Test
    fun `a host serving a different size than the catalog is refused before the transfer`() {
        server.enqueue(respond(gguf))

        // Catalog says the artifact is larger than what this host offers.
        val failure = collect(entry(sizeBytes = gguf.size + 4096L)).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.INTEGRITY, failure.category)
        assertTrue(failure.message.contains("different file") || failure.message.contains("bytes"))
        assertFalse(partialOf("test-model.gguf").exists())
    }

    @Test
    fun `a redirect is followed and the destination is fetched`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "/cdn/model.gguf"),
        )
        server.enqueue(respond(gguf))

        val done = collect(entry(sha256 = sha256(gguf))).last() as DownloadState.Done

        assertTrue(done.verified)
        assertEquals("/model.gguf", server.takeRequest().path)
        assertEquals("/cdn/model.gguf", server.takeRequest().path)
    }

    @Test
    fun `a redirect to plain http is refused instead of followed`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(302)
                .setHeader("Location", "http://127.0.0.1:1/model.gguf"),
        )

        val failure = collect(entry()).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.NETWORK, failure.category)
        assertTrue(failure.message.contains("https"))
        assertEquals("the redirect must not be fetched", 1, server.requestCount)
    }

    @Test
    fun `a redirect chain longer than the limit is refused`() {
        repeat(8) { hop ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "/hop-$hop"),
            )
        }

        val failure = collect(entry()).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.NETWORK, failure.category)
        assertTrue(failure.message.contains("redirects"))
        assertEquals(SourceUrlPolicy.MAX_REDIRECTS + 1, server.requestCount)
    }

    @Test
    fun `no free space is refused before the request is made`() {
        freeSpace = 10L * 1024 * 1024
        server.enqueue(respond(gguf))

        val failure = collect(entry()).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.STORAGE, failure.category)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a transfer that drops mid-body keeps the partial for the next attempt`() {
        val big = TestGguf.build(padTo = 512 * 1024)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(Buffer().write(big))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )

        val failure = collect(entry(bytes = big)).last() as DownloadState.Failed

        assertEquals(DownloadState.Category.NETWORK, failure.category)
        assertTrue(failure.message.contains("Retry to resume"))
        assertTrue("the partial must survive", partialOf("test-model.gguf").exists())
        assertTrue(partialOf("test-model.gguf").length() > 0)
    }

    @Test
    fun `cancel stops the transfer, reports Cancelled and keeps the partial`() {
        val big = TestGguf.build(padTo = 2 * 1024 * 1024)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody(Buffer().write(big))
                .throttleBody(64 * 1024, 100, java.util.concurrent.TimeUnit.MILLISECONDS),
        )

        val downloader = downloader()
        val target = entry(bytes = big, fileName = "cancel-model.gguf")
        val states = runBlocking {
            val seen = mutableListOf<DownloadState>()
            coroutineScope {
                val job = launch {
                    downloader.download(target, true).collect { state ->
                        seen += state
                        if (state is DownloadState.Progress && state.bytes > 0) {
                            downloader.cancel(target.fileName)
                        }
                    }
                }
                job.join()
            }
            seen
        }

        val last = states.last()
        assertTrue("expected Cancelled, got ${states.map { it.stage }}", last is DownloadState.Cancelled)
        assertTrue(partialOf("cancel-model.gguf").exists())
        assertFalse(installedOf("cancel-model.gguf").exists())
    }

    // ---------------------------------------------------------------- helpers

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun assertArrayEquals(expected: ByteArray, actual: ByteArray) =
        assertArrayEquals("byte content differs", expected, actual)

    private fun assertArrayEquals(message: String, expected: ByteArray, actual: ByteArray) =
        assertTrue(message, expected.contentEquals(actual))

    @Test
    fun `the catalog's own digest helper agrees with the real artifact naming`() {
        // Guards the wiring: the catalog is what the downloader is fed, and its
        // pinned entry must survive the same gates the tests above exercise.
        val primary = ModelCatalog.primary
        assertTrue(primary.pinned)
        assertNotNull(primary.revision)
        assertEquals("qwen35", primary.architecture)
        assertEquals(64, primary.sha256!!.length)
        assertNull(SourceUrlPolicy.check(primary.downloadUrl))
        assertTrue(primary.downloadUrl.contains(primary.revision!!))
        assertTrue(primary.downloadUrl.endsWith(primary.fileName + "?download=true"))
        // An installed file whose digest has not been recorded yet is missing
        // evidence, not corrupt: it used to be reported as MISMATCH, which made
        // a perfectly good model look tampered with and refused to load.
        val manifest = ModelManifest.Manifest(
            version = 3,
            tensorCount = 320,
            metadataCount = 46,
            architecture = "qwen35",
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
        val unrecorded = dev.localmind.data.model.InstalledModel(
            file = File(modelsDir, primary.fileName),
            sizeBytes = primary.sizeBytes,
            quant = primary.quant,
            manifest = manifest,
            sha256 = null,
            catalogEntry = primary,
        )
        assertEquals(Integrity.UNVERIFIED, unrecorded.integrity)
    }
}
