package dev.localmind.data

import dev.localmind.data.files.PathGuard
import dev.localmind.data.files.UnsafePathException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PathGuardTest {

    @Test
    fun `relative paths are split into segments`() {
        assertEquals(listOf("Documents", "GST", "return.pdf"), PathGuard.segments("Documents/GST/return.pdf"))
    }

    @Test
    fun `a leading slash does not escape`() {
        assertEquals(listOf("Download", "a.txt"), PathGuard.segments("/Download/a.txt"))
    }

    @Test
    fun `parent traversal is refused`() {
        var threw = false
        try {
            PathGuard.segments("Documents/../../etc/passwd")
        } catch (e: UnsafePathException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun `backslashes are treated as separators`() {
        assertEquals(listOf("a", "b.txt"), PathGuard.segments("a\\b.txt"))
    }

    @Test
    fun `display name is the last segment`() {
        assertEquals("q3.md", PathGuard.displayName("notes/q3.md"))
    }
}
