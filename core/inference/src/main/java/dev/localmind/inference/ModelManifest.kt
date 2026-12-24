package dev.localmind.inference

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Reads the GGUF header, and hashes the file.
 *
 * Download size is not a fit signal and a completed download is not an intact
 * model: a truncated file loads as garbage or not at all. So every model is
 * checked twice — SHA-256 against the catalog, and the GGUF magic/version/
 * architecture against what we expect.
 */
object ModelManifest {

    private const val MAGIC = 0x46554747 // "GGUF" little endian
    private const val MAX_KV = 200_000
    private const val MAX_STRING = 1 shl 20

    data class Manifest(
        val version: Int,
        val tensorCount: Long,
        val metadataCount: Long,
        val architecture: String?,
        val name: String?,
        val blockCount: Int?,
        val contextLength: Int?,
        val embeddingLength: Int?,
        val headCount: Int?,
        val headCountKv: Int?,
        val keyLength: Int?,
        val valueLength: Int?,
        val hasChatTemplate: Boolean,
        val chatTemplate: String?,
    ) {
        val kvElementBytes: Int
            get() = (keyLength ?: valueLength ?: 128) / 8

        /** KV cache bytes at [nCtx], K and V, for every layer, at Q8_0 (~1 byte/element). */
        fun kvCacheBytes(nCtx: Int, bytesPerElement: Double = 1.0625): Long {
            val layers = blockCount ?: return -1
            val kvHeads = headCountKv ?: headCount ?: return -1
            val dim = keyLength ?: 128
            val elements = nCtx.toLong() * layers * kvHeads * dim * 2
            return (elements * bytesPerElement).toLong()
        }
    }

    sealed interface Result {
        data class Valid(val manifest: Manifest) : Result
        data class Invalid(val reason: String) : Result
    }

    fun read(file: File): Result {
        if (!file.isFile) return Result.Invalid("File not found")
        if (file.length() < 32) return Result.Invalid("File is too small to be a GGUF")

        return try {
            file.inputStream().buffered(1 shl 16).use { input -> parse(input, file.length()) }
        } catch (e: Exception) {
            Result.Invalid("Could not read the GGUF header: ${e.message}")
        }
    }

    private fun parse(input: InputStream, fileLength: Long): Result {
        val magic = readUInt32(input)
        if (magic != MAGIC) {
            return Result.Invalid(
                "Not a GGUF file (magic 0x${magic.toString(16)}). A .gguf extension is not enough.",
            )
        }
        val version = readUInt32(input)
        if (version !in 2..3) return Result.Invalid("Unsupported GGUF version $version")

        val tensorCount = readUInt64(input)
        val metadataCount = readUInt64(input)
        if (metadataCount > MAX_KV) return Result.Invalid("Header claims $metadataCount metadata entries")
        if (tensorCount <= 0) return Result.Invalid("File contains no tensors")

        val meta = mutableMapOf<String, Any?>()
        for (index in 0 until metadataCount) {
            val key = readString(input) ?: return Result.Invalid("Truncated metadata at entry $index")
            val type = readUInt32(input)
            val value = readValue(input, type, 0)
            meta[key] = value
        }

        val arch = meta["general.architecture"] as? String
        val prefix = arch ?: ""
        val manifest = Manifest(
            version = version,
            tensorCount = tensorCount,
            metadataCount = metadataCount,
            architecture = arch,
            name = meta["general.name"] as? String,
            blockCount = intOf(meta["$prefix.block_count"]),
            contextLength = intOf(meta["$prefix.context_length"]),
            embeddingLength = intOf(meta["$prefix.embedding_length"]),
            headCount = intOf(meta["$prefix.attention.head_count"]),
            headCountKv = intOf(meta["$prefix.attention.head_count_kv"]),
            keyLength = intOf(meta["$prefix.attention.key_length"]),
            valueLength = intOf(meta["$prefix.attention.value_length"]),
            hasChatTemplate = meta.containsKey("tokenizer.chat_template"),
            chatTemplate = meta["tokenizer.chat_template"] as? String,
        )

        if (arch == null) return Result.Invalid("GGUF has no general.architecture")
        if (fileLength < 1024) return Result.Invalid("File is implausibly small")
        return Result.Valid(manifest)
    }

