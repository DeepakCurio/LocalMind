package dev.localmind.agent

/**
 * Cheap, deterministic task classification.
 *
 * A 2B model is bad at deciding how much rope to give itself, so the plan is
 * derived from the request instead: a question gets a small round budget and no
 * write tools, a "fix this" gets the full set. This is not a planner in the model
 * sense — it is the budget and tool-scope decision, made in code.
 *
 * The previous version matched English substrings on the raw string, which had
 * three failure modes that matter:
 *
 *   * "Kuch change mat karna, sirf explain karo" contains "change", so it was
 *     classified EDIT and handed write tools. The negation was invisible.
 *   * "Is file ko theek kar do" matched nothing, so a Hinglish edit request got
 *     read-only tools.
 *   * A request with two intentions ("fix this and run the tests") kept only
 *     whichever keyword the `when` happened to check first.
 *
 * This version tokenises, drops negated signals, scores each intent, and keeps
 * the intents that scored. [PolicyGate] is still the authority on whether an
 * operation is allowed; this only decides which tools are offered.
 */
object TaskPlanner {

    enum class Kind {
        EXPLAIN,
        SEARCH,
        EDIT,
        EXECUTE,
        RESEARCH,
        GENERAL,
    }

    data class Plan(
        val kind: Kind,
        val maxRounds: Int,
        val allowedTools: Set<String>,
        val reason: String,
    ) {
        /**
         * True when the request cannot be answered without a project folder.
         *
         * An explanation, a research question or an unclear request can be
         * answered with no workspace. An edit, a search inside the project, or a
         * build cannot: those need files, so the app asks for the folder before
         * the model ever sees the request.
         */
        val needsProject: Boolean
            get() = kind == Kind.EDIT || kind == Kind.SEARCH || kind == Kind.EXECUTE
    }

    /**
     * The read tools every task needs.
     *
     * Split from [projectRead] because every schema costs prompt tokens, and the
     * prompt is pre-filled on every turn: a question does not need git_log,
     * dependency_inspect or patch_preview in its tool list, and those six schemas
     * were being sent on every message.
     */
    private val coreRead = setOf(
        "project_info", "fs_list", "fs_read", "fs_search", "symbol_search",
    )

    /** Read tools that only a project task uses. */
    private val projectRead = setOf(
        "git_status", "git_diff", "git_log", "dependency_inspect", "memory_recall",
        "test_result_read", "patch_preview",
    )

    private val readOnly = coreRead + projectRead

    private val writeTools = setOf(
        "fs_write", "patch_apply", "undo_patch", "fs_delete", "fs_share",
    )

    private val runTools = setOf("build_project", "run_tests", "lint_project")

    private val researchTools = setOf(
        "web_search", "web_open", "web_find_in_page", "web_fetch_document", "docs_search",
        // Reading an API is research: both are GET, both need the network grant.
        "api_discover", "api_probe",
    )

    /** English, Hinglish and Hindi, because the app is used in all three. */
    private val writeSignals = setOf(
        // English
        "fix", "change", "add", "update", "refactor", "rename", "remove", "delete",
        "implement", "write", "create", "patch", "edit", "modify", "correct",
        // Hinglish. The stems matter: "bana kar do" and "bana do" are how a
        // request to create something is actually typed, and "banao" alone missed
        // both — which is why a website request reached the model with no project
        // and came back asking for a folder path.
        "theek", "thik", "badlo", "badal", "jodo", "hatao", "likho", "likh",
        "banao", "bana", "banawo", "banado", "banade", "banade",
        "sudharo", "sahi", "banao", "make",
        // Hindi
        "ठीक", "बदलो", "बदल", "जोड़ो", "हटाओ", "लिखो", "बनाओ", "सुधारो", "सही",
    )

    /** Unambiguous imperatives: these always mean "execute something". */
    private val runVerbs = setOf(
        "run", "execute", "compile", "lint", "chalao", "chala", "चलाओ", "चला",
    )

    /** Nouns that are only an execution request when nothing is being explained. */
    private val runNouns = setOf("build", "test", "tests", "बिल्ड", "टेस्ट")

    private val researchSignals = setOf(
        "search", "docs", "documentation", "web", "latest", "google", "browse",
        "khojo", "खोजो",
    )

    private val explainSignals = setOf(
        "explain", "why", "what", "how", "summarise", "summarize", "describe",
        "samjhao", "samjha", "batao", "kyun", "kyu",
        "समझाओ", "बताओ", "क्यों", "क्यूँ",
    )

    /** Words that reverse the signal that follows them. */
    private val negations = setOf(
        "not", "no", "never", "dont", "doesnt", "without", "avoid", "stop",
        "mat", "na", "nahi", "nahin", "bina",
        "मत", "न", "नहीं", "बिना",
    )

