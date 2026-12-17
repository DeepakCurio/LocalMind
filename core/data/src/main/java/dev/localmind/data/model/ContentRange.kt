package dev.localmind.data.model

/**
 * A parsed `Content-Range: bytes 100-999/1000` header.
 *
 * Resume depends on this being checked rather than assumed: if the server
 * answers a `Range: bytes=100-` request with a different start, appending its
 * body to the existing `.part` file silently splices two unrelated byte ranges
 * into one file, and the result still looks like a model.
 */
data class ContentRange(val start: Long, val end: Long, val total: Long) {

    val length: Long get() = end - start + 1

    companion object {
        private val pattern = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""")

        fun parse(header: String?): ContentRange? {
            if (header == null) return null
            val match = pattern.find(header.trim()) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: return null
            val total = match.groupValues[3].toLongOrNull() ?: -1L
            if (end < start) return null
            return ContentRange(start, end, total)
        }
    }
}
