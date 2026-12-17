package dev.localmind.inference

import org.junit.Assert.assertTrue
import org.junit.Test

class TokenCounterTest {

    @Test
    fun `the estimator never returns zero for non empty text`() {
        assertTrue(TokenCounter.estimate("a") >= 1)
    }

    @Test
    fun `the estimator is conservative for English`() {
        val text = "The quick brown fox jumps over the lazy dog. ".repeat(10)
        // ~450 chars / 4 ≈ 112 real tokens; the estimator must not undercount.
        assertTrue(TokenCounter.estimate(text) >= 112)
    }

    @Test
    fun `the estimator is conservative for Devanagari`() {
        val text = "मुझे कल का मौसम बताओ। ".repeat(10)
        assertTrue(TokenCounter.estimate(text) >= 60)
    }

    @Test
    fun `the exact counter is used when it works`() {
        val counter = TokenCounter { 42 }
        assertTrue(counter.count("anything") == 42)
    }

    @Test
    fun `the counter falls back when the engine cannot count`() {
        val counter = TokenCounter { -1 }
        val (tokens, exact) = counter.countWithSource("hello world")
        assertTrue(!exact)
        assertTrue(tokens > 0)
    }
}
