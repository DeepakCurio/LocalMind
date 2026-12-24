package dev.localmind.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat's Markdown parser.
 *
 * It exists because the model writes fenced code and tables, and the UI used to
 * print them raw. The cases that matter are the ugly ones: a fence that has not
 * closed yet because the answer is still streaming, a pipe inside a code block,
 * and a `|` that is not a table.
 */
class MarkdownTest {

    @Test
    fun `a fenced block becomes one code block with its language`() {
        val blocks = Markdown.parse(
            """
            Here is the file.

            ```kotlin
            fun main() {
                println("hi")
            }
            ```

            That is all.
            """.trimIndent(),
        )

        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is MdBlock.Paragraph)
        val code = blocks[1] as MdBlock.Code
        assertEquals("kotlin", code.language)
        assertEquals("fun main() {\n    println(\"hi\")\n}", code.code)
        assertTrue(blocks[2] is MdBlock.Paragraph)
    }

    @Test
    fun `an unclosed fence is still code, because the answer is streaming`() {
        val blocks = Markdown.parse(
            """
            Writing it now:

            ```python
            def train():
                for step in range(10):
            """.trimIndent(),
        )

        assertEquals(2, blocks.size)
        val code = blocks[1] as MdBlock.Code
        assertEquals("python", code.language)
        assertEquals("def train():\n    for step in range(10):", code.code)
    }

    @Test
    fun `a table needs a separator row and keeps its cells`() {
        val blocks = Markdown.parse(
            """
            | Quant | Size | Fit |
            |---|---|---|
            | Q4_K_M | 1.19 GB | default |
            | Q8_0 | 1.87 GB | too big |
            """.trimIndent(),
        )

        val table = blocks.single() as MdBlock.Table
        assertEquals(listOf("Quant", "Size", "Fit"), table.header)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("Q8_0", "1.87 GB", "too big"), table.rows[1])
    }

    @Test
    fun `pipes without a separator are a paragraph, not a table`() {
        val blocks = Markdown.parse("a | b | c")
        assertEquals(1, blocks.size)
        assertTrue(blocks.single() is MdBlock.Paragraph)
    }

    @Test
    fun `a pipe inside a code block does not start a table`() {
        val blocks = Markdown.parse(
            """
            ```bash
            grep -E "a|b" file.txt
            ```
            """.trimIndent(),
        )

        val code = blocks.single() as MdBlock.Code
        assertTrue(code.code.contains("a|b"))
    }

    @Test
    fun `headings, bullets and ordered lists are separated`() {
        val blocks = Markdown.parse(
            """
            ## Result

            - first
            - second

            1. one
            2. two
            """.trimIndent(),
        )

        assertTrue(blocks[0] is MdBlock.Heading)
        assertEquals(2, (blocks[0] as MdBlock.Heading).level)
        assertEquals(listOf("first", "second"), (blocks[1] as MdBlock.Bullets).items)
        assertEquals(listOf("one", "two"), (blocks[2] as MdBlock.Ordered).items)
    }

    @Test
    fun `a long answer keeps every line`() {
        val body = (1..400).joinToString("\n") { "line $it" }
        val blocks = Markdown.parse("```\n$body\n```")
        val code = blocks.single() as MdBlock.Code
        assertEquals(400, code.code.lines().size)
        assertTrue(code.code.endsWith("line 400"))
    }

    @Test
    fun `inline code and bold are marked up, a lone asterisk is not`() {
        val styled = inline("Use `contextBudget / 2` and **never** 2 * 3")
        val text = styled.text

        assertEquals("Use contextBudget / 2 and never 2 * 3", text)
        assertTrue(
            "the code span must carry a monospace span",
            styled.spanStyles.any { it.item.fontFamily != null },
        )
        assertTrue(
            "bold must carry a weight span",
            styled.spanStyles.any { it.item.fontWeight != null },
        )
    }

    @Test
    fun `two asterisks around a number are multiplication, not italics`() {
        // "2 * 3 * 4" used to render as "2 " + italic " 3 " + " 4".
        val styled = inline("2 * 3 * 4")
        assertEquals("2 * 3 * 4", styled.text)
        assertTrue(
            "no span may be styled as emphasis",
            styled.spanStyles.none { it.item.fontStyle != null },
        )
    }

    @Test
    fun `real italics still work`() {
        val styled = inline("this is *emphasised* text")
        assertEquals("this is emphasised text", styled.text)
        assertTrue(styled.spanStyles.any { it.item.fontStyle != null })
    }

    @Test
    fun `empty text produces no blocks`() {
        assertTrue(Markdown.parse("").isEmpty())
    }
}
