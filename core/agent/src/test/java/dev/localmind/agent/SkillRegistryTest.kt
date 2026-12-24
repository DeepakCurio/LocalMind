package dev.localmind.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Blueprint §12: a skill is a procedure loaded only when the task matches, and it
 * cannot carry a permission of its own.
 */
class SkillRegistryTest {

    @Test
    fun `a bug report selects the debugging procedure`() {
        val skill = SkillRegistry.select("The build fails with a NullPointerException", TaskPlanner.Kind.EDIT)
        assertNotNull(skill)
        assertEquals("systematic-debugging", skill?.id)
    }

    @Test
    fun `a hinglish bug report selects it too`() {
        val skill = SkillRegistry.select("Code mein galti hai, error aa raha hai", TaskPlanner.Kind.EXPLAIN)
        assertEquals("systematic-debugging", skill?.id)
    }

    @Test
    fun `a review request selects the review procedure`() {
        val skill = SkillRegistry.select("Review this diff please", TaskPlanner.Kind.EXPLAIN)
        assertEquals("code-review", skill?.id)
    }

    @Test
    fun `a security question selects the security procedure`() {
        val skill = SkillRegistry.select("Check this for SQL injection", TaskPlanner.Kind.EXPLAIN)
        assertEquals("security-audit", skill?.id)
    }

    @Test
    fun `a test first request selects the TDD procedure`() {
        val skill = SkillRegistry.select("Add tests first for this behavior", TaskPlanner.Kind.EDIT)
        assertEquals("test-driven-development", skill?.id)
    }

    @Test
    fun `a technical research request selects source verification`() {
        val skill = SkillRegistry.select("Research the latest docs and verify API behavior", TaskPlanner.Kind.RESEARCH)
        assertEquals("technical-research", skill?.id)
    }

    @Test
    fun `a repository exploration request selects the map procedure`() {
        val skill = SkillRegistry.select("Explore the repository structure and find the entry point", TaskPlanner.Kind.GENERAL)
        assertEquals("repository-exploration", skill?.id)
    }

    @Test
    fun `trigger matching does not activate inside a larger unrelated word`() {
        assertNull(SkillRegistry.select("This is a good testability discussion", TaskPlanner.Kind.EDIT))
    }

    @Test
    fun `an ordinary request gets no procedure`() {
        assertNull(SkillRegistry.select("Write a Kotlin data class for a user", TaskPlanner.Kind.EDIT))
    }

    @Test
    fun `selection is deterministic`() {
        val prompt = "why does this crash"
        assertEquals(
            SkillRegistry.select(prompt, TaskPlanner.Kind.EDIT)?.id,
            SkillRegistry.select(prompt, TaskPlanner.Kind.EDIT)?.id,
        )
    }

    @Test
    fun `the block names the procedure and does not claim authority`() {
        val skill = SkillRegistry.all.first()
        val block = SkillRegistry.block(skill)
        assertTrue(block.contains(skill.id))
        assertTrue(block.contains("Follow it"))
        // It is a procedure, not a permission grant.
        assertFalse(block.contains("you may"))
    }

    @Test
    fun `every procedure is pinned to the app and uses no tools or network`() {
        val manifest = SkillRegistry.manifest()
        assertEquals(SkillRegistry.all.size, manifest.size)
        assertTrue(SkillRegistry.all.map { it.id }.containsAll(listOf(
            "systematic-debugging",
            "test-driven-development",
            "code-review",
            "security-audit",
            "technical-research",
            "repository-exploration",
        )))
        for (line in manifest) {
            assertTrue(line.contains("source=built-into-app"))
            assertTrue(line.contains("network=false"))
            assertTrue(line.contains("tools=none"))
        }
    }
}
