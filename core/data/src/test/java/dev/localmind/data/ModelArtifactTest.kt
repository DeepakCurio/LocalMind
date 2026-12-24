package dev.localmind.data

import dev.localmind.data.model.ModelCatalog
import dev.localmind.inference.ModelManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Checks the shipped catalog entry against the actual downloaded artifact.
 *
 * This is the test that turns "the catalog says so" into evidence. It needs the
 * real file, which is 1.2 GB and is therefore never committed: point
 * `localmind.modelFile` at a downloaded copy and the test verifies the size,
 * the SHA-256, the `general.architecture` and the presence of a chat template
 * against [ModelCatalog.primary]. Without that property it skips, so CI stays
 * green and nobody mistakes a skip for a pass.
 *
 *   ./gradlew :core:data:testDebugUnitTest --tests '*ModelArtifactTest*' \
 *     -Dlocalmind.modelFile=/path/to/Qwen3.5-2B-Q4_K_M.gguf
 */
class ModelArtifactTest {

    private val path: String? = System.getProperty("localmind.modelFile")

    private fun artifact(): File {
        assumeTrue("set -Dlocalmind.modelFile=<path to the .gguf> to run this", !path.isNullOrBlank())
        val file = File(path!!)
        assumeTrue("no file at $path", file.isFile)
        return file
    }

    @Test
    fun `the downloaded artifact matches the pinned byte count`() {
        val file = artifact()
        val entry = ModelCatalog.primary
        assertEquals(
            "size of ${entry.fileName} at revision ${entry.revision}",
            entry.sizeBytes,
            file.length(),
        )
    }

    @Test
    fun `the downloaded artifact matches the pinned sha256`() {
        val file = artifact()
        val entry = ModelCatalog.primary
        val digest = ModelManifest.sha256(file)
        assertEquals("sha256 of ${entry.fileName}", entry.sha256, digest)
    }

    @Test
    fun `the artifact parses as the architecture the catalog claims`() {
        val file = artifact()
        val entry = ModelCatalog.primary
        val manifest = when (val read = ModelManifest.read(file)) {
            is ModelManifest.Result.Valid -> read.manifest
            is ModelManifest.Result.Invalid -> throw AssertionError("not a usable GGUF: ${read.reason}")
        }
        assertEquals(entry.architecture, manifest.architecture)
        assertTrue("the GGUF carries a chat template", manifest.hasChatTemplate)
        assertTrue("the GGUF declares layers", (manifest.blockCount ?: 0) > 0)
        assertTrue("the GGUF declares tensors", manifest.tensorCount > 0)
        assertTrue("a chat template the agent can use", (manifest.chatTemplate?.length ?: 0) > 100)
    }
}
