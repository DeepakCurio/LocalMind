package dev.localmind.inference

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Turns the model's raw token stream into typed chunks.
 *
 * Qwen3.5 emits two things inline that the UI must not show as prose:
 * a ` thinking...</think>` block, and `<tool_call>{json}</tool_call>` blocks.
 * Both can be split across token boundaries at any byte, so this parser holds
 * back an incomplete tag and waits for the rest instead of guessing.
 */
class ChatStreamParser {

    private enum class Mode { TEXT, THINKING, TOOL }

    private val buffer = StringBuilder()
    private var mode = Mode.TEXT

    fun feed(piece: String): List<Chunk> {
        buffer.append(piece)
        val out = mutableListOf<Chunk>()

        loop@ while (true) {
            when (mode) {
                Mode.TEXT -> {
                    // Some templates emit " <think>". The space belongs to the
                    // tag: emitting it as answer text would split the tag and
                    // leave "<think" unmatched.
                    if (buffer.length > 1 && buffer[0] == ' ' &&
                        (buffer.substring(1).startsWith(OPEN_THINK) ||
                            buffer.substring(1).startsWith(OPEN_TOOL))
                    ) {
                        buffer.delete(0, 1)
                    }
                    if (buffer.startsWith(OPEN_THINK)) {
                        buffer.delete(0, OPEN_THINK.length)
                        mode = Mode.THINKING
                        continue@loop
                    }
                    if (buffer.startsWith(OPEN_TOOL)) {
                        buffer.delete(0, OPEN_TOOL.length)
                        mode = Mode.TOOL
                        continue@loop
                    }

                    val lt = buffer.indexOf('<')
                    if (lt < 0) {
                        if (buffer.isNotEmpty()) {
                            out += Chunk.Token(buffer.toString())
                            buffer.setLength(0)
                        }
                        break@loop
                    }
                    if (lt > 0) {
                        out += Chunk.Token(buffer.substring(0, lt))
                        buffer.delete(0, lt)
                        // The prose is gone; what is left starts with '<' and may be
                        // a complete tag ("text<tool_call>{...}"). Go back to the top
                        // so the tag checks above run on it — falling through here
                        // treated the tag as a literal '<' and the tool call was
                        // printed as prose instead of being parsed.
                        continue@loop
                    }
                    // Buffer now starts with '<' but is not a complete tag.
                    if (couldBecomeTag(buffer)) {
                        break@loop // wait for more bytes
                    }
                    // A literal '<' in the answer text.
                    out += Chunk.Token("<")
                    buffer.delete(0, 1)
                }

                Mode.THINKING -> {
                    val end = buffer.indexOf(CLOSE_THINK)
                    if (end < 0) {
                        // Emit everything except a possible partial close tag.
                        val keep = partialSuffixLength(buffer, CLOSE_THINK)
                        val emit = buffer.length - keep
                        if (emit > 0) {
                            out += Chunk.Reasoning(buffer.substring(0, emit))
                            buffer.delete(0, emit)
                        }
                        break@loop
                    }
                    if (end > 0) out += Chunk.Reasoning(buffer.substring(0, end))
                    buffer.delete(0, end + CLOSE_THINK.length)
                    mode = Mode.TEXT
                }

                Mode.TOOL -> {
                    val end = buffer.indexOf(CLOSE_TOOL)
                    if (end < 0) break@loop // wait for the closing tag
                    val json = buffer.substring(0, end)
                    buffer.delete(0, end + CLOSE_TOOL.length)
                    mode = Mode.TEXT
                    parseToolCall(json)?.let { out += it }
                }
            }
        }
        return out
    }

    /** Emit whatever is still buffered. Call once the stream ends. */
    fun flush(): List<Chunk> {
        val out = mutableListOf<Chunk>()
        if (buffer.isEmpty()) return out
        val text = buffer.toString()
        buffer.setLength(0)
        when (mode) {
            Mode.TEXT -> out += Chunk.Token(text)
            Mode.THINKING -> out += Chunk.Reasoning(text)
            Mode.TOOL -> parseToolCall(text)?.let { out += it }
        }
        return out
    }

    /** True if the text so far contains a completed tool call, i.e. the model
     *  wants to act rather than answer. */
    fun sawToolCall(chunks: List<Chunk>): Boolean = chunks.any { it is Chunk.ToolCall }

    private fun parseToolCall(raw: String): Chunk.ToolCall? {
        val trimmed = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        if (trimmed.isEmpty()) return null
        return try {
            val element = Json.parseToJsonElement(trimmed)
            val obj = element.jsonObject
            val name = obj["name"]?.jsonPrimitive?.contentOrNull
                ?: obj["tool"]?.jsonPrimitive?.contentOrNull
                ?: return null
            val args = obj["arguments"] ?: obj["parameters"] ?: obj["args"] ?: JsonObject(emptyMap())
            Chunk.ToolCall(name, args.toString())
        } catch (t: Throwable) {
            // Malformed JSON is a model failure, not a crash: the loop feeds the
            // error back and asks again.
            Chunk.ToolCall("__invalid__", trimmed)
        }
    }

    private fun couldBecomeTag(text: CharSequence): Boolean {
        if (text.length >= OPEN_THINK.length && text.length >= OPEN_TOOL.length) return false
        val value = text.toString()
        return OPEN_THINK.startsWith(value) || OPEN_TOOL.startsWith(value)
    }

    private fun partialSuffixLength(text: CharSequence, tag: String): Int {
        val max = minOf(tag.length - 1, text.length)
        for (n in max downTo 1) {
            if (text.substring(text.length - n).toString() == tag.substring(0, n)) return n
        }
        return 0
    }

    private companion object {
        const val OPEN_THINK = "<think>"
        const val CLOSE_THINK = "</think>"
        const val OPEN_TOOL = "<tool_call>"
        const val CLOSE_TOOL = "</tool_call>"
    }
}
