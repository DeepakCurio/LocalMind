package dev.localmind.data

import dev.localmind.data.files.SecretRedactor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Blueprint §10: a secret must never reach a log, and a log is what gets exported. */
class SecretRedactorTest {

    @Test
    fun `a private key block is removed whole`() {
        val text = """
            before
            -----BEGIN RSA PRIVATE KEY-----
            MIIEowIBAAKCAQEA1234567890
            -----END RSA PRIVATE KEY-----
            after
        """.trimIndent()
        val out = SecretRedactor.redact(text)
        assertFalse(out.contains("MIIEowIBAAKCAQEA"))
        assertTrue(out.contains("before"))
        assertTrue(out.contains("after"))
    }

    @Test
    fun `provider tokens are masked`() {
        for (token in listOf(
            "sk-abcdefghijklmnopqrstuvwx",
            "ghp_abcdefghijklmnopqrstuvwxyz0123",
            "xoxb-1234567890-abcdefghij",
            "AKIAIOSFODNN7EXAMPLE",
            "hf_abcdefghijklmnopqrstuvwxyz",
        )) {
            val out = SecretRedactor.redact("token=$token end")
            assertFalse("$token must not survive", out.contains(token))
            assertTrue(out.contains(SecretRedactor.MASK))
        }
    }

    @Test
    fun `an authorization header is masked but its name is kept`() {
        val out = SecretRedactor.redact("Authorization: Bearer abc.def.ghi123456")
        assertTrue(out.contains("Authorization"))
        assertFalse(out.contains("abc.def.ghi123456"))
    }

    @Test
    fun `a credential assignment keeps the key name`() {
        val out = SecretRedactor.redact("DB_PASSWORD=hunter2supersecret")
        assertTrue(out.contains("DB_PASSWORD"))
        assertFalse(out.contains("hunter2supersecret"))
    }

    @Test
    fun `credentials inside a connection string are masked`() {
        val out = SecretRedactor.redact("postgres://user:pa55w0rd@db.local/x")
        assertFalse(out.contains("pa55w0rd"))
    }

    @Test
    fun `ordinary text is untouched`() {
        val text = "The build failed at MainActivity.kt:42 with exit code 1"
        assertTrue(SecretRedactor.redact(text) == text)
        assertFalse(SecretRedactor.containsSecret(text))
    }

    @Test
    fun `forLog redacts then bounds`() {
        val long = "x".repeat(100) + " sk-abcdefghijklmnopqrstuvwx"
        val out = SecretRedactor.forLog(long, maxChars = 50)
        assertFalse(out.contains("sk-abcdefghijklmnopqrstuvwx"))
        assertTrue(out.length <= 51)
    }
}
