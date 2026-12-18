package dev.localmind.data

import java.io.ByteArrayOutputStream

/**
 * Builds a real, minimal GGUF file for tests.
 *
 * It is a genuine GGUF v3 header — magic, version, tensor and metadata counts,
 * typed key/value pairs, a token array, a chat template, one tensor info entry —
 * followed by padding so the file is a plausible size. [dev.localmind.inference.ModelManifest]
 * parses it with the same code that parses a downloaded model, which is the
 * point: the tests must not be able to pass against a hand-waved header.
 */
object TestGguf {

    private const val TYPE_UINT32 = 4
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9

    fun build(
        architecture: String = "qwen35",
        chatTemplate: String? = "{{ messages }}",
        blockCount: Int = 24,
        contextLength: Int = 262144,
        /** Written before the chat template on purpose: a large array must be skipped exactly. */
        tokenCount: Int = 500,
        padTo: Int = 4096,
    ): ByteArray {
        val out = ByteArrayOutputStream()

        fun u32(value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }

        fun u64(value: Long) {
            u32((value and 0xFFFFFFFFL).toInt())
            u32(((value ushr 32) and 0xFFFFFFFFL).toInt())
        }

        fun str(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            u64(bytes.size.toLong())
            out.write(bytes)
        }

        fun key(name: String) {
            str(name)
        }

        fun kvString(name: String, value: String) {
            key(name)
            u32(TYPE_STRING)
            str(value)
        }

        fun kvUInt32(name: String, value: Int) {
            key(name)
            u32(TYPE_UINT32)
            u32(value)
        }

        fun kvStringArray(name: String, values: List<String>) {
            key(name)
            u32(TYPE_ARRAY)
            u32(TYPE_STRING)
            u64(values.size.toLong())
            values.forEach { str(it) }
        }

        // Eight scalars, the token array, and the chat template when present.
        val metadataCount = 8 + 1 + if (chatTemplate != null) 1 else 0

        // header
        u32(0x46554747) // "GGUF"
        u32(3)          // version
        u64(1)          // tensor count
        u64(metadataCount.toLong())

        kvString("general.architecture", architecture)
        kvString("general.name", "Qwen3.5-2B")
        kvUInt32("general.file_type", 15)
        kvUInt32("$architecture.block_count", blockCount)
        kvUInt32("$architecture.context_length", contextLength)
        kvUInt32("$architecture.embedding_length", 2048)
        kvUInt32("$architecture.attention.head_count", 8)
        kvUInt32("$architecture.attention.head_count_kv", 2)

        // A ~250k-entry token table is what a real Qwen3.5 GGUF carries; the
        // reader must skip it without allocating and without losing its place.
        kvStringArray("tokenizer.ggml.tokens", List(tokenCount) { "token$it" })

        if (chatTemplate != null) {
            kvString("tokenizer.chat_template", chatTemplate)
        }

        // one tensor info entry: name, n_dims, dims, type, offset
        str("output.weight")
        u32(1)
        u64(8)
        u32(0)
        u64(0)

        while (out.size() < padTo) out.write(0)
        // A little tensor payload so the file is not all padding.
        repeat(64) { out.write(it and 0xFF) }

        return out.toByteArray()
    }
}
