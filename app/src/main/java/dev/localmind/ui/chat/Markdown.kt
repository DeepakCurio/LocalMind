package dev.localmind.ui.chat

/**
 * A small, deliberately incomplete Markdown parser.
 *
 * The chat used to render the model's answer as one `Text`. That is fine for a
 * sentence and useless for what this app actually produces: fenced code blocks
 * with no way to copy them, and tables that arrived as pipes.
 *
 * What it understands — and nothing else:
 *
 *   ```lang … ```   fenced code, closed or still streaming
 *   | a | b |       a table with a |---|---| separator row
 *   # … ######      headings
 *   - * +  and 1.   lists
 *   > …             quotes
 *   ---             a rule
 *   `code`, **bold**, *italic*   inline
 *
 * Unclosed fences are treated as code to the end of the text, because a stream
 * that has not finished yet is the normal case here, not an error.
 */
sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Bullets(val items: List<String>) : MdBlock
    data class Ordered(val items: List<String>) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data object Rule : MdBlock
}

object Markdown {

    private val heading = Regex("""^(#{1,6})\s+(.*)$""")
    private val bullet = Regex("""^[-*+]\s+(.*)$""")
    private val ordered = Regex("""^\d+[.)]\s+(.*)$""")
    private val rule = Regex("""^(-{3,}|\*{3,}|_{3,})$""")
    private val fence = Regex("""^```(.*)$""")
    private val tableSeparator = Regex("""^\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?$""")

    fun parse(source: String): List<MdBlock> {
        val blocks = mutableListOf<MdBlock>()
        val lines = source.replace("\r\n", "\n").split('\n')
        var i = 0

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Fenced code — including a fence that never closes.
            val fenceMatch = fence.matchEntire(trimmed)
            if (fenceMatch != null) {
                val language = fenceMatch.groupValues[1].trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                // Skip the closing fence when there is one.
                if (i < lines.size) i++
                blocks += MdBlock.Code(language, code.toString())
                continue
            }

            if (trimmed.isEmpty()) {
                i++
                continue
            }

            // Table: a pipe row followed by a separator row.
            if (trimmed.contains('|') && i + 1 < lines.size &&
                tableSeparator.matches(lines[i + 1].trim())
            ) {
                val header = cells(trimmed)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                    rows += cells(lines[i].trim())
                    i++
                }
                blocks += MdBlock.Table(header, rows)
                continue
            }

            val headingMatch = heading.matchEntire(trimmed)
            if (headingMatch != null) {
                blocks += MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim())
                i++
                continue
            }

            if (rule.matches(trimmed)) {
                blocks += MdBlock.Rule
                i++
                continue
            }

            if (bullet.matches(trimmed)) {
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val m = bullet.matchEntire(lines[i].trim()) ?: break
                    items += m.groupValues[1]
                    i++
                }
                blocks += MdBlock.Bullets(items)
                continue
            }

            if (ordered.matches(trimmed)) {
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val m = ordered.matchEntire(lines[i].trim()) ?: break
                    items += m.groupValues[1]
                    i++
                }
                blocks += MdBlock.Ordered(items)
                continue
            }

            if (trimmed.startsWith(">")) {
                val quote = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quote += lines[i].trim().removePrefix(">").trim()
                    i++
                }
                blocks += MdBlock.Quote(quote.joinToString(" "))
                continue
            }

            // Paragraph: until a blank line or the start of another block.
            val paragraph = mutableListOf<String>()
            while (i < lines.size) {
                val current = lines[i].trim()
                if (current.isEmpty()) break
                if (fence.matches(current)) break
                if (heading.matches(current)) break
                if (bullet.matches(current) || ordered.matches(current)) break
                if (current.startsWith(">")) break
                if (rule.matches(current)) break
                if (current.contains('|') && i + 1 < lines.size &&
                    tableSeparator.matches(lines[i + 1].trim())
                ) {
                    break
                }
                paragraph += current
                i++
            }
            if (paragraph.isNotEmpty()) {
                blocks += MdBlock.Paragraph(paragraph.joinToString(" "))
            }
        }
        return blocks
    }

    private fun cells(row: String): List<String> =
        row.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }
}
