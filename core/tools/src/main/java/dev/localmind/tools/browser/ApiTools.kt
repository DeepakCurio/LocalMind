package dev.localmind.tools.browser

import dev.localmind.data.settings.SettingsRepository
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Args
import dev.localmind.tools.ErrorCode
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.net.URI

/**
 * Two tools for the "turn a website into an API" workflow.
 *
 * The method comes from kalil0321/reverse-api-engineer (MIT): drive a browser,
 * capture what the site actually requests, then write a typed client from the real
 * endpoints. That project captures network traffic to a HAR file with Playwright or
 * a browser MCP server. **This app cannot do that**: a WebView's TLS traffic cannot
 * be intercepted from inside the app, so there is no HAR and no capture.
 *
 * What survives the port is the part that matters for a small model:
 *
 *   * [ApiDiscoverTool] finds the endpoint URLs a page references — inline
 *     `fetch`/`axios` calls, `"/api/..."` strings, absolute URLs in scripts — so the
 *     model does not have to guess them.
 *   * [ApiProbeTool] calls one of them and reports its **shape**: status, type,
 *     size, and for JSON the keys and their types, depth-limited. The raw body is
 *     never pasted into the context, which is what makes it usable on a phone.
 *
 * Both are read-only, both need the network grant, and neither can send a body:
 * they are GET probes, so they cannot create, change or delete anything on the
 * other side.
 */
private suspend fun requireNetworkForApi(settings: SettingsRepository) {
    if (!settings.current().allowNetwork) {
        throw dev.localmind.tools.ToolUnavailableException(
            "Internet access is off. The user can enable it in Settings → Internet.",
        )
    }
}

