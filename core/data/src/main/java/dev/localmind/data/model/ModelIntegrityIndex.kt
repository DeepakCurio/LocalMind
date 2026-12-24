package dev.localmind.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * What we know about each installed file, on disk.
 *
 * The audit's point: `installed()` reported a null checksum, so an installed
 * model always looked "unverified" and nothing could compare it with the
 * catalog later. The digest is computed once at install and kept here, so the
 * integrity state survives a restart.
 */
@Serializable
data class IntegrityRecord(
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    /** True when the digest matched a digest recorded in the catalog. */
    val matchedCatalog: Boolean,
    val checkedAt: Long,
)

class ModelIntegrityIndex(private val root: File) {

    private val file = File(root, "index.json")
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private var cache: MutableMap<String, IntegrityRecord>? = null

    private fun load(): MutableMap<String, IntegrityRecord> {
        cache?.let { return it }
        val map = mutableMapOf<String, IntegrityRecord>()
        if (file.isFile) {
            runCatching {
                val list = json.decodeFromString(
                    kotlinx.serialization.builtins.ListSerializer(IntegrityRecord.serializer()),
                    file.readText(),
                )
                for (record in list) map[record.fileName] = record
            }
        }
        cache = map
        return map
    }

    private fun persist(map: Map<String, IntegrityRecord>) {
        runCatching {
            root.mkdirs()
            val text = json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(IntegrityRecord.serializer()),
                map.values.toList(),
            )
            // Write beside the target, then rename: a crash must not leave a
            // half-written index that reads as "no digests recorded".
            val temp = File(root, "index.json.tmp")
            temp.writeText(text)
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    @Synchronized
    fun record(record: IntegrityRecord) {
        val map = load()
        map[record.fileName] = record
        persist(map)
    }

    @Synchronized
    fun get(fileName: String): IntegrityRecord? = load()[fileName]

    @Synchronized
    fun remove(fileName: String) {
        val map = load()
        map.remove(fileName)
        persist(map)
    }

    @Synchronized
    fun clear() {
        cache = mutableMapOf()
        persist(emptyMap())
    }
}
