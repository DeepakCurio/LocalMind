package dev.localmind.data.files

/**
 * A `.gitignore` matcher.
 *
 * The project's own ignore file is the one thing a scanner cannot guess: every
 * project excludes something different, and indexing generated sources is what
 * makes a 400-file scan useless. This reads the patterns the format actually
 * defines, and nothing it does not.
 *
 * Supported, with the same meaning git gives them:
 *
 *   * blank lines and `#` comments
 *   * `!pattern` re-includes a path that an earlier line excluded
 *   * `dir/` matches a directory only
 *   * a leading `/` anchors the pattern to the ignore file's directory
 *   * a `/` anywhere but the end anchors it too, as in git
 *   * `*` and `?` do not cross `/`; `**` does
 *   * the last matching line wins
 *
 * Not supported, and not claimed: `.git/info/exclude`, the global core.excludesFile,
 * character classes (`[abc]`), and the escaped-`\#` forms. A caller that needs
 * those must say so rather than assume them.
 */
class GitIgnore private constructor(private val rules: List<Rule>) {

    private data class Rule(
        val pattern: String,
        val negated: Boolean,
        val directoryOnly: Boolean,
        val anchored: Boolean,
        val regex: Regex,
    )

    /** True when [path] (relative, `/`-separated) is ignored. */
    fun matches(path: String, isDirectory: Boolean = false): Boolean {
        val clean = path.trim('/')
        if (clean.isEmpty()) return false
        var ignored = false
        for (rule in rules) {
            if (rule.directoryOnly && !isDirectory) {
                // A directory-only rule still applies to everything under the
                // directory, so match the path's ancestors as directories.
                val matched = ancestorMatches(rule, clean)
                if (matched) ignored = !rule.negated
                continue
            }
            if (rule.matches(clean)) ignored = !rule.negated
        }
        return ignored
    }

    /**
     * A `dir/` rule matches the directory and everything under it, but not a
     * *file* with that name — so only the ancestors are checked, never the path
     * itself.
     */
    private fun ancestorMatches(rule: Rule, path: String): Boolean {
        val parts = path.split('/')
        for (i in 1 until parts.size) {
            val prefix = parts.take(i).joinToString("/")
            if (rule.matches(prefix)) return true
        }
        return false
    }

    private fun Rule.matches(path: String): Boolean {
        if (!anchored) {
            // An unanchored pattern matches at any depth: "build" matches
            // "build/", "app/build/" and "x/y/build".
            val parts = path.split('/')
            for (i in parts.indices) {
                if (regex.matches(parts.drop(i).joinToString("/"))) return true
            }
            // and the last segment on its own, for "*.log"
            if (regex.matches(parts.last())) return true
            return false
        }
        return regex.matches(path)
    }

    val isEmpty: Boolean get() = rules.isEmpty()

    companion object {
        val EMPTY = GitIgnore(emptyList())

        fun parse(text: String): GitIgnore {
            val rules = mutableListOf<Rule>()
            for (raw in text.lineSequence()) {
                val line = raw.trimEnd()
                if (line.isBlank()) continue
                if (line.startsWith("#")) continue
                var body = line
                var negated = false
                if (body.startsWith("!")) {
                    negated = true
                    body = body.substring(1)
                }
                if (body.isBlank()) continue
                var directoryOnly = false
                if (body.endsWith("/")) {
                    directoryOnly = true
                    body = body.dropLast(1)
                }
                if (body.isBlank()) continue
                val anchored = body.startsWith("/") || body.dropLast(1).contains("/")
                body = body.removePrefix("/")
                val regex = globToRegex(body) ?: continue
                rules += Rule(body, negated, directoryOnly, anchored, regex)
            }
            return GitIgnore(rules)
        }

        /**
         * Translates a gitignore glob into a regex. `**` crosses directories,
         * `*` and `?` do not.
         */
        private fun globToRegex(pattern: String): Regex? {
            if (pattern.isEmpty()) return null
            val out = StringBuilder()
            var i = 0
            while (i < pattern.length) {
                val c = pattern[i]
                when {
                    c == '*' && i + 1 < pattern.length && pattern[i + 1] == '*' -> {
                        // "**/" matches zero or more directories.
                        if (i + 2 < pattern.length && pattern[i + 2] == '/') {
                            out.append("(?:.*/)?")
                            i += 3
                        } else {
                            out.append(".*")
                            i += 2
                        }
                    }
                    c == '*' -> {
                        out.append("[^/]*")
                        i++
                    }
                    c == '?' -> {
                        out.append("[^/]")
                        i++
                    }
                    c in ".+(){}|^$\\[]" -> {
                        out.append('\\').append(c)
                        i++
                    }
                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
            return runCatching { Regex(out.toString()) }.getOrNull()
        }
    }
}
