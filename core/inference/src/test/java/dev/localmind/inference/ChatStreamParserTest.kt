package dev.localmind.inference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStreamParserTest {

    @Test
    fun `plain text passes through unchanged`() {
        val parser = ChatStreamParser()
        val out = parser.feed("Hello there") + parser.flush()
        assertEquals("Hello there", out.filterIsInstance<Chunk.Token>().joinToString("") { it.text })
    }

    @Test
    fun `reasoning is separated from the answer`() {
        val parser = ChatStreamParser()
        val chunks = parser.feed(" thinkingthe user wants a list</think>Here it is") + parser.flush()
        val reasoning = chunks.filterIsInstance<Chunk.Reasoning>().joinToString("") { it.text }
        val text = chunks.filterIsInstance<Chunk.Token>().joinToString("") { it.text }
        assertEquals("the user wants a list", reasoning)
        assertEquals("Here it is", text)
    }

    @Test
    fun `a tag split across tokens is held back, not printed`() {
        val parser = ChatStreamParser()
        val chunks = mutableListOf<Chunk>()
        // "</think>" arrives one character at a time, as a real tokenizer would send it.
        for (piece in listOf("thinking", "<", "/", "think", ">", "answer")) {
            chunks += parser.feed(piece)
        }
        chunks += parser.flush()
        val text = chunks.filterIsInstance<Chunk.Token>().joinToString("") { it.text }
        assertEquals("answer", text)
        assertTrue(chunks.none { it is Chunk.Token && it.text.contains("think") })
    }

    @Test
    fun `tool call is parsed into name and arguments`() {
        val parser = ChatStreamParser()
        val chunks = parser.feed(
            """<tool_call>{"name": "fs_read", "arguments": {"path": "notes/q3.md"}}</tool_call>""",
        ) + parser.flush()
        val call = chunks.filterIsInstance<Chunk.ToolCall>().single()
        assertEquals("fs_read", call.name)
        assertTrue(call.argumentsJson.contains("notes/q3.md"))
    }

    @Test
    fun `a literal angle bracket in prose is not swallowed`() {
        val parser = ChatStreamParser()
        val chunks = parser.feed("x < 5 and y > 2") + parser.flush()
        val text = chunks.filterIsInstance<Chunk.Token>().joinToString("") { it.text }
        assertEquals("x < 5 and y > 2", text)
    }
}
