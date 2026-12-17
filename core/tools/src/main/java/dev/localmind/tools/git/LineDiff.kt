package dev.localmind.tools.git

/**
 * Line diff for `git_diff` output.
 *
 * A full Myers implementation is not needed here: the model reads a few dozen
 * lines to understand a change. This is an LCS over lines with a hard cap, and
 * when the file is too big to diff cheaply it says so instead of printing a
 * useless "everything changed".
 */
object LineDiff {

    data class Result(val unified: String, val added: Int, val removed: Int, val truncated: Boolean)

    private const val MAX_LINES = 4000
    private const val CONTEXT = 3

    fun diff(oldText: String, newText: String, oldLabel: String = "HEAD", newLabel: String = "working"): Result {
        val old = oldText.lines()
        val new = newText.lines()
        if (old.size > MAX_LINES || new.size > MAX_LINES) {
            return Result(
                unified = "File too large to diff here (${old.size} / ${new.size} lines). " +
                    "Read the range you need with fs_read instead.",
                added = 0,
                removed = 0,
                truncated = true,
            )
        }

        val lcs = lcsTable(old, new)
        val ops = mutableListOf<Op>()
        var i = 0
        var j = 0
        while (i < old.size && j < new.size) {
            when {
                old[i] == new[j] -> {
                    ops += Op.Equal(old[i])
                    i++
                    j++
                }
                lcs[i + 1][j] >= lcs[i][j + 1] -> {
                    ops += Op.Remove(old[i])
                    i++
                }
                else -> {
                    ops += Op.Add(new[j])
                    j++
                }
            }
        }
        while (i < old.size) { ops += Op.Remove(old[i]); i++ }
        while (j < new.size) { ops += Op.Add(new[j]); j++ }

        val added = ops.count { it is Op.Add }
        val removed = ops.count { it is Op.Remove }

        val builder = StringBuilder()
        builder.appendLine("--- $oldLabel")
        builder.appendLine("+++ $newLabel")
        var line = 1
        for (op in withContextLines(ops, CONTEXT)) {
            when (op) {
                is Op.Equal -> builder.appendLine(" ${op.text}")
                is Op.Add -> builder.appendLine("+${op.text}")
                is Op.Remove -> builder.appendLine("-${op.text}")
                is Op.Skip -> builder.appendLine("@@ ... @@")
            }
            line++
        }
        if (added == 0 && removed == 0) {
            return Result("No changes", 0, 0, false)
        }
        return Result(builder.toString(), added, removed, false)
    }

    private sealed interface Op {
        data class Equal(val text: String) : Op
        data class Add(val text: String) : Op
        data class Remove(val text: String) : Op
        data object Skip : Op
    }

    /** Keeps [context] lines around each change and collapses long runs. */
    private fun withContextLines(ops: List<Op>, context: Int): List<Op> {
        val keep = BooleanArray(ops.size)
        for ((index, op) in ops.withIndex()) {
            if (op is Op.Equal) continue
            for (offset in -context..context) {
                val target = index + offset
                if (target in ops.indices) keep[target] = true
            }
        }
        val out = mutableListOf<Op>()
        var skipping = false
        for ((index, op) in ops.withIndex()) {
            if (keep[index]) {
                out += op
                skipping = false
            } else if (!skipping) {
                out += Op.Skip
                skipping = true
            }
        }
        return out
    }

    private fun lcsTable(a: List<String>, b: List<String>): Array<IntArray> {
        val table = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.size - 1 downTo 0) {
            for (j in b.size - 1 downTo 0) {
                table[i][j] = if (a[i] == b[j]) {
                    table[i + 1][j + 1] + 1
                } else {
                    maxOf(table[i + 1][j], table[i][j + 1])
                }
            }
        }
        return table
    }
}
