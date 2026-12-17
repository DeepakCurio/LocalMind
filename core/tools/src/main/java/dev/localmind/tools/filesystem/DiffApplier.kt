package dev.localmind.tools.filesystem

/**
 * Applies a unified diff to a file's text.
 *
 * A 4B model produces slightly-off diffs: a stray blank line, a missing space
 * on a context line, a hunk header with the wrong line count. So matching is
 * done in three passes — exact, trailing-whitespace-insensitive, then trimmed —
 * and the hunk header's own counts are ignored in favour of the `+`/`-`/space
 * prefixes, which are what the model actually gets right.
 *
 * Anything that cannot be placed is an error, never a silent skip: a half
 * applied patch is worse than a rejected one.
 */
object DiffApplier {

    sealed interface Result {
        data class Applied(val text: String, val added: Int, val removed: Int) : Result
        data class Failed(val reason: String, val line: Int? = null) : Result
    }

    private data class Hunk(val oldStart: Int, val lines: List<String>)

    fun apply(original: String, diff: String): Result {
        val hunks = parseHunks(diff)
        if (hunks.isEmpty()) return Result.Failed("No hunks found. A diff needs @@ -1,3 +1,4 @@ style headers.")

        val lines = original.lines().toMutableList()
        var added = 0
        var removed = 0
        // Apply from the bottom up so earlier hunks do not shift later indices.
        for (hunk in hunks.sortedByDescending { it.oldStart }) {
            val placed = place(lines, hunk)
                ?: return Result.Failed(
                    "Could not find the context for the hunk at line ${hunk.oldStart}. " +
                        "The file may have changed.",
                    hunk.oldStart,
                )
            val (startIndex, endIndex) = placed
            // Context lines are kept, removals are dropped, additions are added.
            // Replacing the whole block with only the "+" lines would delete the
            // context, which is the classic way a patch applier corrupts a file.
            val replacement = hunk.lines.mapNotNull { line ->
                when {
                    line.startsWith(" ") -> line.drop(1)
                    line.startsWith("+") -> line.drop(1)
                    else -> null // "-" removal
                }
            }
            added += hunk.lines.count { it.startsWith("+") }
            removed += hunk.lines.count { it.startsWith("-") }

            lines.subList(startIndex, endIndex).clear()
            lines.addAll(startIndex, replacement)
        }
        return Result.Applied(lines.joinToString("\n"), added, removed)
    }

    /** Returns the [start, end) range in [lines] the hunk replaces. */
    private fun place(lines: MutableList<String>, hunk: Hunk): Pair<Int, Int>? {
        val oldLines = hunk.lines.filter { it.startsWith(" ") || it.startsWith("-") }.map { it.drop(1) }
        if (oldLines.isEmpty()) {
            // Pure insertion: put it at the hunk's stated line.
            val at = (hunk.oldStart - 1).coerceIn(0, lines.size)
            return at to at
        }

        val matchers = listOf<(String, String) -> Boolean>(
            { a, b -> a == b },
            { a, b -> a.trimEnd() == b.trimEnd() },
            { a, b -> a.trim() == b.trim() },
        )

        for (matches in matchers) {
            val found = findBlock(lines, oldLines, hunk.oldStart - 1, matches)
            if (found >= 0) return found to found + oldLines.size
        }
        return null
    }

    private fun findBlock(
        lines: List<String>,
        block: List<String>,
        hint: Int,
        matches: (String, String) -> Boolean,
    ): Int {
        if (block.size > lines.size) return -1
        val preferred = hint.coerceIn(0, (lines.size - block.size).coerceAtLeast(0))

        // Try the hinted position first, then widen outwards.
        for (offset in 0..lines.size) {
            val forward = preferred + offset
            if (forward + block.size <= lines.size && blockMatches(lines, block, forward, matches)) {
                return forward
            }
            val backward = preferred - offset
            if (offset > 0 && backward >= 0 && backward + block.size <= lines.size &&
                blockMatches(lines, block, backward, matches)
            ) {
                return backward
            }
        }
        return -1
    }

    private fun blockMatches(
        lines: List<String>,
        block: List<String>,
        start: Int,
        matches: (String, String) -> Boolean,
    ): Boolean {
        for (i in block.indices) {
            if (!matches(lines[start + i], block[i])) return false
        }
        return true
    }

    private fun parseHunks(diff: String): List<Hunk> {
        val hunks = mutableListOf<Hunk>()
        var currentLines: MutableList<String>? = null
        var currentStart = 0

        for (raw in diff.lines()) {
            val line = raw.trimEnd('\r')
            if (line.startsWith("@@")) {
                currentLines?.let { hunks += Hunk(currentStart, it) }
                currentStart = parseStart(line)
                currentLines = mutableListOf()
                continue
            }
            if (currentLines == null) continue
            when {
                line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff ") ||
                    line.startsWith("index ") -> Unit
                line.startsWith("+") || line.startsWith("-") || line.startsWith(" ") -> currentLines.add(line)
                line.isEmpty() -> currentLines.add(" ") // a context line whose leading space was stripped
            }
        }
        currentLines?.let { hunks += Hunk(currentStart, it) }
        return hunks.filter { it.lines.isNotEmpty() }
    }

    private fun parseStart(header: String): Int {
        val match = Regex("-([0-9]+)").find(header)
        return match?.groupValues?.get(1)?.toIntOrNull() ?: 1
    }
}
