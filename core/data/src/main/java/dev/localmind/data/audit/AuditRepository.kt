package dev.localmind.data.audit

import dev.localmind.data.db.AuditDao
import dev.localmind.data.db.AuditEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/**
 * Every tool call lands here: what ran, with which arguments, what the user
 * decided, and a hash of the result. The user can read and export the whole
 * thing, which is the only reason an agent with file access is trustworthy.
 */
class AuditRepository(private val dao: AuditDao) {

    fun observe(limit: Int = 300): Flow<List<AuditEntity>> = dao.observeRecent(limit)

    suspend fun record(
        tool: String,
        args: String,
        result: String,
        decision: String,
        ok: Boolean,
        summary: String,
    ) {
        dao.insert(
            AuditEntity(
                at = System.currentTimeMillis(),
                tool = tool,
                args = args.take(2000),
                resultHash = hash(result),
                decision = decision,
                ok = ok,
                summary = summary.take(500),
            ),
        )
    }

    suspend fun clear() = dao.clear()

    suspend fun exportJson(): String {
        val records = dao.all()
        val array = JsonArray(
            records.map { record ->
                buildJsonObject {
                    put("at", record.at)
                    put("tool", record.tool)
                    put("args", record.args)
                    put("resultHash", record.resultHash)
                    put("decision", record.decision)
                    put("ok", record.ok)
                    put("summary", record.summary)
                }
            },
        )
        val document = buildJsonObject {
            put("exportedAt", System.currentTimeMillis())
            put("count", records.size)
            put("records", array)
        }
        return Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), document)
    }

    private fun hash(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
}
