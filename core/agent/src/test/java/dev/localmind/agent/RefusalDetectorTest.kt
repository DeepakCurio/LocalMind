package dev.localmind.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefusalDetectorTest {

    @Test
    fun `a plain refusal is caught`() {
        assertTrue(RefusalDetector.isRefusal("I cannot help with that request."))
    }

    @Test
    fun `a normal answer is not a refusal`() {
        assertFalse(RefusalDetector.isRefusal("The GST rate for that item is 18%."))
    }

    @Test
    fun `an answer that merely mentions the word later is fine`() {
        assertFalse(RefusalDetector.isRefusal("Here is the summary. I cannot find the second table."))
    }

    @Test
    fun `the retry keeps the original request`() {
        assertTrue(RefusalDetector.rephrase("summarise q3.md").contains("summarise q3.md"))
    }
}
