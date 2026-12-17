package dev.localmind.agent

/**
 * Cheap, deterministic task classification.
 *
 * A 2B model is bad at deciding how much rope to give itself, so the plan is
 * derived from the request instead: a question gets a small round budget and no
 * write tools, a "fix this" gets the full set. This is not a planner in the
 * model sense — it is the budget and tool-scope decision, made in code.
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
    )

    private val readOnly = setOf(
        "project_info", "fs_list", "fs_read", "fs_search", "symbol_search",
        "git_status", "git_diff", "git_log", "dependency_inspect", "memory_recall",
        "test_result_read", "patch_preview",
    )

    private val writeTools = setOf(
        "fs_write", "patch_apply", "undo_patch", "fs_delete", "fs_share",
        "build_project", "run_tests", "lint_project",
    )

    private val researchTools = setOf(
        "web_search", "web_open", "web_find_in_page", "web_fetch_document", "docs_search",
    )

    fun plan(prompt: String, ordinaryRounds: Int, complexRounds: Int): Plan {
        val lower = prompt.lowercase()

        val wantsWrite = listOf(
            "fix", "change", "add", "update", "refactor", "rename", "remove", "delete",
            "implement", "write", "create", "patch", "edit", "modify",
        ).any { lower.contains(it) }
        val wantsRun = listOf("build", "test", "run", "compile", "lint").any { lower.contains(it) }
        val wantsWeb = listOf("search", "docs", "documentation", "look up", "latest", "web").any {
            lower.contains(it)
        }
        val wantsExplain = listOf("explain", "why", "what does", "how does", "summarise", "summarize")
            .any { lower.contains(it) }

        val kind = when {
            wantsRun && wantsWrite -> Kind.EDIT
            wantsWrite -> Kind.EDIT
            wantsRun -> Kind.EXECUTE
            wantsWeb -> Kind.RESEARCH
            wantsExplain -> Kind.EXPLAIN
            else -> Kind.SEARCH
        }

        val tools = when (kind) {
            Kind.EXPLAIN, Kind.SEARCH -> readOnly
            Kind.RESEARCH -> readOnly + researchTools
            Kind.EXECUTE -> readOnly + setOf("build_project", "run_tests", "lint_project")
            Kind.EDIT -> readOnly + writeTools
            Kind.GENERAL -> readOnly + writeTools + researchTools
        }

        val rounds = when (kind) {
            Kind.EXPLAIN, Kind.SEARCH -> minOf(ordinaryRounds, 4)
            Kind.RESEARCH -> ordinaryRounds
            Kind.EXECUTE -> ordinaryRounds
            Kind.EDIT -> complexRounds
            Kind.GENERAL -> ordinaryRounds
        }

        return Plan(
            kind = kind,
            maxRounds = rounds,
            allowedTools = tools,
            reason = "Detected ${kind.name.lowercase()} task: ${rounds} rounds, ${tools.size} tools available",
        )
    }
}
