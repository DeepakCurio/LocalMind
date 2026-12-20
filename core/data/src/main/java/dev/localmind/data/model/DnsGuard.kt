package dev.localmind.data.model

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Host and address checks for anything the app downloads.
 *
 * [SourceUrlPolicy] validates the *text* of a URL: scheme, credentials, a
 * hostname that looks like localhost. That is not enough, because a public name
 * can resolve to `127.0.0.1`, to `169.254.169.254` (the cloud metadata endpoint)
 * or to a private range — and a redirect can move the request to an address the
 * original hostname never implied.
 *
 * So the rule here is: every host that is actually about to be contacted is
 * resolved, and every address it resolves to is checked. A name that resolves to
 * any blocked address is refused, which also covers the simple DNS-rebinding
 * case where the answer changes between the check and the connect: the check
 * runs on the addresses the connection is about to use.
 */
object DnsGuard {

    /** How a hostname resolved, for tests and for honest error messages. */
    sealed interface Verdict {
        data object Allowed : Verdict
        data class Blocked(val reason: String) : Verdict
    }

    /** Resolves [host] and checks every address it returns. */
    fun checkHost(host: String, resolve: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }): Verdict {
        val literal = runCatching { InetAddress.getByName(host) }.getOrNull()
        // A literal address (or one the JVM resolves itself) still gets checked.
        if (host.contains(':') || host.all { it.isDigit() || it == '.' }) {
            return literal?.let { checkAddress(it) } ?: Verdict.Blocked("$host is not an address")
        }
        val addresses = runCatching { resolve(host) }.getOrElse {
            return Verdict.Blocked("$host could not be resolved: ${it.message ?: "DNS failure"}")
        }
        if (addresses.isEmpty()) return Verdict.Blocked("$host resolved to nothing")
        for (address in addresses) {
            val verdict = checkAddress(address)
            if (verdict is Verdict.Blocked) {
                return Verdict.Blocked("$host resolves to ${address.hostAddress}, ${verdict.reason}")
            }
        }
        return Verdict.Allowed
    }

    /** One address, checked against every range that must never be fetched. */
    fun checkAddress(address: InetAddress): Verdict {
        if (address.isAnyLocalAddress) return Verdict.Blocked("it is a wildcard address")
        if (address.isLoopbackAddress) return Verdict.Blocked("it is a loopback address")
        if (address.isLinkLocalAddress) return Verdict.Blocked("it is a link-local address")
        if (address.isSiteLocalAddress) return Verdict.Blocked("it is a private address")
        if (address.isMulticastAddress) return Verdict.Blocked("it is a multicast address")

        val bytes = address.address
        if (address is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // 100.64.0.0/10 carrier-grade NAT, 0.0.0.0/8, 198.18.0.0/15 benchmark.
            if (b0 == 100 && b1 in 64..127) return Verdict.Blocked("it is carrier-grade NAT")
            if (b0 == 0) return Verdict.Blocked("it is the 0.0.0.0/8 range")
            if (b0 == 198 && b1 in 18..19) return Verdict.Blocked("it is a benchmark range")
            // 169.254.169.254 and friends: the metadata endpoints.
            if (b0 == 169 && b1 == 254) return Verdict.Blocked("it is a metadata endpoint")
        }
        if (address is Inet6Address && bytes.size == 16) {
            // Unique local addresses fc00::/7.
            val b0 = bytes[0].toInt() and 0xFF
            if (b0 and 0xFE == 0xFC) return Verdict.Blocked("it is a unique-local address")
        }
        return Verdict.Allowed
    }

    /** Convenience for a URL string: parses the host and checks it. */
    fun checkUrl(url: String, resolve: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }): Verdict {
        val host = runCatching { URI(url).host }.getOrNull()
            ?: return Verdict.Blocked("the URL has no host")
        return checkHost(host, resolve)
    }
}
