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
        val chunks = parser.feed(" <think>the user wants a list</think>Here it is") + parser.flush()
        val reasoning = chunks.filterIsInstance<Chunk.Reasoning>().joinToString("") { it.text }
        val text = chunks.filterIsInstance<Chunk.Token>().joinToString("") { it.text }
        assertEquals("the user wants a list", reasoning)
        assertEquals("Here it is", text)
    }

    @Test
    fun `a tag split across tokens is held back, not printed`() {
        val parser = ChatStreamParser()
        val chunks = mutableListOf<Chunk>()
        // The tags arrive in pieces, as a real tokenizer sends them.
        for (piece in listOf("<", "think", ">", "reasoning", "<", "/", "think", ">", "answer")) {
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

    @Test
    fun `a tool call that follows prose in the same piece is still a tool call`() {
        val parser = ChatStreamParser()
        val chunks = parser.feed(
            """Let me read it.<tool_call>{"name": "fs_read", "arguments": {"path": "notes/q3.md"}}</tool_call>""",
        ) + parser.flush()
        val call = chunks.filterIsInstance<Chunk.ToolCall>().single()
        assertEquals("fs_read", call.name)
        assertTrue(call.argumentsJson.contains("notes/q3.md"))
        val text = chunks.filterIsInstance<Chunk.Token>().joinToString("") { it.text }
        assertEquals("Let me read it.", text)
    }

    @Test
    fun `a think block that follows prose in the same piece is reasoning, not text`() {
        val parser = ChatStreamParser()
        val chunks = parser.feed("Sure.<think>let me think</think>Here it is") + parser.flush()
        val reasoning = chunks.filterIsInstance<Chunk.Reasoning>().joinToString("") { it.text }
        val text = chunks.filterIsInstance<Chunk.Token>().joinToString("") { it.text }
        assertEquals("let me think", reasoning)
        assertEquals("Sure.Here it is", text)
    }
}
