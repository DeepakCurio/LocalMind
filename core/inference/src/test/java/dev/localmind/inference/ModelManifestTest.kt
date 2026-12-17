package dev.localmind.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class ModelManifestTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** Builds a minimal but structurally valid GGUF header. */
    private fun gguf(
        magic: Int = 0x46554747,
        version: Int = 3,
        kv: List<Pair<String, Any>> = listOf(
            "general.architecture" to "qwen3",
            "general.name" to "test-model",
            "qwen3.block_count" to 24,
            "qwen3.context_length" to 32768,
            "qwen3.embedding_length" to 2048,
            "qwen3.attention.head_count" to 16,
            "qwen3.attention.head_count_kv" to 2,
            "tokenizer.chat_template" to "{{ messages }}",
        ),
        padding: Int = 2048,
    ): File {
        val out = ByteArrayOutputStream()
        out.write(le32(magic))
        out.write(le32(version))
        out.write(le64(1))            // tensor count
        out.write(le64(kv.size.toLong())) // metadata count
        for ((key, value) in kv) {
            out.write(string(key))
            when (value) {
                is String -> {
                    out.write(le32(8))
                    out.write(string(value))
                }
                is Int -> {
                    out.write(le32(4))
                    out.write(le32(value))
                }
                else -> error("unsupported test value")
            }
        }
        out.write(ByteArray(padding))
        val file = folder.newFile("model.gguf")
        file.writeBytes(out.toByteArray())
        return file
    }

    private fun le32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte(),
    )

    private fun le64(value: Long): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte(),
        ((value shr 32) and 0xFF).toByte(),
        ((value shr 40) and 0xFF).toByte(),
        ((value shr 48) and 0xFF).toByte(),
        ((value shr 56) and 0xFF).toByte(),
    )

    private fun string(value: String): ByteArray {
        val bytes = value.toByteArray()
        return le64(bytes.size.toLong()) + bytes
    }

    @Test
    fun `a valid header is parsed`() {
        val result = ModelManifest.read(gguf())
        assertTrue(result is ModelManifest.Result.Valid)
        val manifest = (result as ModelManifest.Result.Valid).manifest
        assertEquals("qwen3", manifest.architecture)
        assertEquals(24, manifest.blockCount)
        assertEquals(2, manifest.headCountKv)
        assertTrue(manifest.hasChatTemplate)
    }

    @Test
    fun `a wrong magic is rejected`() {
        val result = ModelManifest.read(gguf(magic = 0x12345678))
        assertTrue(result is ModelManifest.Result.Invalid)
    }

    @Test
    fun `an unsupported version is rejected`() {
        val result = ModelManifest.read(gguf(version = 99))
        assertTrue(result is ModelManifest.Result.Invalid)
    }

    @Test
    fun `a truncated file is rejected rather than crashing`() {
        val file = folder.newFile("short.gguf")
        file.writeBytes(byteArrayOf(0x47, 0x47, 0x55, 0x46))
        assertTrue(ModelManifest.read(file) is ModelManifest.Result.Invalid)
    }

    @Test
    fun `kv cache estimate scales with context`() {
        val manifest = (ModelManifest.read(gguf()) as ModelManifest.Result.Valid).manifest
        val at2k = manifest.kvCacheBytes(2048)
        val at4k = manifest.kvCacheBytes(4096)
        assertTrue(at2k > 0)
        assertTrue(at4k > at2k)
    }

    @Test
    fun `sha256 is stable and correct for a known input`() {
        val file = folder.newFile("known.txt")
        file.writeText("hello\n")
        assertEquals(
            "5891b5b522d5df086d0ff0b110fbd9d21bb4fc7163af34d08286a2e846f6be03",
            ModelManifest.sha256(file),
        )
    }
}
