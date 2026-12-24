package dev.localmind.tools.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class UrlSafetyValidatorTest {

    /** Deterministic resolver so the test never touches DNS. */
    private fun validator(mapping: Map<String, List<String>>) = UrlSafetyValidator { host ->
        (mapping[host] ?: emptyList()).map { InetAddress.getByName(it) }
    }

    @Test
    fun `a public https url is allowed`() {
        val verdict = validator(mapOf("example.com" to listOf("93.184.216.34"))).validate("https://example.com/a")
        assertTrue(verdict.reason ?: "", verdict.safe)
    }

    @Test
    fun `localhost is blocked without dns`() {
        assertFalse(validator(emptyMap()).validate("http://localhost:8080/").safe)
    }

    @Test
    fun `loopback ip literal is blocked`() {
        assertFalse(validator(emptyMap()).validate("http://127.0.0.1/").safe)
    }

    @Test
    fun `private ip literal is blocked`() {
        assertFalse(validator(emptyMap()).validate("http://192.168.1.1/").safe)
    }

    @Test
    fun `cloud metadata address is blocked`() {
        val verdict = validator(emptyMap()).validate("http://169.254.169.254/latest/meta-data/")
        assertFalse(verdict.safe)
        assertNotNull(verdict.reason)
    }

    @Test
    fun `a public hostname resolving to a private address is blocked`() {
        val verdict = validator(mapOf("evil.example" to listOf("10.0.0.5"))).validate("https://evil.example/")
        assertFalse(verdict.safe)
    }

    @Test
    fun `ipv6 loopback is blocked`() {
        assertFalse(validator(emptyMap()).validate("http://[::1]/").safe)
    }

    @Test
    fun `ipv6 unique local is blocked`() {
        assertFalse(validator(mapOf("v6.example" to listOf("fd00::1"))).validate("https://v6.example/").safe)
    }

    @Test
    fun `ipv4 mapped ipv6 loopback is blocked`() {
        assertFalse(validator(mapOf("mapped.example" to listOf("::ffff:127.0.0.1"))).validate("https://mapped.example/").safe)
    }

    @Test
    fun `decimal ipv4 form is blocked`() {
        assertFalse(validator(emptyMap()).validate("http://2130706433/").safe)
    }

    @Test
    fun `carrier grade nat range is blocked`() {
        assertFalse(validator(mapOf("cgn.example" to listOf("100.64.0.1"))).validate("https://cgn.example/").safe)
    }

    @Test
    fun `non http schemes are refused`() {
        assertFalse(validator(emptyMap()).validate("file:///etc/passwd").safe)
        assertFalse(validator(emptyMap()).validate("ftp://example.com/").safe)
    }

    @Test
    fun `unusual ports are refused`() {
        assertFalse(validator(mapOf("example.com" to listOf("93.184.216.34"))).validate("https://example.com:22/").safe)
    }

    @Test
    fun `an unresolvable host is refused`() {
        assertFalse(validator(emptyMap()).validate("https://nothing.example/").safe)
    }
}
