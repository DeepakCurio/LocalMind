package dev.localmind.tools.browser

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * HTTP GET with SSRF checks on every hop.
 *
 * Redirects are followed by hand, not by OkHttp: each `Location` is validated
 * before it is requested, so a public page cannot bounce the agent into the
 * user's router. The DNS answer that was validated is the answer that gets used
 * (see [PinnedDns]), which closes the rebinding window.
 */
class SafeFetcher(
    private val validator: UrlSafetyValidator = UrlSafetyValidator(),
    private val userAgent: String = DEFAULT_USER_AGENT,
) {

    data class Page(
        val requestedUrl: String,
        val finalUrl: String,
        val body: String,
        val contentType: String?,
        val status: Int,
        val truncated: Boolean,
        val retrievedAt: Long,
    )

    sealed interface Result {
        data class Ok(val page: Page) : Result
        data class Blocked(val reason: String) : Result
        data class Failed(val message: String, val status: Int? = null) : Result
    }

    suspend fun get(url: String, maxBytes: Int = 800_000, maxHops: Int = 5): Result =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        getBlocking(url, maxBytes, maxHops)
    }

    /**
     * The blocking half. Every caller goes through [get], which moves this off the
     * caller's dispatcher: DNS and the socket read used to run on whichever thread
     * called, and from the agent loop that is the UI thread, where Android throws
     * NetworkOnMainThreadException.
     */
    private fun getBlocking(url: String, maxBytes: Int, maxHops: Int): Result {
        var current = url
        var hops = 0

        while (hops <= maxHops) {
            val verdict = validator.validate(current)
            if (!verdict.safe) return Result.Blocked(verdict.reason ?: "Blocked")

            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .dns(PinnedDns(verdict.addresses))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS)
                .build()

            val request = Request.Builder().url(current).header("User-Agent", userAgent).build()
            val response = try {
                client.newCall(request).execute()
            } catch (e: IOException) {
                return Result.Failed(e.message ?: "Network error")
            }

            response.use { res ->
                if (res.isRedirect) {
                    val location = res.header("Location") ?: return Result.Failed("Redirect without a location")
                    current = res.request.url.resolve(location)?.toString()
                        ?: return Result.Failed("Could not resolve the redirect target")
                    hops++
                    return@use
                }
                if (!res.isSuccessful) {
                    return Result.Failed("HTTP ${res.code} ${res.message}", res.code)
                }
                val type = res.header("Content-Type")
                if (type != null && !isTextLike(type)) {
                    return Result.Failed("Refusing to read a non-text response ($type)")
                }
                val body = res.body ?: return Result.Failed("Empty response")
                val bytes = body.byteStream().use { dev.localmind.data.files.StreamReads.readUpTo(it, maxBytes + 1) }
                val truncated = bytes.size > maxBytes
                val slice = if (truncated) bytes.copyOf(maxBytes) else bytes
                return Result.Ok(
                    Page(
                        requestedUrl = url,
                        finalUrl = current,
                        body = String(slice, Charsets.UTF_8),
                        contentType = type,
                        status = res.code,
                        truncated = truncated,
                        retrievedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
        return Result.Failed("Too many redirects")
    }

    private fun isTextLike(contentType: String): Boolean {
        val lower = contentType.lowercase()
        return lower.startsWith("text/") || lower.contains("json") || lower.contains("xml") ||
            lower.contains("javascript") || lower.contains("pdf") || lower.contains("xhtml")
    }

    /** Returns exactly the addresses the validator approved, and nothing else. */
    private class PinnedDns(private val approved: List<InetAddress>) : Dns {
        override fun lookup(hostname: String): List<InetAddress> = approved
    }

    companion object {
        const val DEFAULT_USER_AGENT = "Mozilla/5.0 (Linux; Android 15) LocalMind/1.0"
    }
}
