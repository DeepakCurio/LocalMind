package dev.localmind.agent

import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallValidatorTest {

    private val tool = object : Tool {
        override val tier = Tier.AUTO_READ
        override val spec = ToolSpec(
            name = "fs_read",
            description = "read",
            schemaJson = Schema.obj(
                "path" to Schema.str("file"),
                "start_line" to Schema.int("first line", minimum = 1),
                "mode" to Schema.str("how", enum = listOf("read", "write")),
                "flag" to Schema.bool("a flag"),
                required = listOf("path"),
            ),
        )

        override suspend fun run(args: JsonObject) = ToolResult(true, "ok", "ok")
    }

    private val validator = ToolCallValidator()

    @Test
    fun `a valid call passes`() {
        assertTrue(validator.validate(tool, """{"path":"a.kt","start_line":3}""") is ToolCallValidator.Verdict.Valid)
    }

    @Test
    fun `missing required argument is rejected`() {
        assertTrue(validator.validate(tool, """{"start_line":3}""") is ToolCallValidator.Verdict.Invalid)
    }

    @Test
    fun `unknown argument is rejected`() {
        assertTrue(
            validator.validate(tool, """{"path":"a.kt","rm":"-rf"}""") is ToolCallValidator.Verdict.Invalid,
        )
    }

    @Test
    fun `wrong type is rejected`() {
        assertTrue(validator.validate(tool, """{"path":42}""") is ToolCallValidator.Verdict.Invalid)
    }

    @Test
    fun `out of range integer is rejected`() {
        assertTrue(validator.validate(tool, """{"path":"a.kt","start_line":0}""") is ToolCallValidator.Verdict.Invalid)
    }

    @Test
    fun `a value outside the enum is rejected`() {
        assertTrue(validator.validate(tool, """{"path":"a.kt","mode":"delete"}""") is ToolCallValidator.Verdict.Invalid)
    }

    @Test
    fun `non json is rejected`() {
        assertTrue(validator.validate(tool, "{not json") is ToolCallValidator.Verdict.Invalid)
    }

    @Test
    fun `oversized arguments are rejected`() {
        val huge = """{"path":"${"a".repeat(20_000)}"}"""
        assertTrue(validator.validate(tool, huge) is ToolCallValidator.Verdict.Invalid)
    }
}
