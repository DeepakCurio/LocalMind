package dev.localmind.data.memory

import dev.localmind.data.db.ChunkEntity
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Okapi BM25 over stored document chunks.
 *
 * Small enough to keep in memory and fast enough that retrieval never shows a
 * spinner on a 4B model that takes 1.2 s to produce its first token.
 */
object Bm25 {

    private val stopWords = setOf(
        "the", "a", "an", "and", "or", "of", "to", "in", "is", "are", "was", "were",
        "for", "on", "at", "by", "it", "this", "that", "with", "as", "be", "from",
        "ka", "ki", "ke", "hai", "ho", "aur", "me", "mein", "se", "ko", "par", "ye", "wo",
    )

    fun tokenize(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 && it !in stopWords }

    fun rank(query: String, chunks: List<ChunkEntity>, topK: Int = 4): List<ChunkEntity> {
        val queryTerms = tokenize(query).distinct()
        if (queryTerms.isEmpty() || chunks.isEmpty()) return emptyList()

        val docs = chunks.map { tokenize(it.text) }
        val avgLength = docs.sumOf { it.size }.toDouble() / docs.size
        val docFreq = mutableMapOf<String, Int>()
        for (terms in docs) {
            for (term in terms.distinct()) docFreq[term] = (docFreq[term] ?: 0) + 1
        }

        val k1 = 1.5
        val b = 0.75
        val scored = chunks.indices.map { i ->
            val terms = docs[i]
            val length = terms.size.toDouble()
            val counts = terms.groupingBy { it }.eachCount()
            var score = 0.0
            for (term in queryTerms) {
                val tf = counts[term] ?: continue
                val df = docFreq[term] ?: 0
                val idf = ln(1.0 + (chunks.size - df + 0.5) / (df + 0.5))
                val numerator = tf * (k1 + 1)
                val denominator = tf + k1 * (1 - b + b * length / avgLength.coerceAtLeast(1.0))
                score += idf * numerator / denominator
            }
            // Tiny tie-breaker so shorter, more specific chunks win.
            val adjusted = score / (1.0 + 0.001 * sqrt(length))
            i to adjusted
        }

        return scored
            .filter { it.second > 0.0 }
            .sortedByDescending { it.second }
            .take(topK)
            .map { chunks[it.first] }
    }
}
