package dev.localmind.data

import dev.localmind.data.model.ContentRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Resume integrity: the offset in a 206 response is checked, not assumed.
 */
class ContentRangeTest {

    @Test
    fun `a normal range is parsed`() {
        val range = ContentRange.parse("bytes 100-999/1000")
        assertEquals(100L, range!!.start)
        assertEquals(999L, range.end)
        assertEquals(1000L, range.total)
        assertEquals(900L, range.length)
    }

    @Test
    fun `an unknown total is -1, not a crash`() {
        val range = ContentRange.parse("bytes 0-499/*")
        assertEquals(0L, range!!.start)
        assertEquals(-1L, range.total)
    }

    @Test
    fun `a missing header is null`() {
        assertNull(ContentRange.parse(null))
    }

    @Test
    fun `a malformed header is null`() {
        assertNull(ContentRange.parse("bytes abc-def/1000"))
        assertNull(ContentRange.parse("nonsense"))
        assertNull(ContentRange.parse(""))
    }

    @Test
    fun `an inverted range is rejected`() {
        assertNull(ContentRange.parse("bytes 500-100/1000"))
    }

    @Test
    fun `surrounding whitespace is tolerated`() {
        assertEquals(0L, ContentRange.parse("  bytes 0-9/10  ")!!.start)
    }
}
