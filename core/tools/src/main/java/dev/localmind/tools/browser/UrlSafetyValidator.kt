package dev.localmind.tools.browser

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * SSRF defence for every fetch the agent makes.
 *
 * The old check looked at the URL string once. That misses redirects, IPv6,
 * decimal/hex IPv4 forms, DNS names that resolve to private space, and cloud
 * metadata endpoints. This resolves the host, checks every resolved address
 * against a deny list, and the fetcher validates every redirect hop the same
 * way before following it.
 *
 * Rebinding: the fetcher pins the addresses this validator returned for the
 * duration of one request, so a second DNS answer cannot swap in a private IP
 * between the check and the connect.
 */
class UrlSafetyValidator(
    private val resolver: (String) -> List<InetAddress> = { host ->
        InetAddress.getAllByName(host).toList()
    },
) {

    data class Verdict(
        val safe: Boolean,
        val reason: String?,
        val addresses: List<InetAddress>,
    ) {
        val reasonOrEmpty: String get() = reason ?: ""
    }

    fun validate(url: String): Verdict {
        val uri = runCatching { URI(url) }.getOrElse {
            return Verdict(false, "Not a valid URL", emptyList())
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return Verdict(false, "Only http and https are allowed", emptyList())
        }
        val host = uri.host?.lowercase()?.trim('[', ']')
            ?: return Verdict(false, "The URL has no host", emptyList())
        if (host.isEmpty()) return Verdict(false, "The URL has no host", emptyList())
        if (uri.port !in listOf(-1, 80, 443, 8080)) {
            return Verdict(false, "Port ${uri.port} is not allowed", emptyList())
        }

        // Literal addresses and blocked names first: no DNS needed.
        blockedHostName(host)?.let { return Verdict(false, it, emptyList()) }

        val addresses = runCatching { resolver(host) }.getOrElse {
            return Verdict(false, "Could not resolve $host", emptyList())
        }
        if (addresses.isEmpty()) return Verdict(false, "Could not resolve $host", emptyList())

        for (address in addresses) {
            blockedAddress(address)?.let { return Verdict(false, "$host resolves to $it", addresses) }
        }
        return Verdict(true, null, addresses)
    }

    fun blockedHostName(host: String): String? {
        if (host == "localhost" || host.endsWith(".localhost")) return "localhost is not reachable"
        if (host.endsWith(".local") || host.endsWith(".internal")) return "$host is a local name"
        if (host == "metadata.google.internal") return "Cloud metadata endpoints are blocked"
        if (host == "metadata" || host == "instance-data") return "Cloud metadata endpoints are blocked"
        // Decimal / hex / octal IPv4 forms that InetAddress would normalise.
        val looksNumeric = host.all { it.isDigit() || it == '.' } && host.count { it == '.' } == 3
        if (looksNumeric) {
            val parsed = runCatching { InetAddress.getByName(host) }.getOrNull()
            if (parsed != null) blockedAddress(parsed)?.let { return it }
        }
        return null
    }

    /** @return a reason when the address must not be contacted, else null. */
    fun blockedAddress(address: InetAddress): String? {
        if (address.isAnyLocalAddress) return "wildcard address"
        if (address.isLoopbackAddress) return "loopback address"
        if (address.isLinkLocalAddress) return "link-local address"
        if (address.isSiteLocalAddress) return "private address"
        if (address.isMulticastAddress) return "multicast address"

        val bytes = address.address
        if (address is Inet4Address && bytes.size == 4) {
            val a = bytes[0].toInt() and 0xFF
            val b = bytes[1].toInt() and 0xFF
            if (a == 0) return "0.0.0.0/8"
            if (a == 100 && b in 64..127) return "carrier-grade NAT range"
            if (a == 169 && b == 254) return "link-local / cloud metadata range"
            if (a == 192 && b == 0) return "192.0.0.0/24"
            if (a == 198 && (b == 18 || b == 19)) return "benchmark range"
            if (a >= 240) return "reserved range"
        }
        if (address is Inet6Address && bytes.size == 16) {
            val first = bytes[0].toInt() and 0xFF
            val second = bytes[1].toInt() and 0xFF
            if ((first and 0xFE) == 0xFC) return "unique local address (fc00::/7)"
            if (first == 0xFE && (second and 0xC0) == 0x80) return "link-local address (fe80::/10)"
            // IPv4-mapped ::ffff:a.b.c.d
            if (bytes.take(10).all { it == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            ) {
                val mapped = InetAddress.getByAddress(bytes.copyOfRange(12, 16))
                return blockedAddress(mapped)?.let { "IPv4-mapped $it" }
            }
            if (bytes.all { it == 0.toByte() }) return "unspecified address"
        }
        return null
    }
}
