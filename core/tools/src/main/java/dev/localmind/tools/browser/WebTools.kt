package dev.localmind.tools.browser

import dev.localmind.data.settings.SettingsRepository
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Args
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import dev.localmind.tools.ToolUnavailableException
import dev.localmind.tools.text.Readability
import dev.localmind.tools.text.TextExtract
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Web research. Separate from browser automation on purpose: these tools only
 * read, they never click or submit, and every answer carries its source and
 * retrieval time so the model can cite it.
 */
private suspend fun requireNetwork(settings: SettingsRepository) {
    if (!settings.current().allowNetwork) {
        throw ToolUnavailableException(
            "Internet access is off. The user can enable it in Settings → Internet.",
        )
    }
}

class WebSearchTool(
    private val settings: SettingsRepository,
    private val fetcher: SafeFetcher,
) : Tool {
    override val tier = Tier.NETWORK_READ
    override val spec = ToolSpec(
        name = "web_search",
        description = "Search the web. Returns titles, URLs and snippets with a retrieval time.",
        schemaJson = Schema.obj(
            "query" to Schema.str("What to search for"),
            required = listOf("query"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetwork(settings)
        val query = Args.requiredString(args, "query")
        val endpoint = settings.current().searchEndpoint
        val url = endpoint + URLEncoder.encode(query, "UTF-8")

        return when (val result = fetcher.get(url)) {
            is SafeFetcher.Result.Blocked -> ToolResult.error(result.reason, ErrorCode.BLOCKED)
            is SafeFetcher.Result.Failed -> ToolResult.error(result.message, ErrorCode.UNAVAILABLE)
            is SafeFetcher.Result.Ok -> {
                val hits = Readability.searchResults(result.page.body, result.page.finalUrl).take(6)
                if (hits.isEmpty()) {
                    return ToolResult(true, "No results for \"$query\"", "The search returned no results.")
                }
                val stamp = isoTime(result.page.retrievedAt)
                val body = buildString {
                    appendLine("Search: \"$query\" — retrieved $stamp")
                    hits.forEachIndexed { index, hit ->
                        appendLine("${index + 1}. ${hit.title}")
                        appendLine("   ${hit.url}")
                        appendLine("   ${hit.snippet.take(240)}")
                    }
                }
                ToolResult(true, "${hits.size} results for \"$query\"", body)
            }
        }
    }

    private fun isoTime(at: Long) =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH).format(Date(at))
}

class WebOpenTool(
    private val settings: SettingsRepository,
    private val fetcher: SafeFetcher,
) : Tool {
    override val tier = Tier.NETWORK_READ
    override val spec = ToolSpec(
        name = "web_open",
        description = "Fetch a page and return its readable text, with the source URL and retrieval time.",
        schemaJson = Schema.obj(
            "url" to Schema.str("Full http(s) URL"),
            "max_chars" to Schema.int("Truncate the article to this many characters", 6000),
            required = listOf("url"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetwork(settings)
        val url = Args.requiredString(args, "url")
        val maxChars = Args.int(args, "max_chars", 6000).coerceIn(400, 30_000)

        return when (val result = fetcher.get(url)) {
            is SafeFetcher.Result.Blocked -> ToolResult.error(result.reason, ErrorCode.BLOCKED)
            is SafeFetcher.Result.Failed -> ToolResult.error(result.message, ErrorCode.UNAVAILABLE)
            is SafeFetcher.Result.Ok -> {
                val article = Readability.parse(result.page.body, result.page.finalUrl)
                if (article.wordCount < 20) {
                    return ToolResult.error(
                        "${article.title.ifBlank { url }} has no readable article text",
                        ErrorCode.NOT_FOUND,
                    )
                }
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ENGLISH)
                    .format(Date(result.page.retrievedAt))
                ToolResult(
                    ok = true,
                    summary = "${article.title.take(60)}, ${article.wordCount} words",
                    content = buildString {
                        appendLine("Source: ${result.page.finalUrl}")
                        appendLine("Title: ${article.title}")
                        appendLine("Retrieved: $stamp")
                        appendLine()
                        append(article.text.take(maxChars))
                        if (result.page.truncated) appendLine("\n(response was truncated)")
                    },
                )
            }
        }
    }
}

class WebFindInPageTool(
    private val settings: SettingsRepository,
    private val fetcher: SafeFetcher,
) : Tool {
    override val tier = Tier.NETWORK_READ
    override val spec = ToolSpec(
        name = "web_find_in_page",
        description = "Find a phrase on a page and return the surrounding lines only.",
        schemaJson = Schema.obj(
            "url" to Schema.str("Full http(s) URL"),
            "pattern" to Schema.str("Text to look for"),
            required = listOf("url", "pattern"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetwork(settings)
        val url = Args.requiredString(args, "url")
        val pattern = Args.requiredString(args, "pattern").lowercase()

        return when (val result = fetcher.get(url)) {
            is SafeFetcher.Result.Blocked -> ToolResult.error(result.reason, ErrorCode.BLOCKED)
            is SafeFetcher.Result.Failed -> ToolResult.error(result.message, ErrorCode.UNAVAILABLE)
            is SafeFetcher.Result.Ok -> {
                val article = Readability.parse(result.page.body, result.page.finalUrl)
                val lines = article.text.lines()
                val matches = lines.withIndex().filter { it.value.lowercase().contains(pattern) }
                if (matches.isEmpty()) {
                    return ToolResult(true, "No match for \"$pattern\"", "The page does not contain \"$pattern\".")
                }
                val body = matches.take(12).joinToString("\n") { (index, _) ->
                    lines.subList(maxOf(0, index - 1), minOf(lines.size, index + 2))
                        .joinToString("\n") { "  $it" }
                }
                ToolResult(
                    ok = true,
                    summary = "${matches.size} matches for \"$pattern\"",
                    content = "Source: ${result.page.finalUrl}\n\n$body",
                )
            }
        }
    }
}

class WebFetchDocumentTool(
    private val settings: SettingsRepository,
    private val fetcher: SafeFetcher,
    private val extract: TextExtract,
) : Tool {
    override val tier = Tier.NETWORK_READ
    override val spec = ToolSpec(
        name = "web_fetch_document",
        description = "Download a document (PDF or text) and return its text.",
        schemaJson = Schema.obj(
            "url" to Schema.str("Full http(s) URL to a PDF or text file"),
            required = listOf("url"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetwork(settings)
        val url = Args.requiredString(args, "url")
        return when (val result = fetcher.get(url, maxBytes = 4_000_000)) {
            is SafeFetcher.Result.Blocked -> ToolResult.error(result.reason, ErrorCode.BLOCKED)
            is SafeFetcher.Result.Failed -> ToolResult.error(result.message, ErrorCode.UNAVAILABLE)
            is SafeFetcher.Result.Ok -> {
                val name = result.page.finalUrl.substringAfterLast('/').substringBefore('?')
                    .ifBlank { "document" }
                val extraction = extract.extract(
                    result.page.body.toByteArray(Charsets.ISO_8859_1),
                    name,
                    result.page.contentType,
                )
                if (extraction.text.isBlank()) {
                    return ToolResult.error("No text in $name", ErrorCode.NOT_FOUND)
                }
                ToolResult(
                    ok = true,
                    summary = "$name, ${extraction.text.lines().size} lines",
                    content = "Source: ${result.page.finalUrl}\n\n${extraction.text.take(20_000)}",
                )
            }
        }
    }
}

class DocsSearchTool(
    private val settings: SettingsRepository,
    private val fetcher: SafeFetcher,
) : Tool {
    override val tier = Tier.NETWORK_READ
    override val spec = ToolSpec(
        name = "docs_search",
        description = "Search within one documentation site, e.g. developer.android.com.",
        schemaJson = Schema.obj(
            "query" to Schema.str("What to look for"),
            "domain" to Schema.str("Site to restrict the search to, e.g. developer.android.com"),
            required = listOf("query", "domain"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetwork(settings)
        val query = Args.requiredString(args, "query")
        val domain = Args.requiredString(args, "domain").removePrefix("https://").removePrefix("http://")
        val url = settings.current().searchEndpoint +
            URLEncoder.encode("site:$domain $query", "UTF-8")

        return when (val result = fetcher.get(url)) {
            is SafeFetcher.Result.Blocked -> ToolResult.error(result.reason, ErrorCode.BLOCKED)
            is SafeFetcher.Result.Failed -> ToolResult.error(result.message, ErrorCode.UNAVAILABLE)
            is SafeFetcher.Result.Ok -> {
                val hits = Readability.searchResults(result.page.body, result.page.finalUrl)
                    .filter { it.url.contains(domain, ignoreCase = true) }
                    .take(5)
                if (hits.isEmpty()) {
                    return ToolResult(true, "No docs results", "No result on $domain for \"$query\".")
                }
                ToolResult(
                    ok = true,
                    summary = "${hits.size} docs pages",
                    content = hits.joinToString("\n") { "${it.title}\n  ${it.url}\n  ${it.snippet.take(200)}" },
                )
            }
        }
    }
}
