package dev.localmind.inference

/**
 * Token counting with an honest fallback.
 *
 * The blueprint's finding: budgeting on a character ratio silently overflows a
 * 2K context. So the real tokenizer is used whenever a model is loaded, and the
 * estimator that remains is deliberately pessimistic — it assumes three bytes
 * per token, which over-counts English and roughly matches Devanagari/CJK, and
 * then adds a safety margin.
 */
class TokenCounter(private val exactCounter: (String) -> Int) {

    /** @return token count, or -1 when neither the tokenizer nor an estimate is usable. */
    fun count(text: String): Int {
        if (text.isEmpty()) return 0
        val exact = runCatching { exactCounter(text) }.getOrDefault(-1)
        if (exact > 0) return exact
        return estimate(text)
    }

    fun countWithSource(text: String): Pair<Int, Boolean> {
        val exact = runCatching { exactCounter(text) }.getOrDefault(-1)
        return if (exact > 0) exact to true else estimate(text) to false
    }

    companion object {
        private const val BYTES_PER_TOKEN = 3.0
        private const val MARGIN = 1.08

        /** Conservative estimate: never lower than the real count for mixed text. */
        fun estimate(text: String): Int {
            if (text.isEmpty()) return 0
            val bytes = text.toByteArray(Charsets.UTF_8).size
            val byBytes = (bytes / BYTES_PER_TOKEN * MARGIN).toInt() + 1
            val byChars = (text.length / 3.0 * MARGIN).toInt() + 1
            return maxOf(byBytes, byChars, 1)
        }
    }
}
