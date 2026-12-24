package dev.localmind.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetManagerTest {

    @Test
    fun `rounds are capped`() {
        val budget = BudgetManager(maxRounds = 3)
        repeat(3) { assertTrue(budget.beginRound() is BudgetManager.Grant.Allowed) }
        assertTrue(budget.beginRound() is BudgetManager.Grant.Exhausted)
    }

    @Test
    fun `retries per tool are capped`() {
        val budget = BudgetManager(maxRounds = 5, maxRetriesPerTool = 2)
        assertTrue(budget.allowRetry("fs_read", "fp1"))
        assertTrue(budget.allowRetry("fs_read", "fp1"))
        assertFalse(budget.allowRetry("fs_read", "fp1"))
    }

    @Test
    fun `a different call gets its own retry budget`() {
        val budget = BudgetManager(maxRounds = 5, maxRetriesPerTool = 1)
        assertTrue(budget.allowRetry("fs_read", "fp1"))
        assertTrue(budget.allowRetry("fs_read", "fp2"))
    }

    @Test
    fun `output budget stops new tool calls`() {
        val budget = BudgetManager(maxRounds = 10, maxOutputBytes = 1000)
        budget.recordOutput(1200)
        assertTrue(budget.beginToolCall() is BudgetManager.Grant.Exhausted)
    }
}