    /** How far back a negation still applies. "don't you dare change" is one verb. */
    private const val NEGATION_WINDOW = 3

    fun plan(prompt: String, ordinaryRounds: Int, complexRounds: Int): Plan {
        // Classify clause by clause: "No problem here, fix the typo" is two
        // sentences, and a negation in the first must not reach the second.
        val clauses = clausesOf(prompt)
        fun anyClause(signals: Set<String>) = clauses.any { hasSignal(tokenize(it), signals) }

        val wantsWrite = anyClause(writeSignals)
        val wantsResearch = anyClause(researchSignals)
        val wantsExplain = anyClause(explainSignals)
        // "build error ka reason batao" is a question about a build, not a request
        // to run one, so a noun alone does not count while something is explained.
        val wantsRun = anyClause(runVerbs) || (anyClause(runNouns) && !wantsExplain)

        // The kind is the strongest intention; the tools are every un-negated
        // intention, so "fix this and run the tests" gets both.
        val kind = when {
            wantsWrite -> Kind.EDIT
            wantsRun -> Kind.EXECUTE
            wantsResearch -> Kind.RESEARCH
            wantsExplain -> Kind.EXPLAIN
            // Nothing matched: the safe default, not "all tools". GENERAL is what
            // it was always meant to be — the answer when the request is unclear.
            else -> Kind.GENERAL
        }

        val tools = buildSet {
            addAll(coreRead)
            if (kind == Kind.EDIT || kind == Kind.EXECUTE || kind == Kind.SEARCH || kind == Kind.GENERAL) {
                addAll(projectRead)
            }
            // Research is offered on every real kind, not only when the prompt
            // happens to contain "search": an edit or a question often needs a page
            // or a doc the user never mentioned, and the model could not ask for
            // one. An unclear request (GENERAL) still gets read-only tools only.
            // Gated either way — Settings → Internet must be on, and PolicyGate
            // checks the tier for every call.
            if (kind != Kind.GENERAL) addAll(researchTools)
            if (wantsWrite) addAll(writeTools)
            if (wantsRun) addAll(runTools)
        }

        val rounds = when (kind) {
            Kind.EXPLAIN, Kind.SEARCH, Kind.GENERAL -> minOf(ordinaryRounds, 4)
            Kind.RESEARCH, Kind.EXECUTE -> ordinaryRounds
            Kind.EDIT -> complexRounds
        }

        val intents = buildList {
            if (wantsWrite) add("edit")
            if (wantsRun) add("execute")
            if (wantsResearch) add("research")
            if (wantsExplain) add("explain")
        }.ifEmpty { listOf("no clear intent") }

        return Plan(
            kind = kind,
            maxRounds = rounds,
            allowedTools = tools,
            reason = "Detected ${intents.joinToString(" + ")}: $rounds rounds, ${tools.size} tools available",
        )
    }

    /**
     * Lowercase words and digits, in any script.
     *
     * Splitting on everything that is not a letter or a digit means Devanagari
     * stays in one piece and punctuation cannot hide a word ("fix," "fix." and
     * "fix" are the same token).
     */
    fun tokenize(prompt: String): List<String> =
        prompt.lowercase()
            .split(Regex("[^\\p{L}\\p{M}\\p{N}']+"))
            .filter { it.isNotEmpty() }

    /** Splits on sentence punctuation, so a negation stays in its own clause. */
    fun clausesOf(prompt: String): List<String> =
        prompt.split(Regex("[,.!?;\\n]+")).filter { it.isNotBlank() }

    /**
     * True when any signal appears without a negation in front of it.
     *
     * A negation only reaches [NEGATION_WINDOW] tokens back, so "don't change
     * anything" negates "change" while "do not ask me, just fix it" still lets
     * "fix" through.
     */
    private fun hasSignal(tokens: List<String>, signals: Set<String>): Boolean {
        for (index in tokens.indices) {
            val token = tokens[index]
            if (token !in signals) continue
            if (isNegated(tokens, index)) continue
            return true
        }
        return false
    }

    private fun isNegated(tokens: List<String>, index: Int): Boolean {
        // Backwards, for "don't change" and "kuch mat badlo".
        val from = maxOf(0, index - NEGATION_WINDOW)
        for (back in index - 1 downTo from) {
            if (isNegationWord(tokens[back])) return true
        }
        // Forwards, for Hinglish word order: "change mat karna", "badlo mat".
        val to = minOf(tokens.lastIndex, index + NEGATION_WINDOW)
        for (ahead in index + 1..to) {
            if (isNegationWord(tokens[ahead])) return true
        }
        return false
    }

    private fun isNegationWord(token: String): Boolean =
        token in negations || token.endsWith("n't")
}
