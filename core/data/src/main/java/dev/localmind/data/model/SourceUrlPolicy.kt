package dev.localmind.data.model

/**
 * Which URLs a model download may follow.
 *
 * A model file is fetched from the internet and then handed to a native parser,
 * so the source matters: HTTPS only, no credentials in the URL, no private or
 * loopback addresses, and a bounded redirect chain where every hop is checked
 * (a public host can redirect to 127.0.0.1 or to a metadata endpoint).
 */
object SourceUrlPolicy {

    private val privateHostPatterns = listOf(
        Regex("""^localhost$""", RegexOption.IGNORE_CASE),
        Regex("""^127\."""),
        Regex("""^10\."""),
        Regex("""^192\.168\."""),
        Regex("""^172\.(1[6-9]|2\d|3[01])\."""),
        Regex("""^169\.254\."""),
        Regex("""^0\."""),
        Regex("""^\[?::1\]?$"""),
        Regex("""^\[?f[cd][0-9a-f]{2}:""", RegexOption.IGNORE_CASE),
        Regex("""^\[?fe80:""", RegexOption.IGNORE_CASE),
        Regex("""\.local$""", RegexOption.IGNORE_CASE),
        Regex("""^metadata\.""", RegexOption.IGNORE_CASE),
    )

    private val blockedHosts = setOf(
        "metadata.google.internal",
        "metadata.goog",
        "instance-data",
    )

    /** @return null when the URL is acceptable, otherwise the reason it is not. */
    fun check(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return "The download URL is empty."
        if (trimmed.length > 2048) return "The download URL is unreasonably long."

        val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
            ?: return "That is not a valid URL."

        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return "Model downloads must use https. ${uri.scheme ?: "This URL"} is not allowed."
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            return "Remove the username or token from the URL; it is logged in plain text."
        }
        val host = uri.host?.lowercase() ?: return "The URL has no host."
        if (host in blockedHosts) return "$host is a cloud metadata endpoint, not a model host."
        if (privateHostPatterns.any { it.containsMatchIn(host) }) {
            return "$host is a private or loopback address; the download would not leave the device."
        }
        return null
    }

    /** Maximum redirect hops we are willing to follow. */
    const val MAX_REDIRECTS = 5
}
