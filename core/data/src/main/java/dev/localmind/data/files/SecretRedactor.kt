package dev.localmind.data.files

/**
 * Redaction for anything the app writes to a log, an audit row or a diagnostic
 * export.
 *
 * The blueprint's rule is that a secret must never reach a log or a model
 * context, and that a set/unset check is enough where a value would be. The app
 * cannot stop a user pasting a token into the chat, but it can stop that token
 * from being persisted into the audit log for the next twenty sessions.
 *
 * This is pattern-based, so it is a seatbelt and not a guarantee: a secret in an
 * unusual shape gets through. It is cheap, deterministic and has no false
 * negatives for the shapes below, which are the ones that actually appear in
 * terminal output and HTTP headers.
 */
object SecretRedactor {

    const val MASK = "[redacted]"

    private data class Pattern(val regex: Regex, val label: String)

    private val patterns = listOf(
        // PEM blocks: the whole key body, not just the header.
        Pattern(
            Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----"),
            "private key",
        ),
        // Provider keys with recognisable prefixes.
        Pattern(Regex("\\b(sk|rk)-[A-Za-z0-9_-]{16,}"), "api key"),
        Pattern(Regex("\\bghp_[A-Za-z0-9]{20,}"), "github token"),
        Pattern(Regex("\\bgithub_pat_[A-Za-z0-9_]{20,}"), "github token"),
        Pattern(Regex("\\bxox[baprs]-[A-Za-z0-9-]{10,}"), "slack token"),
        Pattern(Regex("\\bAKIA[0-9A-Z]{16}\\b"), "aws key id"),
        Pattern(Regex("\\bAIza[0-9A-Za-z_-]{35}"), "google api key"),
        Pattern(Regex("\\bhf_[A-Za-z0-9]{20,}"), "huggingface token"),
        // Bearer tokens and Authorization headers.
        Pattern(Regex("(?i)\\bbearer\\s+[A-Za-z0-9._-]{12,}"), "bearer token"),
        Pattern(
            Regex("(?i)\\b(authorization|cookie|set-cookie|x-api-key)\\s*[:=]\\s*\\S+"),
            "header",
        ),
        // key=value assignments whose key looks like a credential.
        Pattern(
            Regex(
                "(?i)\\b([A-Z0-9_]*(?:TOKEN|SECRET|PASSWORD|PASSWD|API_KEY|APIKEY|ACCESS_KEY|PRIVATE_KEY)[A-Z0-9_]*)" +
                    "\\s*[:=]\\s*(\"[^\"]*\"|'[^']*'|\\S+)",
            ),
            "credential assignment",
        ),
        // A connection string with a password in it.
        Pattern(Regex("(?i)\\b[a-z]+://[^:/@\\s]+:[^@/\\s]+@"), "url credentials"),
    )

    /**
     * Replaces every recognised secret with [MASK].
     *
     * The label is kept, because "a github token was redacted here" is useful in
     * a log and the value is not.
     */
    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var result = text
        for (pattern in patterns) {
            result = pattern.regex.replace(result) { match ->
                when (pattern.label) {
                    "credential assignment" -> {
                        // Keep the key name, mask the value.
                        val key = match.groupValues[1]
                        "$key=$MASK"
                    }
                    "header" -> {
                        val name = match.value.substringBefore(':').substringBefore('=')
                        "$name: $MASK"
                    }
                    else -> "$MASK (${pattern.label})"
                }
            }
        }
        return result
    }

    /** True when the text contains anything the redactor would change. */
    fun containsSecret(text: String): Boolean = redact(text) != text

    /**
     * Bounds a value before it is stored: redacted, then capped, because an audit
     * row is not a file.
     */
    fun forLog(text: String, maxChars: Int = 4_000): String {
        val redacted = redact(text)
        return if (redacted.length <= maxChars) redacted else redacted.take(maxChars) + "…"
    }
}
