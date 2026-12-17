package dev.localmind.tools

import dev.localmind.data.settings.SettingsRepository
import dev.localmind.inference.ToolSpec
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Renders a page in a WebView and hands back a screenshot file. Implemented in
 *  the app module, where a WebView and a window exist. */
interface PageCapturer {
    suspend fun capture(url: String): java.io.File?
}

/**
 * Web tools. All three refuse to run when the user has switched internet
 * access off — the app is offline-first, so network is a grant, not a default.
 */
private suspend fun requireNetwork(settings: SettingsRepository) {
    if (!settings.current().allowNetwork) {
        throw ToolUnavailableException(
            "Internet access is off. The user can turn it on in Settings → Internet.",
        )
    }
}

fun buildHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .callTimeout(45, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

/** Blocks localhost, link-local and private ranges: a fetched page must not be
 *  able to make the app probe the user's own network. */
internal fun isPublicUrl(url: String): Boolean {
    val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return false
    if (host == "localhost" || host == "::1" || host.endsWith(".local")) return false
    if (host == "0.0.0.0") return false
    val parts = host.split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
        val a = parts[0].toInt()
        val b = parts[1].toInt()
        return !(a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) ||
            (a == 169 && b == 254))
    }
    return true
}

class WebSearchTool(
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
) : Tool {
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "web_search",
        description = "Search the web. Returns titles, URLs and snippets. Use web_open to read a page.",
        schemaJson = Schema.obj(
            "query" to Schema.str("What to search for"),
            required = listOf("query"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetwork(settings)
        val query = Args.requiredString(args, "query")
        val endpoint = settings.current().searchEndpoint
        val url = endpoint + java.net.URLEncoder.encode(query, "UTF-8")

        val html = try {
            http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())
                .execute()
                .use { response ->
                    if (!response.isSuccessful) {
                        return ToolResult.error("Search returned ${response.code} ${response.message}")
                    }
                    response.body?.string() ?: ""
                }
        } catch (e: IOException) {
            return ToolResult.error("Search failed: ${e.message}")
        }

        val hits = Readability.searchResults(html, url).take(6)
        if (hits.isEmpty()) {
            return ToolResult(true, "No results for \"$query\"", "The search returned no results.")
        }
        val body = hits.mapIndexed { index, hit ->
            "${index + 1}. ${hit.title}\n   ${hit.url}\n   ${hit.snippet.take(220)}"
        }.joinToString("\n")
        return ToolResult(true, "${hits.size} results for \"$query\"", body)
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 15) LocalMind/1.0"
    }
}

class WebOpenTool(
    private val http: OkHttpClient,
    private val settings: SettingsRepository,
) : Tool {
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "web_open",
        description = "Fetch a page and return its readable text, with navigation and ads removed.",
        schemaJson = Schema.obj(
            "url" to Schema.str("Full https URL"),
            "max_chars" to Schema.int("Truncate the article to this many characters", 8000),
            required = listOf("url"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetwork(settings)
        val url = Args.requiredString(args, "url")
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return ToolResult.error("Only http and https URLs can be opened")
        }
        if (!isPublicUrl(url)) {
            return ToolResult.error("That address is on the local network, which this tool cannot reach")
        }

        val maxChars = Args.int(args, "max_chars", 8000).coerceIn(500, 40_000)
        val (html, finalUrl) = try {
            http.newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())
                .execute()
                .use { response ->
                    if (!response.isSuccessful) {
                        return ToolResult.error("Page returned ${response.code} ${response.message}")
                    }
                    val body = response.body?.string() ?: return ToolResult.error("Empty page")
                    body to response.request.url.toString()
                }
        } catch (e: IOException) {
            return ToolResult.error("Could not open the page: ${e.message}")
        }

        val article = Readability.parse(html, finalUrl)
        if (article.wordCount < 20) {
            return ToolResult.error("${article.title.ifBlank { finalUrl }} has no readable article text")
        }
        val text = article.text.take(maxChars)
        return ToolResult(
            ok = true,
            summary = "${article.title.take(60)}, ${article.wordCount} words",
            content = "Source: $finalUrl\nTitle: ${article.title}\n\n$text",
        )
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 15) LocalMind/1.0"
    }
}

class WebScreenshotTool(
    private val settings: SettingsRepository,
    private val capturer: PageCapturer?,
) : Tool {
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "web_screenshot",
        description = "Render a page and capture a screenshot for the vision model.",
        schemaJson = Schema.obj(
            "url" to Schema.str("Full https URL"),
            required = listOf("url"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetwork(settings)
        val url = Args.requiredString(args, "url")
        if (!isPublicUrl(url)) return ToolResult.error("That address is not reachable")
        val page = capturer ?: return ToolResult.error("Screenshots need the vision projector, which is not installed")
        val file = page.capture(url)
            ?: return ToolResult.error("The page did not finish rendering")
        return ToolResult(
            ok = true,
            summary = "Screenshot of ${url.take(40)}, ${file.length() / 1024} KB",
            content = "Screenshot saved at ${file.name}. Attach it to ask about the page.",
        )
    }
}