    /** Streaming SHA-256. Returns lowercase hex, or null if the file cannot be read. */
    fun sha256(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1 shl 16).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) {
        null
    }

    private fun intOf(value: Any?): Int? = when (value) {
        is Int -> value
        is Long -> value.toInt()
        is Short -> value.toInt()
        else -> null
    }

    private fun readValue(input: InputStream, type: Int, depth: Int): Any? {
        if (depth > 3) return null
        return when (type) {
            0 -> input.read()
            1 -> input.read().toByte()
            2 -> readUInt16(input)
            3 -> readUInt16(input).toShort()
            4 -> readUInt32(input)
            5 -> readUInt32(input)
            6 -> Float.fromBits(readUInt32(input))
            7 -> readUInt32(input) != 0
            8 -> readString(input)
            9 -> {
                val elementType = readUInt32(input)
                val count = readUInt64(input)
                // Nothing we read lives inside an array, and the token table is
                // ~250k entries: materialising it on every header parse was
                // pure garbage. Skip it, but skip exactly, because a half-skipped
                // array desynchronises the rest of the header and the next key
                // read is garbage that still "parses".
                skipArray(input, elementType, count)
                null
            }
            10 -> readUInt64(input)
            11 -> readUInt64(input)
            12 -> java.lang.Double.longBitsToDouble(readUInt64(input))
            else -> null
        }
    }

    private fun readString(input: InputStream): String? {
        val length = readUInt64(input)
        if (length < 0 || length > MAX_STRING) return null
        val bytes = ByteArray(length.toInt())
        var read = 0
        while (read < bytes.size) {
            val n = input.read(bytes, read, bytes.size - read)
            if (n <= 0) return null
            read += n
        }
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * Skips one GGUF array without allocating it.
     *
     * A silent return on EOF, or on an element type we do not know, used to leave
     * the stream mid-array; every later key was then read from the wrong offset.
     * Failing here turns that into "not a usable GGUF", which is what it is.
     */
    private fun skipArray(input: InputStream, elementType: Int, count: Long) {
        if (count < 0) throw java.io.IOException("Array claims $count elements")
        if (elementType == 8) {
            var index = 0L
            while (index < count) {
                val length = readUInt64(input)
                if (length < 0 || length > MAX_STRING) {
                    throw java.io.IOException("Array element $index claims $length bytes")
                }
                skipFully(input, length)
                index++
            }
            return
        }
        val elementSize = when (elementType) {
            0, 1, 7 -> 1
            2, 3 -> 2
            4, 5, 6 -> 4
            10, 11, 12 -> 8
            else -> throw java.io.IOException("Unknown array element type $elementType")
        }
        skipFully(input, count * elementSize)
    }

    private fun skipFully(input: InputStream, count: Long) {
        var remaining = count
        val buffer = ByteArray(8192)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read <= 0) throw java.io.EOFException("Header ended $remaining bytes early")
            remaining -= read
        }
    }

    private fun readUInt16(input: InputStream): Int {
        val b0 = input.read()
        val b1 = input.read()
        if (b0 < 0 || b1 < 0) throw java.io.EOFException()
        return b0 or (b1 shl 8)
    }

    private fun readUInt32(input: InputStream): Int {
        val b0 = input.read()
        val b1 = input.read()
        val b2 = input.read()
        val b3 = input.read()
        if (b0 < 0 || b1 < 0 || b2 < 0 || b3 < 0) throw java.io.EOFException()
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    private fun readUInt64(input: InputStream): Long {
        val low = readUInt32(input).toLong() and 0xFFFFFFFFL
        val high = readUInt32(input).toLong() and 0xFFFFFFFFL
        return (high shl 32) or low
    }
}
