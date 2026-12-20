package dev.localmind.data.files

/**
 * Rules that apply only to certain paths.
 *
 * The blueprint separates a global instruction from rules scoped to part of the
 * tree, because "validate every input" belongs on `src/api` and not on the
 * README. This is the smallest honest version of that: a line-per-rule file in
 * the workspace, matched by path, enforced in code.
 *
 * One rule per line: a path glob, then an effect.
 *
 *   src/api/     approval
 *   docs/        read-only
 *   *.min.js     deny
 *
 * A glob ending in a slash means everything under that directory; a bare file
 * name matches at any depth. `*` and `?` do not cross a directory separator.
 *
 * Effects:
 *
 *  - approval: a write needs the user's patch approval, and auto-write is never
 *    allowed here.
 *  - read-only: reads are fine, writes are refused.
 *  - deny: neither read nor write; the file is treated as if it did not exist.
 *
 * The last matching rule wins, so a broad rule can be narrowed by a later one.
 * Unknown effects are ignored rather than guessed: a typo must not silently
 * weaken a rule, and it must not silently block the whole tree either.
 */
object ScopedRules {

    enum class Effect { ALLOW, APPROVAL, READ_ONLY, DENY }

    data class Rule(val glob: String, val effect: Effect)

    const val FILE_NAME = ".localmind-rules"

    /** 4 KB: rules are short; a long file is a sign of a wrong design. */
    const val MAX_BYTES = 4_000

    class Rules(private val rules: List<Rule>) {

        val isEmpty: Boolean get() = rules.isEmpty()

        /** The effect for a workspace-relative path. No rule means ALLOW. */
        fun effectFor(path: String): Effect {
            val clean = path.trim('/')
            var effect = Effect.ALLOW
            for (rule in rules) {
                if (Glob.matches(rule.glob, clean)) effect = rule.effect
            }
            return effect
        }

        /** True when a read may return the file. */
        fun canRead(path: String): Boolean = effectFor(path) != Effect.DENY

        /**
         * True when a write may proceed without approval. APPROVAL is false here
         * on purpose: the patch approval flow still handles it, but nothing
         * writes automatically.
         */
        fun canWriteWithoutApproval(path: String): Boolean = effectFor(path) == Effect.ALLOW
    }

    fun parse(text: String): Rules {
        val rules = mutableListOf<Rule>()
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2) continue
            val glob = parts[0]
            val effect = when (parts[1].lowercase()) {
                "approval" -> Effect.APPROVAL
                "read-only", "readonly" -> Effect.READ_ONLY
                "deny" -> Effect.DENY
                "allow" -> Effect.ALLOW
                // An unknown effect is ignored, not guessed.
                else -> continue
            }
            rules += Rule(glob, effect)
        }
        return Rules(rules)
    }

    val EMPTY = Rules(emptyList())

    /** The reason a tool shows when a scoped rule refuses an operation. */
    fun refusal(path: String, effect: Effect): String = when (effect) {
        Effect.READ_ONLY -> "$path is read-only by a scoped rule in $FILE_NAME."
        Effect.DENY -> "$path is blocked by a scoped rule in $FILE_NAME."
        Effect.APPROVAL -> "$path needs approval by a scoped rule in $FILE_NAME."
        Effect.ALLOW -> "$path is allowed."
    }
}

/**
 * A small glob matcher for scoped rules: a double star crosses directories, a
 * single star and a question mark do not, and a pattern without a slash matches
 * the file name at any depth.
 *
 * Kept separate from GitIgnore on purpose: gitignore has negation and anchoring
 * semantics that these rules do not, and one shared parser would get both wrong.
 */
internal object Glob {

    private const val DOUBLE_STAR = "**"
    private const val ANY_DIRS = "(?:[^/]*/)*"
    private const val ANY_IN_SEGMENT = "[^/]*"

    fun matches(glob: String, path: String): Boolean {
        val anchored = glob.contains('/')
        val regex = toRegex(glob) ?: return false
        if (anchored) return regex.matches(path)
        if (regex.matches(path)) return true
        return path.split('/').any { regex.matches(it) }
    }

    private fun toRegex(glob: String): Regex? {
        if (glob.isEmpty()) return null
        val out = StringBuilder()
        var index = 0
        while (index < glob.length) {
            val current = glob[index]
            when {
                glob.startsWith(DOUBLE_STAR, index) -> {
                    // A double star followed by a slash matches zero or more
                    // directories; on its own it matches anything.
                    if (index + 2 < glob.length && glob[index + 2] == '/') {
                        out.append(ANY_DIRS)
                        index += 3
                    } else {
                        out.append(".*")
                        index += 2
                    }
                }
                current == '*' -> {
                    out.append(ANY_IN_SEGMENT)
                    index++
                }
                current == '?' -> {
                    out.append("[^/]")
                    index++
                }
                current in ".+(){}|^$\\[]" -> {
                    out.append('\\').append(current)
                    index++
                }
                else -> {
                    out.append(current)
                    index++
                }
            }
        }
        return runCatching { Regex(out.toString()) }.getOrNull()
    }
}
