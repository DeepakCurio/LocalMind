package dev.localmind.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The worked example is prompt text, so the two things that can go wrong are that
 * it names a tool the app does not have, and that it is long enough to crowd out
 * the user's code.
 */
class TrajectoryExamplesTest {

    @Test
    fun `edit and execute get the loop example`() {
        assertNotNull(TrajectoryExamples.forKind(TaskPlanner.Kind.EDIT))
        assertNotNull(TrajectoryExamples.forKind(TaskPlanner.Kind.EXECUTE))
    }

    @Test
    fun `explain, search and research get nothing`() {
        assertNull(TrajectoryExamples.forKind(TaskPlanner.Kind.EXPLAIN))
        assertNull(TrajectoryExamples.forKind(TaskPlanner.Kind.SEARCH))
        assertNull(TrajectoryExamples.forKind(TaskPlanner.Kind.RESEARCH))
        assertNull(TrajectoryExamples.forKind(TaskPlanner.Kind.GENERAL))
    }

    @Test
    fun `every tool named in the example exists in the tool registry`() {
        val example = requireNotNull(TrajectoryExamples.forKind(TaskPlanner.Kind.EDIT))
        for (tool in TrajectoryExamples.referencedTools) {
            assertTrue("$tool is named in the example", example.contains(tool))
        }
        // The names in the text and the declared set must not drift apart.
        val named = Regex("\\b(fs_[a-z_]+|patch_[a-z_]+|run_tests|project_info)\\b")
            .findAll(example).map { it.value }.toSet()
        assertTrue(
            "the example names a tool that is not declared: ${named - TrajectoryExamples.referencedTools}",
            TrajectoryExamples.referencedTools.containsAll(named),
        )
    }

    @Test
    fun `the example is bounded`() {
        val example = requireNotNull(TrajectoryExamples.forKind(TaskPlanner.Kind.EDIT))
        assertTrue(example.length <= TrajectoryExamples.MAX_CHARS)
    }

    @Test
    fun `it says a test counts only with an exit code`() {
        val example = requireNotNull(TrajectoryExamples.forKind(TaskPlanner.Kind.EDIT))
        assertTrue(example.contains("exit code"))
        assertTrue(example.contains("not run"))
    }

    @Test
    fun `it does not claim the model has been trained`() {
        val example = requireNotNull(TrajectoryExamples.forKind(TaskPlanner.Kind.EDIT))
        assertFalse(example.contains("trained"))
        assertFalse(example.contains("dataset"))
    }
}
