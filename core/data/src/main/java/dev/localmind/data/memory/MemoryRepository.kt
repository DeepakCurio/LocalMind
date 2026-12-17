package dev.localmind.data.memory

import dev.localmind.data.db.ChunkDao
import dev.localmind.data.db.ChunkEntity
import dev.localmind.data.db.MemoryDao
import dev.localmind.data.db.MemoryEntity
import kotlinx.coroutines.flow.Flow

/**
 * Long-term facts that survive a conversation: "GST number is X", "the Q3
 * folder is Documents/Q3". Injected into the system prompt as a short list, so
 * the model does not re-ask something the user already told it.
 */
class MemoryRepository(
    private val dao: MemoryDao,
    private val chunkDao: ChunkDao,
) {

    fun observe(): Flow<List<MemoryEntity>> = dao.observeAll()

    suspend fun save(key: String, value: String) {
        dao.put(MemoryEntity(key = key.take(120), value = value.take(4000), updatedAt = System.currentTimeMillis()))
    }

    suspend fun get(key: String): String? = dao.get(key)?.value

    suspend fun recent(limit: Int = 12): List<MemoryEntity> = dao.recent(limit)

    suspend fun delete(key: String) = dao.delete(key)

    suspend fun clear() {
        dao.clear()
        chunkDao.clear()
    }

    // --- document index (BM25) ---------------------------------------------

    /**
     * Splits a document into overlapping chunks and stores them for retrieval.
     *
     * The blueprint suggests reusing the model for embeddings. We use BM25
     * instead: it needs no second forward pass, no extra RAM, and on a 4K
     * context the retrieval quality difference is small for keyword-shaped
     * questions ("where is the GST number"). Swapping in embeddings later only
     * means replacing [searchDocuments].
     */
    suspend fun indexDocument(source: String, text: String, chunkChars: Int = 1200) {
        chunkDao.clearSource(source)
        val chunks = mutableListOf<ChunkEntity>()
        var ordinal = 0
        var start = 0
        while (start < text.length) {
            val end = minOf(start + chunkChars, text.length)
            val slice = text.substring(start, end).trim()
            if (slice.isNotEmpty()) {
                chunks += ChunkEntity(source = source, ordinal = ordinal++, text = slice)
            }
            if (end == text.length) break
            start = (end - chunkChars / 6).coerceAtLeast(start + 1)
        }
        if (chunks.isNotEmpty()) chunkDao.insertAll(chunks)
    }

    suspend fun searchDocuments(query: String, topK: Int = 4): List<Retrieved> {
        val all = chunkDao.all()
        if (all.isEmpty()) return emptyList()
        return Bm25.rank(query, all, topK).map { Retrieved(it.source, it.ordinal, it.text) }
    }

    suspend fun clearIndex() = chunkDao.clear()

    data class Retrieved(val source: String, val ordinal: Int, val text: String)
}
