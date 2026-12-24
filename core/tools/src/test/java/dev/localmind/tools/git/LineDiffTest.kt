package dev.localmind.tools.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineDiffTest {

    @Test
    fun `identical text reports no changes`() {
        val result = LineDiff.diff("a\nb\n", "a\nb\n")
        assertEquals(0, result.added)
        assertEquals(0, result.removed)
        assertTrue(result.unified.contains("No changes"))
    }

    @Test
    fun `an added line is counted once`() {
        val result = LineDiff.diff("a\nb\n", "a\nb\nc\n")
        assertEquals(1, result.added)
        assertEquals(0, result.removed)
        assertTrue(result.unified.contains("+c"))
    }

    @Test
    fun `a removed line is counted once`() {
        val result = LineDiff.diff("a\nb\nc\n", "a\nc\n")
        assertEquals(0, result.added)
        assertEquals(1, result.removed)
        assertTrue(result.unified.contains("-b"))
    }

    @Test
    fun `blob sha matches git's own id for empty content`() {
        // sha1("blob 0\0") — the well-known empty blob id.
        assertEquals("e69de29bb2d1d6434b8b29ae775ad8c2e48c5391", GitRepository.blobSha(ByteArray(0)))
    }

    @Test
    fun `blob sha matches git's id for a known string`() {
        // sha1("blob 6\0hello\n")
        assertEquals("ce013625030ba8dba906f756967f9e9ca394464a", GitRepository.blobSha("hello\n".toByteArray()))
    }
}