class ApiDiscoverTool(
    private val settings: SettingsRepository,
    private val fetcher: SafeFetcher,
) : Tool {
    override val tier = Tier.NETWORK_READ
    override val spec = ToolSpec(
        name = "api_discover",
        description = "Find the API endpoint URLs a web page references, without loading its scripts.",
        schemaJson = Schema.obj(
            "url" to Schema.str("Full http(s) URL of the page"),
            "limit" to Schema.int("How many endpoints to return", 25),
            required = listOf("url"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetworkForApi(settings)
        val url = Args.requiredString(args, "url")
        val limit = Args.int(args, "limit", 25).coerceIn(1, 60)

        return when (val result = fetcher.get(url)) {
            is SafeFetcher.Result.Blocked -> ToolResult.error(result.reason, ErrorCode.BLOCKED)
            is SafeFetcher.Result.Failed -> ToolResult.error(result.message, ErrorCode.UNAVAILABLE)
            is SafeFetcher.Result.Ok -> {
                val found = EndpointDiscovery.find(result.page.body, result.page.finalUrl, limit)
                if (found.isEmpty()) {
                    return ToolResult(
                        ok = true,
                        summary = "No endpoints found on ${hostOf(result.page.finalUrl)}",
                        content = "The page did not reference an endpoint in its markup or inline scripts. " +
                            "It may build its URLs at runtime; try api_probe on a likely path, or " +
                            "web_open to read the page.",
                    )
                }
                ToolResult(
                    ok = true,
                    summary = "${found.size} endpoints on ${hostOf(result.page.finalUrl)}",
                    content = buildString {
                        appendLine("Source: ${result.page.finalUrl}")
                        appendLine("Candidates (page references, unverified; api_probe sends GET only):")
                        found.forEach { appendLine("- $it") }
                        appendLine()
                        appendLine("These are references, not verified endpoints. Call api_probe on one to see its shape.")
                    },
                )
            }
        }
    }

    private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url
}

class ApiProbeTool(
    private val settings: SettingsRepository,
    private val fetcher: SafeFetcher,
) : Tool {
    override val tier = Tier.NETWORK_READ
    override val spec = ToolSpec(
        name = "api_probe",
        description = "Call a JSON endpoint with GET and return its shape: status, type, keys and types.",
        schemaJson = Schema.obj(
            "url" to Schema.str("Full http(s) URL of the endpoint"),
            required = listOf("url"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        requireNetworkForApi(settings)
        val url = Args.requiredString(args, "url")

        return when (val result = fetcher.get(url)) {
            is SafeFetcher.Result.Blocked -> ToolResult.error(result.reason, ErrorCode.BLOCKED)
            is SafeFetcher.Result.Failed -> ToolResult.error(result.message, ErrorCode.UNAVAILABLE)
            is SafeFetcher.Result.Ok -> {
                val page = result.page
                if (page.status !in 200..299) {
                    return ToolResult(
                        ok = false,
                        summary = "HTTP ${page.status}",
                        content = "The endpoint answered ${page.status}. It may need a session cookie, " +
                            "a header, or it is not a public GET.",
                        code = ErrorCode.UNAVAILABLE,
                    )
                }
                val type = page.contentType ?: "unknown"
                val shape = runCatching { JsonShape.describe(page.body) }.getOrNull()
                ToolResult(
                    ok = true,
                    summary = "HTTP ${page.status} · ${type.substringBefore(';')} · ${page.body.length} B",
                    content = buildString {
                        appendLine("Source: ${page.finalUrl}")
                        appendLine("Status: ${page.status}")
                        appendLine("Content-Type: $type")
                        appendLine("Bytes: ${page.body.length}${if (page.truncated) " (truncated)" else ""}")
                        appendLine()
                        if (shape == null) {
                            appendLine("Not JSON. First 400 characters of the body:")
                            appendLine(page.body.take(400))
                        } else {
                            appendLine("Shape (arrays show their first element):")
                            append(shape)
                        }
                    },
                )
            }
        }
    }
}

/** Pulls endpoint references out of markup and inline scripts. */
internal object EndpointDiscovery {

    private val patterns = listOf(
        // fetch("…") / axios.get("…") / $.get("…")
        Regex("""(?:fetch|axios\.(?:get|post)|\\$\.(?:get|ajax))\s*\(\s*["'`]([^"'`\s]{2,300})["'`]"""),
        // url: "/api/…" in a config object
        Regex("""\burl\s*:\s*["'`]([^"'`\s]{2,300})["'`]"""),
        // a bare quoted path that looks like an endpoint
        Regex("""["'`](/(?:api|v\d|graphql|rest)/[^"'`\s]{0,200})["'`]"""),
        // an absolute endpoint
        Regex("""["'`](https?://[^"'`\s]{4,300}/(?:api|v\d|graphql)/[^"'`\s]{0,200})["'`]"""),
    )

    /**
     * Candidates in page order, resolved against [baseUrl], deduped, capped.
     *
     * Only http(s) results are kept: a `javascript:` or `data:` URL is not an
     * endpoint, and passing one to a fetcher would be a mistake.
     */
    fun find(html: String, baseUrl: String, limit: Int): List<String> {
        val seen = LinkedHashSet<String>()
        for (pattern in patterns) {
            for (match in pattern.findAll(html)) {
                val raw = match.groupValues[1]
                if (raw.startsWith("javascript:") || raw.startsWith("data:")) continue
                val absolute = runCatching { URI(baseUrl).resolve(raw).toString() }.getOrNull() ?: continue
                if (!absolute.startsWith("http")) continue
                // Static assets are noise, not endpoints.
                if (ASSET.containsMatchIn(absolute)) continue
                seen += absolute
                if (seen.size >= limit) return seen.toList()
            }
        }
        return seen.toList()
    }

    private val ASSET = Regex("""\.(png|jpe?g|gif|svg|webp|css|woff2?|ttf|ico|mp4|webm)(\?|$)""", RegexOption.IGNORE_CASE)
}

/**
 * The shape of a JSON document, not its content.
 *
 * A 2B model with 4K of context cannot read a 200 KB API response, and does not
 * need to: what it needs is "a list of objects with id: number, title: string,
 * price: object". This walks the document and prints exactly that, with a depth
 * and a size cap so one deep response cannot flood the context.
 */
internal object JsonShape {

    private const val MAX_DEPTH = 3
    private const val MAX_KEYS = 24
    private const val MAX_LINES = 60

    fun describe(body: String): String? {
        // A body that does not start with an object or an array is not a document
        // this can describe, whatever the parser might make of it.
        val trimmed = body.trimStart()
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return null
        val element = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(body)
        }.getOrNull() ?: return null
        val lines = mutableListOf<String>()
        walk(element, "root", 0, lines)
        return lines.take(MAX_LINES).joinToString("\n").ifBlank { null }
    }

    private fun walk(element: JsonElement, name: String, depth: Int, out: MutableList<String>) {
        if (out.size >= MAX_LINES) return
        val indent = "  ".repeat(depth)
        when (element) {
            is JsonObject -> {
                if (depth > 0) out += "$indent$name: object (${element.size} keys)"
                element.entries.take(MAX_KEYS).forEach { (key, value) ->
                    walk(value, key, depth + 1, out)
                }
                if (element.size > MAX_KEYS) out += "$indent  … ${element.size - MAX_KEYS} more keys"
            }
            is JsonArray -> {
                val first = element.firstOrNull()
                if (element.isEmpty()) {
                    out += "$indent$name: array (empty)"
                } else if (depth >= MAX_DEPTH || first !is JsonObject && first !is JsonArray) {
                    out += "$indent$name: array of ${typeName(first)} (${element.size})"
                } else {
                    out += "$indent$name: array of ${element.size}, first element:"
                    walk(requireNotNull(first), "item", depth + 1, out)
                }
            }
            is JsonPrimitive -> out += "$indent$name: ${typeName(element)}"
            JsonNull -> out += "$indent$name: null"
        }
    }

    private fun typeName(element: JsonElement?): String = when (element) {
        is JsonObject -> "object"
        is JsonArray -> "array"
        JsonNull, null -> "null"
        is JsonPrimitive -> if (element.isString) "string" else "number/bool"
    }

}
