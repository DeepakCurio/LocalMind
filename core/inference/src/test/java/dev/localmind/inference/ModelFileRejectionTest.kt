package dev.localmind.inference

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Files that are not models. Every one of these has reached a downloader at some
 * point: an HTML error page with status 200, a JSON error body, a truncated
 * GGUF, and a file with the right magic but no metadata.
 */
class ModelFileRejectionTest {

    private fun temp(content: ByteArray): File =
        File.createTempFile("lm-test", ".gguf").apply { writeBytes(content) }

    @Test
    fun `an html error page is rejected`() {
        val file = temp("<!DOCTYPE html><html><body>404</body></html>".toByteArray())
        val result = ModelManifest.read(file)
        assertTrue("expected Invalid, got $result", result is ModelManifest.Result.Invalid)
        file.delete()
    }

    @Test
    fun `a json error body is rejected`() {
        val file = temp("""{"error":"repository not found"}""".toByteArray())
        assertTrue(ModelManifest.read(file) is ModelManifest.Result.Invalid)
        file.delete()
    }

    @Test
    fun `an empty file is rejected`() {
        val file = temp(ByteArray(0))
        assertTrue(ModelManifest.read(file) is ModelManifest.Result.Invalid)
        file.delete()
    }

    @Test
    fun `a truncated header is rejected`() {
        // GGUF magic, then nothing.
        val file = temp(byteArrayOf(0x47, 0x47, 0x55, 0x46))
        assertTrue(ModelManifest.read(file) is ModelManifest.Result.Invalid)
        file.delete()
    }

    @Test
    fun `magic without metadata is rejected`() {
        val bytes = java.nio.ByteBuffer.allocate(24).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.put(byteArrayOf(0x47, 0x47, 0x55, 0x46)) // GGUF
        bytes.putInt(3)                                 // version
        bytes.putLong(0)                                // tensor count
        bytes.putLong(0)                                // metadata count
        val file = temp(bytes.array())
        // Parses as a header, but there is no architecture and no template, so it
        // must not be treated as a usable model.
        val result = ModelManifest.read(file)
        val usable = (result as? ModelManifest.Result.Valid)?.manifest
        assertTrue(
            "expected invalid or an unusable manifest",
            result is ModelManifest.Result.Invalid || usable?.hasChatTemplate == false,
        )
        file.delete()
    }
}
