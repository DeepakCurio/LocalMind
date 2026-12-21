package dev.localmind.agent

/**
 * Two worked examples of this app's own loop, for the tasks a 2B model gets wrong.
 *
 * This is not training data and it is not a claim that the model has learned
 * anything. The model's knowledge is fixed when its weights are built; a dataset
 * cannot be added to a GGUF file at runtime. What a small model can do is copy a
 * pattern it can see, and the two patterns it most often skips are "read before
 * you edit" and "only call a test passed when a tool returned 0".
 *
 * So these are compact transcripts of the real tool names, injected only for edit
 * and execute tasks, and bounded to a few hundred tokens. They are written here,
 * not sampled from a dataset: every call named exists in this app's registry, and
 * the argument shapes are the ones the schemas accept.
 */
object TrajectoryExamples {

    /** Long enough to show the loop, short enough to leave room for code. */
    const val MAX_CHARS = 900

    private const val FIX_EXAMPLE = """
        A fix, the way this app expects it:
        user: "fix the crash when the list is empty"
        1. fs_search {"query": "class HomeViewModel"}            -> the file path
        2. fs_read   {"path": "app/src/main/java/.../HomeViewModel.kt"}  -> the code
        3. patch_preview {"path": "...", "old_string": "...", "new_string": "..."}
           -> the user sees the diff and approves; you cannot apply it yourself
        4. run_tests {}                                          -> only after approval
        Report the exit code the tool returned. If step 4 did not run, say the test
        was not run. Never skip 1 and 2, and never describe a file you did not read.
    """

    private const val EXPLAIN_EXAMPLE = """
        A question, the way this app expects it:
        user: "why does this crash on an empty list?"
        1. fs_read {"path": "..."}   -> quote the lines you actually read
        2. answer with the cause and the line numbers; do not edit anything unless
           the user asked for a change
    """

    /**
     * The examples for a plan kind, or null.
     *
     * Edit and execute get the fix loop because that is where the model invents
     * steps. Explain and research get nothing: they already answer well, and every
     * line here competes with the user's own code for context.
     */
    fun forKind(kind: TaskPlanner.Kind): String? = when (kind) {
        TaskPlanner.Kind.EDIT, TaskPlanner.Kind.EXECUTE -> FIX_EXAMPLE.trimIndent()
        else -> null
    }

    /** Every tool named here must exist, or the example teaches a wrong call. */
    val referencedTools: Set<String> = setOf("fs_search", "fs_read", "patch_preview", "run_tests")
}
