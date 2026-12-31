package app.ftbtv.core.data.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

/** What [ServerAddress.parse] made of the typed text. */
sealed interface AddressResult {
    /** Scheme, host and (non-default) port, no trailing slash: `https://media.example.com`, `http://192.168.1.10:8000`. */
    data class Valid(val url: String) : AddressResult

    /** [message] is ready to show under the field. */
    data class Invalid(val message: String) : AddressResult
}

/**
 * The one rule for server addresses, shared by every client:
 * - no scheme typed → `https://`;
 * - only scheme, host and port are kept (paths, queries and trailing slashes are dropped);
 * - `http://` only for addresses on the local network ([isLocalHost]), because everything the app sends, including
 *   passwords and tokens, would be readable on the way otherwise.
 *
 * The same rule guards every request at runtime ([isAllowed], used by [CleartextGuard]).
 */
object ServerAddress {
    /** Shown as a placeholder and in error messages. */
    const val EXAMPLE = "media.example.com"
    const val LOCAL_EXAMPLE = "http://192.168.1.10:8000"

    fun parse(typed: String): AddressResult {
        // On-screen keyboards like to add a space or a full stop at the end.
        val text = typed.trim().trimEnd('.', ',')
        if (text.isEmpty()) return AddressResult.Invalid("Enter your server's address, for example $EXAMPLE.")
        if (text.any { it.isWhitespace() }) return AddressResult.Invalid("An address can't contain spaces. It should look like $EXAMPLE.")

        val scheme = text.substringBefore("://", "").lowercase()
        if (scheme.isNotEmpty() && scheme != "https" && scheme != "http") {
            return AddressResult.Invalid("The address has to start with https:// (or http:// on your own network).")
        }
        val rest = if (scheme.isEmpty()) text else text.substringAfter("://")
        val authority = bracketIpv6(rest.takeWhile { it != '/' && it != '\\' && it != '?' && it != '#' })
        if ('@' in authority) return AddressResult.Invalid("Enter only the server's address, without a user name or email: $EXAMPLE.")

        val url = "${scheme.ifEmpty { "https" }}://$authority/".toHttpUrlOrNull()
        if (url == null || !hostLooksRight(url.host)) return AddressResult.Invalid(NOT_AN_ADDRESS)
        if (!isAllowed(url)) {
            return AddressResult.Invalid("http:// only works on your own network. Use https://${url.host} instead.")
        }
        return AddressResult.Valid(originOf(url))
    }

    /** True for https, and for http to a [local][isLocalHost] host. */
    fun isAllowed(url: HttpUrl): Boolean = url.isHttps || isLocalHost(url.host)

    /**
     * Hosts that can only be on this device or its own network: `localhost`, `*.local`, single-label names (`nas`),
     * and loopback, private, link-local and shared (100.64.0.0/10, used by VPN meshes) IP addresses.
     */
    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().removePrefix("[").removeSuffix("]").removeSuffix(".")
        if (h.isEmpty()) return false
        if (':' in h) return isLocalIpv6(h)
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
        if ('.' !in h) return !NUMERIC_HOST.matches(h) // resolvers read a bare number as an IPv4 address
        return isLocalIpv4(h)
    }

    /** The same ranges as [isLocalHost], for an address that is actually being connected to. */
    fun isLocalAddress(address: InetAddress): Boolean =
        address.isLoopbackAddress || isLocalHost(address.hostAddress.orEmpty().substringBefore('%'))

    /**
     * [raw] (an address a server sent) in normal form if it is one the app may open: http(s), and http only on the local
     * network. Null for everything else: `file:`, `content:`, `intent:`, `data:`, network shares, relative paths.
     */
    fun webUrl(raw: String?): String? = raw?.toHttpUrlOrNull()?.takeIf(::isAllowed)?.toString()

    /** What people read and type: `https://` is implied, `http://` is worth showing. */
    fun display(url: String): String = url.removePrefix("https://").trimEnd('/')

    /** Scheme, host and non-default port of [url]. */
    fun originOf(url: HttpUrl): String =
        HttpUrl.Builder().scheme(url.scheme).host(url.host).port(url.port).build().toString().trimEnd('/')

    private fun bracketIpv6(authority: String): String =
        if (authority.count { it == ':' } >= 2 && !authority.startsWith("[")) "[$authority]" else authority

    /** [HttpUrl] lets some odd characters through; only letters, digits, `-`, `_` and dots make a host name here. */
    private fun hostLooksRight(host: String): Boolean =
        ':' in host || (host.any { it.isLetterOrDigit() } && host.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' || it == '.' })

    private fun isLocalIpv4(host: String): Boolean {
        val parts = host.split('.')
        // A leading zero means octal to some resolvers, so "010.0.0.1" isn't a private address.
        if (parts.size != 4 || parts.any { it.isEmpty() || it.length > 3 || !it.all(Char::isDigit) || (it.length > 1 && it[0] == '0') }) return false
        val (a, b) = parts.map { it.toInt() }.also { n -> if (n.any { it > 255 }) return false }
        return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 100 && b in 64..127)
    }

    private fun isLocalIpv6(host: String): Boolean {
        if (host == "::1") return true
        val first = host.substringBefore(':').toIntOrNull(16) ?: return false
        return first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80 // unique local, link-local
    }

    private val NUMERIC_HOST = Regex("""\d+|0x[0-9a-f]*""")
    private const val NOT_AN_ADDRESS = "That doesn't look like a server address. It should look like $EXAMPLE or $LOCAL_EXAMPLE."
}
