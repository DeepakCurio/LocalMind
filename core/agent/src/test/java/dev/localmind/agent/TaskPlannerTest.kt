package dev.localmind.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AG-002: the planner was English-only and negation-blind.
 *
 * Every case here is a sentence a user would actually type, in one of the three
 * languages this app is used in.
 */
class TaskPlannerTest {

    private fun plan(prompt: String) = TaskPlanner.plan(prompt, ordinaryRounds = 6, complexRounds = 10)

    private val writeTools = setOf("fs_write", "patch_apply", "undo_patch", "fs_delete", "fs_share")
    private val runTools = setOf("build_project", "run_tests", "lint_project")
    private val researchTools = setOf("web_search", "web_open", "docs_search")

    // --- the brief's table ---------------------------------------------------

    @Test
    fun `hinglish edit request gets write tools`() {
        val result = plan("Is file ko theek kar do")
        assertEquals(TaskPlanner.Kind.EDIT, result.kind)
        assertTrue(result.allowedTools.containsAll(writeTools))
    }

    @Test
    fun `hinglish bug hunt is not an edit`() {
        val result = plan("Code mein galti dhundo")
        assertFalse(result.allowedTools.containsAll(writeTools))
        assertTrue(result.allowedTools.contains("fs_search"))
    }

    @Test
    fun `a negated change is an explain request, not an edit`() {
        val result = plan("Kuch change mat karna, sirf explain karo")
        assertEquals(TaskPlanner.Kind.EXPLAIN, result.kind)
        assertFalse("write tools must not be offered", result.allowedTools.any { it in writeTools })
    }

    @Test
    fun `dont change anything offers no write tools`() {
        val result = plan("Don't change anything, just tell me what it does")
        assertFalse(result.allowedTools.any { it in writeTools })
    }

    @Test
    fun `dont run tests offers no execution`() {
        val result = plan("Don't run tests, only fix the import")
        assertFalse("execution must not be offered", result.allowedTools.any { it in runTools })
        assertTrue(result.allowedTools.containsAll(writeTools))
    }

    @Test
    fun `a build error question is read-only`() {
        val result = plan("Build error ka reason batao")
        assertFalse(result.allowedTools.any { it in writeTools })
        assertFalse(result.allowedTools.any { it in runTools })
    }

    @Test
    fun `only tests means execute, not edit`() {
        val result = plan("Sirf tests chalao")
        assertEquals(TaskPlanner.Kind.EXECUTE, result.kind)
        assertTrue(result.allowedTools.contains("run_tests"))
        assertFalse(result.allowedTools.any { it in writeTools })
    }

    @Test
    fun `a research request gets web tools`() {
        val result = plan("Latest Android docs search karo")
        assertEquals(TaskPlanner.Kind.RESEARCH, result.kind)
        assertTrue(result.allowedTools.containsAll(researchTools))
    }

    @Test
    fun `two intentions keep both tool sets`() {
        val result = plan("Is function ko fix karo aur tests chalao")
        assertEquals(TaskPlanner.Kind.EDIT, result.kind)
        assertTrue("edit tools", result.allowedTools.containsAll(writeTools))
        assertTrue("run tools", result.allowedTools.containsAll(runTools))
    }

    // --- language coverage ---------------------------------------------------

    @Test
    fun `hindi edit request is recognised`() {
        val result = plan("इस फ़ाइल को ठीक करो")
        assertEquals(TaskPlanner.Kind.EDIT, result.kind)
    }

    @Test
    fun `hindi explain request is not an edit`() {
        val result = plan("यह फ़ंक्शन क्या करता है, समझाओ")
        assertEquals(TaskPlanner.Kind.EXPLAIN, result.kind)
        assertFalse(result.allowedTools.any { it in writeTools })
    }

    @Test
    fun `hindi negation blocks the edit`() {
        val result = plan("कुछ मत बदलो, सिर्फ़ समझाओ")
        assertFalse(result.allowedTools.any { it in writeTools })
    }

    @Test
    fun `english edit request still works`() {
        assertEquals(TaskPlanner.Kind.EDIT, plan("Fix the failing test in MainActivity").kind)
    }

    @Test
    fun `an english question is explain`() {
        assertEquals(TaskPlanner.Kind.EXPLAIN, plan("What does this function do?").kind)
    }

    // --- the safe default ----------------------------------------------------

    @Test
    fun `an unclear request gets read-only tools, not everything`() {
        val result = plan("hmm")
        assertEquals(TaskPlanner.Kind.GENERAL, result.kind)
        assertFalse(result.allowedTools.any { it in writeTools })
        assertFalse(result.allowedTools.any { it in runTools })
        assertFalse(result.allowedTools.any { it in researchTools })
        assertTrue(result.allowedTools.contains("fs_read"))
    }

    @Test
    fun `general is reachable and is the safe default`() {
        // It used to be unreachable: every branch matched some keyword set and the
        // final else never fired.
        assertEquals(TaskPlanner.Kind.GENERAL, plan("ok").kind)
    }

    // --- tokeniser -----------------------------------------------------------

    @Test
    fun `punctuation cannot hide a word`() {
        assertEquals(TaskPlanner.Kind.EDIT, plan("fix,").kind)
        assertEquals(TaskPlanner.Kind.EDIT, plan("FIX!").kind)
    }

    @Test
    fun `a negation three tokens away still applies`() {
        // "do not ever please change" — the negation reaches back three tokens.
        assertFalse(plan("do not ever please change this").allowedTools.any { it in writeTools })
    }

    @Test
    fun `a negation far away does not leak into the next sentence`() {
        // "no" belongs to the first clause; "fix" is a real request.
        val result = plan("No problem here, fix the typo")
        assertEquals(TaskPlanner.Kind.EDIT, result.kind)
    }

    @Test
    fun `tokens keep devanagari whole`() {
        assertEquals(listOf("इस", "फ़ाइल", "को", "ठीक", "करो"), TaskPlanner.tokenize("इस फ़ाइल को ठीक करो"))
    }

    // --- the website request from the report --------------------------------

    @Test
    fun `hinglish create requests are edits, so the folder check can run`() {
        // The exact text that reached the model with no project and came back
        // asking for a path. It has to be an EDIT, or the preflight never runs.
        for (prompt in listOf(
            "muja ak achi she website bana kar do premium and luxury website",
            "ek website bana do",
            "make a landing page",
            "naya project banao",
        )) {
            val plan = plan(prompt)
            assertEquals("$prompt must be an edit", TaskPlanner.Kind.EDIT, plan.kind)
            assertTrue("$prompt needs the project", plan.needsProject)
        }
    }

    @Test
    fun `a bare continuation is not an edit`() {
        // "to do" was the second message in the report; it must not be read as an
        // instruction to write anything.
        assertFalse(plan("to do").needsProject)
    }
}
