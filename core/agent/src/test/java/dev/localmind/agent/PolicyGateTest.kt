package dev.localmind.agent

import dev.localmind.data.settings.AppSettings
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import kotlinx.serialization.json.JsonObject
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
        ToolSpec(name, "test tool", Schema.obj("path" to Schema.str("a path"))),
        tier,
    )

    private val gate = PolicyGate(
        ToolRegistry(
            listOf(
                tool("fs_read", Tier.AUTO),
                tool("fs_write", Tier.AUTO_WITH_UNDO),
                tool("fs_delete", Tier.CONFIRM),
                tool("code_apply", Tier.PREVIEW),
                tool("pay", Tier.AUTO),
            ),
        ),
    )

    @Test
    fun `unknown tools are denied`() {
        val decision = gate.decide(ToolCall("rm_rf", "{}"), AppSettings())
        assertTrue(decision is Decision.Deny)
    }

    @Test
    fun `invalid json asks for a retry`() {
        val decision = gate.decide(ToolCall("fs_read", "{not json"), AppSettings())
        assertTrue(decision is Decision.Retry)
    }

    @Test
    fun `auto tools run`() {
        val decision = gate.decide(ToolCall("fs_read", """{"path":"a.txt"}"""), AppSettings())
        assertTrue(decision == Decision.Allow)
    }

    @Test
    fun `writes carry an undo`() {
        val decision = gate.decide(ToolCall("fs_write", """{"path":"a.txt"}"""), AppSettings())
        assertTrue(decision == Decision.AllowWithUndo)
    }

    @Test
    fun `delete asks by default`() {
        val decision = gate.decide(ToolCall("fs_delete", """{"path":"a.txt"}"""), AppSettings())
        assertTrue(decision is Decision.AskUser)
    }

    @Test
    fun `delete can be pre-approved in settings`() {
        val decision = gate.decide(
            ToolCall("fs_delete", """{"path":"a.txt"}"""),
            AppSettings(confirmDelete = false),
        )
        assertTrue(decision == Decision.Allow)
    }

    @Test
    fun `a patch needs a preview`() {
        val decision = gate.decide(ToolCall("code_apply", """{"path":"a.kt"}"""), AppSettings())
        assertTrue(decision is Decision.ShowPreview)
    }

    @Test
    fun `path traversal is denied before the tool runs`() {
        val decision = gate.decide(
            ToolCall("fs_read", """{"path":"../../etc/passwd"}"""),
            AppSettings(),
        )
        assertTrue(decision is Decision.Deny)
    }

    @Test
    fun `payment tools are denied even at auto tier`() {
        val decision = gate.decide(ToolCall("pay", "{}"), AppSettings())
        assertTrue(decision is Decision.Deny)
    }
}
