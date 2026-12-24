package dev.localmind.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentStateTest {

    @Test
    fun `the happy path is reachable step by step`() {
        assertTrue(AgentState.IDLE.canMoveTo(AgentState.UNDERSTAND))
        assertTrue(AgentState.UNDERSTAND.canMoveTo(AgentState.INSPECT))
        assertTrue(AgentState.INSPECT.canMoveTo(AgentState.PLAN))
        assertTrue(AgentState.PLAN.canMoveTo(AgentState.EXECUTE))
        assertTrue(AgentState.EXECUTE.canMoveTo(AgentState.VERIFY))
        assertTrue(AgentState.VERIFY.canMoveTo(AgentState.COMPLETE))
    }

    @Test
    fun `approval is only reachable from plan or execute`() {
        assertTrue(AgentState.PLAN.canMoveTo(AgentState.AWAIT_APPROVAL))
        assertTrue(AgentState.EXECUTE.canMoveTo(AgentState.AWAIT_APPROVAL))
        assertFalse(AgentState.IDLE.canMoveTo(AgentState.AWAIT_APPROVAL))
    }

    @Test
    fun `terminal states do not move`() {
        for (state in listOf(AgentState.COMPLETE, AgentState.CANCELLED, AgentState.TOOL_ERROR)) {
            assertTrue(state.isTerminal)
            assertFalse(state.canMoveTo(AgentState.EXECUTE))
        }
    }

    @Test
    fun `failure states are reported as failures`() {
        assertTrue(AgentState.BUDGET_EXCEEDED.isFailure)
        assertTrue(AgentState.BLOCKED_BY_PERMISSION.isFailure)
        assertFalse(AgentState.COMPLETE.isFailure)
    }

    @Test
    fun `a budget can run out before the first round, and a failure state cannot be verified`() {
        // The round budget is checked before the first EXECUTE, so the loop is
        // still in PLAN when it runs out.
        assertTrue(AgentState.PLAN.canMoveTo(AgentState.BUDGET_EXCEEDED))
        assertFalse(AgentState.MODEL_ERROR.canMoveTo(AgentState.VERIFY))
        assertFalse(AgentState.TOOL_ERROR.canMoveTo(AgentState.VERIFY))
        assertFalse(AgentState.BUDGET_EXCEEDED.canMoveTo(AgentState.VERIFY))
    }
}
