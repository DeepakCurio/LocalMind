package dev.localmind.data

import dev.localmind.data.model.DnsGuard
import dev.localmind.data.model.ModelCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/**
 * The address checks behind a download URL.
 *
 * SourceUrlPolicy checks the text of a URL. These cases are the ones the text
 * cannot see: a public-looking name that resolves to loopback, to a private
 * range, or to the cloud metadata endpoint — and the same check applied to a
 * redirect destination.
 */
class DnsGuardTest {

    private fun address(literal: String): InetAddress = InetAddress.getByName(literal)

    private fun resolveTo(vararg literals: String): (String) -> Array<InetAddress> =
        { _ -> literals.map { address(it) }.toTypedArray() }

    @Test
    fun `a public address is allowed`() {
        val verdict = DnsGuard.checkHost("huggingface.co", resolveTo("3.161.0.10"))
        assertEquals(DnsGuard.Verdict.Allowed, verdict)
    }

    @Test
    fun `a public name resolving to loopback is blocked`() {
        val verdict = DnsGuard.checkHost("cdn.example.com", resolveTo("127.0.0.1"))
        assertTrue(verdict is DnsGuard.Verdict.Blocked)
        assertTrue((verdict as DnsGuard.Verdict.Blocked).reason.contains("loopback"))
    }

    @Test
    fun `a public name resolving to a private range is blocked`() {
        for (literal in listOf("10.1.2.3", "192.168.1.10", "172.16.5.4")) {
            val verdict = DnsGuard.checkHost("cdn.example.com", resolveTo(literal))
            assertTrue("$literal must be blocked", verdict is DnsGuard.Verdict.Blocked)
        }
    }

    @Test
    fun `the metadata endpoint is blocked`() {
        val verdict = DnsGuard.checkHost("metadata.example.com", resolveTo("169.254.169.254"))
        assertTrue(verdict is DnsGuard.Verdict.Blocked)
        assertTrue((verdict as DnsGuard.Verdict.Blocked).reason.contains("metadata"))
    }

    @Test
    fun `one bad address among good ones blocks the host`() {
        val verdict = DnsGuard.checkHost("rebind.example.com", resolveTo("3.161.0.10", "127.0.0.1"))
        assertTrue(verdict is DnsGuard.Verdict.Blocked)
    }

    @Test
    fun `a name that does not resolve is blocked, not ignored`() {
        val failing: (String) -> Array<InetAddress> = { throw java.net.UnknownHostException("no dns") }
        val verdict = DnsGuard.checkHost("nowhere.invalid", failing)
        assertTrue(verdict is DnsGuard.Verdict.Blocked)
        assertTrue((verdict as DnsGuard.Verdict.Blocked).reason.contains("could not be resolved"))
    }

    @Test
    fun `a literal loopback address in the url is blocked`() {
        val verdict = DnsGuard.checkUrl("http://127.0.0.1:8080/model.gguf")
        assertTrue(verdict is DnsGuard.Verdict.Blocked)
    }

    @Test
    fun `a redirect to a private address is blocked`() {
        val verdict = DnsGuard.checkUrl("https://192.168.0.5/model.gguf", resolveTo("192.168.0.5"))
        assertTrue(verdict is DnsGuard.Verdict.Blocked)
    }

    @Test
    fun `a url with no host is blocked`() {
        assertTrue(DnsGuard.checkUrl("not a url") is DnsGuard.Verdict.Blocked)
    }

    @Test
    fun `carrier grade NAT and benchmark ranges are blocked`() {
        assertTrue(DnsGuard.checkAddress(address("100.64.0.1")) is DnsGuard.Verdict.Blocked)
        assertTrue(DnsGuard.checkAddress(address("198.18.0.1")) is DnsGuard.Verdict.Blocked)
    }

    @Test
    fun `the heretic entry is pinned to the artifact that was actually downloaded`() {
        val entry = ModelCatalog.byId("qwen35-2b-heretic-q4km")
        assertNotNull(entry)
        requireNotNull(entry)

        // Verified by downloading the file from this revision and hashing it.
        assertEquals("c166d9f30a342a379bbe3299aef938834654e1aa", entry.revision)
        assertEquals("dad8a69dddcd64f2221dd06ae5c46baceb31ed9bd0dec330306d77762c377cf1", entry.sha256)
        assertEquals(1_270_807_936L, entry.sizeBytes)
        assertEquals("Qwen3.5-2B-heretic-Q4_K_M.gguf", entry.fileName)
        assertEquals("qwen35", entry.architecture)
        assertEquals("Q4_K_M", entry.quant)
        assertEquals("Apache-2.0", entry.license)
        assertTrue(entry.downloadUrl.contains("/resolve/c166d9f30a342a379bbe3299aef938834654e1aa/"))

        // It is offered, never the default.
        assertEquals(ModelCatalog.primary.id, ModelCatalog.all().first().id)
        assertTrue(entry.id != ModelCatalog.primary.id)
        assertTrue(entry.fileName != ModelCatalog.primary.fileName)
        assertTrue(entry.sha256 != ModelCatalog.primary.sha256)
    }

    @Test
    fun `every catalog entry is distinguishable by id, file name and digest`() {
        val all = ModelCatalog.all()
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.size, all.map { it.fileName }.toSet().size)
        assertEquals(all.size, all.map { it.sha256 }.toSet().size)
        assertNull(ModelCatalog.byId("nope"))
    }
}
