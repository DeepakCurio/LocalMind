package dev.localmind.tools.text

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pulls the article out of a page.
 *
 * A full Readability port is more code than this app needs. The rule here is
 * simple and it works: strip the furniture, then score every block by how much
 * prose it holds minus how much link text it holds, and keep the best subtree.
 * That is what makes cbic.gov.in return its rate table instead of its nav bar.
 */
object Readability {

    data class Article(val title: String, val text: String, val wordCount: Int)

    private val noiseTags = listOf(
        "script", "style", "noscript", "iframe", "svg", "nav", "header", "footer",
        "aside", "form", "button", "select", "input", "figure",
    )

    fun parse(html: String, baseUrl: String? = null): Article {
        val doc = if (baseUrl != null) Jsoup.parse(html, baseUrl) else Jsoup.parse(html)
        val title = doc.title().ifBlank {
            doc.selectFirst("h1")?.text().orEmpty()
        }

        for (tag in noiseTags) doc.select(tag).remove()
        doc.select("[role=navigation], [role=banner], .nav, .menu, .sidebar, .cookie").remove()

        val best = bestCandidate(doc) ?: doc.body()
        val text = normalise(best?.text().orEmpty())
        return Article(title = title, text = text, wordCount = text.split(Regex("\\s+")).count { it.isNotBlank() })
    }

    private fun bestCandidate(doc: Document): Element? {
        val candidates = doc.select("article, main, [role=main], div, section")
        if (candidates.isEmpty()) return doc.body()

        var best: Element? = null
        var bestScore = 0.0
        for (element in candidates) {
            val ownText = element.ownText().length
            val textLength = element.text().length
            if (textLength < 200) continue

            val linkTextLength = element.select("a").sumOf { it.text().length }
            val paragraphBonus = element.select("p").size * 30.0
            val score = textLength + ownText * 0.5 + paragraphBonus - linkTextLength * 1.5
            val density = if (textLength > 0) score / textLength else 0.0

            if (density > 0.35 && score > bestScore) {
                bestScore = score
                best = element
            }
        }
        return best ?: doc.body()
    }

    private fun normalise(raw: String): String =
        raw.replace('\u00A0', ' ')
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()

    fun searchResults(html: String, baseUrl: String?): List<SearchHit> {
        val doc = if (baseUrl != null) Jsoup.parse(html, baseUrl) else Jsoup.parse(html)
        val out = mutableListOf<SearchHit>()

        // DuckDuckGo's HTML endpoint.
        for (result in doc.select("div.result, div.web-result")) {
            val anchor = result.selectFirst("a.result__a") ?: continue
            val href = anchor.attr("href")
            if (href.isBlank()) continue
            val snippet = result.selectFirst(".result__snippet")?.text().orEmpty()
            out += SearchHit(title = anchor.text(), url = cleanDuckDuckGoUrl(href), snippet = snippet)
        }

        // Bing's lite layout, in case the endpoint is swapped in Settings.
        if (out.isEmpty()) {
            for (item in doc.select("li.b_algo")) {
                val anchor = item.selectFirst("h2 a") ?: continue
                out += SearchHit(
                    title = anchor.text(),
                    url = anchor.attr("href"),
                    snippet = item.selectFirst("p")?.text().orEmpty(),
                )
            }
        }
        return out
    }

    private fun cleanDuckDuckGoUrl(href: String): String {
        val marker = "uddg="
        val index = href.indexOf(marker)
        if (index < 0) return href
        val encoded = href.substring(index + marker.length).substringBefore('&')
        return runCatching { java.net.URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(href)
    }

    data class SearchHit(val title: String, val url: String, val snippet: String)
}
