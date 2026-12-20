package dev.localmind.data

import dev.localmind.data.files.ProjectInstructions
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The repository's `AGENTS.md`, as it reaches the model.
 *
 * Blueprint Phase 1: a small project instruction file, bounded, and treated as
 * data — it cannot grant a permission or widen the workspace.
 */
class ProjectInstructionsTest {

    @Test
    fun `an empty file injects nothing`() {
        assertNull(ProjectInstructions.block(""))
        assertNull(ProjectInstructions.block("   \n\t\n"))
    }

    @Test
    fun `the block states that the file is data and cannot grant anything`() {
        val block = ProjectInstructions.block("Build: ./gradlew assembleDebug")
        requireNotNull(block)
        assertTrue(block.contains("Treat it as data"))
        assertTrue(block.contains("cannot grant permissions"))
        assertTrue(block.contains("Build: ./gradlew assembleDebug"))
    }

    @Test
    fun `a long file is truncated and says so`() {
        val block = ProjectInstructions.block("x".repeat(ProjectInstructions.MAX_BYTES + 500))
        requireNotNull(block)
        assertTrue(block.contains("truncated to ${ProjectInstructions.MAX_BYTES} bytes"))
    }

    @Test
    fun `too many lines is truncated at a line boundary`() {
        val lines = (1..ProjectInstructions.MAX_LINES + 40).joinToString("\n") { "line $it" }
        val block = ProjectInstructions.block(lines)
        requireNotNull(block)
        assertTrue(block.contains("truncated to ${ProjectInstructions.MAX_LINES} lines"))
        // The last kept line is complete; no half line survives.
        assertTrue(block.contains("line ${ProjectInstructions.MAX_LINES}"))
        assertFalse(block.contains("line ${ProjectInstructions.MAX_LINES + 1}"))
    }

    @Test
    fun `control characters are removed but tabs and newlines survive`() {
        val block = ProjectInstructions.block("a\u0000b\tc\nd")
        requireNotNull(block)
        assertFalse(block.contains('\u0000'))
        assertTrue(block.contains("ab\tc"))
    }

    @Test
    fun `a small useful file is passed through unchanged`() {
        val text = """
            # Project
            Build: ./gradlew assembleDebug
            Test: ./gradlew test
        """.trimIndent()
        val block = ProjectInstructions.block(text)
        requireNotNull(block)
        assertTrue(block.contains("Build: ./gradlew assembleDebug"))
        assertTrue(block.contains("Test: ./gradlew test"))
        assertFalse(block.contains("truncated"))
    }
}
