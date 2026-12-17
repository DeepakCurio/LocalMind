package dev.localmind.data.files

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
data class TrashItem(
    val id: String,
    val name: String,
    val originalPath: String,
    val deletedAt: Long,
    val sizeBytes: Long,
)

/**
 * Delete never destroys anything. The bytes are copied here first, the record
 * keeps the original path, and anything older than 30 days is purged on app
 * start. "Undo" is therefore a real restore, not a best-effort guess.
 */
class TrashStore(private val context: Context) {

    private val root = File(context.filesDir, "trash").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun put(name: String, originalPath: String, bytes: ByteArray): TrashItem {
        val id = UUID.randomUUID().toString()
        val dir = File(root, id).apply { mkdirs() }
        File(dir, "payload").writeBytes(bytes)
        val item = TrashItem(
            id = id,
            name = name,
            originalPath = originalPath,
            deletedAt = System.currentTimeMillis(),
            sizeBytes = bytes.size.toLong(),
        )
        File(dir, "meta.json").writeText(json.encodeToString(TrashItem.serializer(), item))
        return item
    }

    fun list(): List<TrashItem> =
        root.listFiles()
            ?.mapNotNull { dir ->
                runCatching {
                    json.decodeFromString(TrashItem.serializer(), File(dir, "meta.json").readText())
                }.getOrNull()
            }
            ?.sortedByDescending { it.deletedAt }
            ?: emptyList()

    fun payload(id: String): ByteArray? = File(File(root, id), "payload").takeIf { it.isFile }?.readBytes()

    fun forget(id: String): Boolean = File(root, id).deleteRecursively()

    /** Drops items older than [days]. Called from the app on start. */
    fun purgeOlderThan(days: Int = 30): Int {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days.toLong())
        var purged = 0
        for (item in list()) {
            if (item.deletedAt < cutoff) {
                if (forget(item.id)) purged++
            }
        }
        return purged
    }

    fun totalBytes(): Long = list().sumOf { it.sizeBytes }

    fun empty() {
        root.deleteRecursively()
        root.mkdirs()
    }
}
