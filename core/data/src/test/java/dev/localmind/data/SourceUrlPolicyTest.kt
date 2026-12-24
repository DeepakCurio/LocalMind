package dev.localmind.data

import dev.localmind.data.model.SourceUrlPolicy
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Where a model download may go. These are the rules that stop a "download"
 * from turning into a request to the device itself.
 */
class SourceUrlPolicyTest {

    @Test
    fun `a normal https model url is accepted`() {
        assertNull(SourceUrlPolicy.check("https://huggingface.co/some/repo/resolve/main/model.gguf"))
    }

    @Test
    fun `plain http is refused`() {
        assertNotNull(SourceUrlPolicy.check("http://example.com/model.gguf"))
    }

    @Test
    fun `localhost is refused`() {
        assertNotNull(SourceUrlPolicy.check("https://localhost/model.gguf"))
        assertNotNull(SourceUrlPolicy.check("https://127.0.0.1/model.gguf"))
    }

    @Test
    fun `private ranges are refused`() {
        listOf("10.0.0.5", "192.168.1.10", "172.16.4.4", "172.31.255.1", "169.254.169.254", "0.0.0.0")
            .forEach { host ->
                assertNotNull("expected $host to be refused", SourceUrlPolicy.check("https://$host/model.gguf"))
            }
    }

    @Test
    fun `ipv6 loopback and unique-local are refused`() {
        assertNotNull(SourceUrlPolicy.check("https://[::1]/model.gguf"))
        assertNotNull(SourceUrlPolicy.check("https://[fd00::1]/model.gguf"))
        assertNotNull(SourceUrlPolicy.check("https://[fe80::1]/model.gguf"))
    }

    @Test
    fun `cloud metadata hosts are refused`() {
        assertNotNull(SourceUrlPolicy.check("https://metadata.google.internal/computeMetadata/v1/"))
        assertNotNull(SourceUrlPolicy.check("https://metadata.goog/"))
    }

    @Test
    fun `mDNS names are refused`() {
        assertNotNull(SourceUrlPolicy.check("https://printer.local/model.gguf"))
    }

    @Test
    fun `credentials in the url are refused`() {
        assertNotNull(SourceUrlPolicy.check("https://user:token@example.com/model.gguf"))
    }

    @Test
    fun `garbage is refused, not crashed on`() {
        assertNotNull(SourceUrlPolicy.check(""))
        assertNotNull(SourceUrlPolicy.check("not a url"))
        assertNotNull(SourceUrlPolicy.check("ftp://example.com/x.gguf"))
    }

    @Test
    fun `a public ipv4 address is allowed`() {
        assertNull(SourceUrlPolicy.check("https://1.1.1.1/model.gguf"))
    }
}
