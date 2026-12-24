package dev.localmind.agent

import dev.localmind.data.settings.AppSettings
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.ApprovalTokenStore
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyGateTest {

    private class FakeTool(
        override val spec: ToolSpec,
        override val tier: Tier,
    ) : Tool {
        override suspend fun run(args: JsonObject) = ToolResult(true, "ok", "ok")
    }

    private fun tool(name: String, tier: Tier) = FakeTool(
        ToolSpec(name, "test", Schema.obj("path" to Schema.str("a path"))),
        tier,
    )

    private val gate = PolicyGate(ApprovalTokenStore())

    private val read = tool("fs_read", Tier.AUTO_READ)
    private val write = tool("fs_write", Tier.APPROVAL_WRITE)
    private val delete = tool("fs_delete", Tier.HIGH_RISK)
    private val exec = tool("run_tests", Tier.CONFIRM_EXECUTION)
    private val web = tool("web_open", Tier.NETWORK_READ)
    private val pay = tool("pay", Tier.AUTO_READ)

    private fun call(name: String, path: String? = null): Pair<ToolCall, JsonObject> {
        val args = if (path != null) buildJsonObject { put("path", path) } else buildJsonObject { }
        return ToolCall(name, args.toString()) to args
    }

    @Test
    fun `unknown tools are denied`() {
        val (c, a) = call("rm_rf")
        assertTrue(gate.decide(null, c, a, AppSettings()) is PolicyGate.Decision.Deny)
    }

    @Test
    fun `reads are allowed`() {
        val (c, a) = call("fs_read", "a.kt")
        assertTrue(gate.decide(read, c, a, AppSettings()) == PolicyGate.Decision.Allow)
    }

    @Test
    fun `writes ask by default`() {
        val (c, a) = call("fs_write", "a.kt")
        assertTrue(gate.decide(write, c, a, AppSettings()) is PolicyGate.Decision.AskUser)
    }

    @Test
    fun `writes can be narrowed by the auto-write policy`() {
        val (c, a) = call("fs_write", "src/a.kt")
        val decision = gate.decide(write, c, a, AppSettings(allowAutoWrite = true))
        assertTrue(decision == PolicyGate.Decision.Allow)
    }

    @Test
    fun `auto-write never covers secrets or git internals`() {
        val settings = AppSettings(allowAutoWrite = true)
        val (secret, secretArgs) = call("fs_write", ".env")
        assertTrue(gate.decide(write, secret, secretArgs, settings) is PolicyGate.Decision.AskUser)

        val (gitFile, gitArgs) = call("fs_write", ".git/config")
        assertTrue(gate.decide(write, gitFile, gitArgs, settings) is PolicyGate.Decision.AskUser)
    }

    @Test
    fun `delete always asks`() {
        val (c, a) = call("fs_delete", "a.kt")
        assertTrue(gate.decide(delete, c, a, AppSettings()) is PolicyGate.Decision.AskUser)
    }

    @Test
    fun `execution asks`() {
        val (c, a) = call("run_tests")
        assertTrue(gate.decide(exec, c, a, AppSettings()) is PolicyGate.Decision.AskUser)
    }

    @Test
    fun `network tools are denied while internet is off`() {
        val (c, a) = call("web_open")
        assertTrue(gate.decide(web, c, a, AppSettings()) is PolicyGate.Decision.Deny)
    }

    @Test
    fun `network tools run when the user enabled it`() {
        val (c, a) = call("web_open")
        assertTrue(gate.decide(web, c, a, AppSettings(allowNetwork = true)) == PolicyGate.Decision.Allow)
    }

    @Test
    fun `path traversal is denied before the tool runs`() {
        val (c, a) = call("fs_read", "../../etc/passwd")
        assertTrue(gate.decide(read, c, a, AppSettings()) is PolicyGate.Decision.Deny)
    }

    @Test
    fun `payment tools are denied even at auto tier`() {
        val (c, a) = call("pay")
        assertTrue(gate.decide(pay, c, a, AppSettings()) is PolicyGate.Decision.Deny)
    }
}
