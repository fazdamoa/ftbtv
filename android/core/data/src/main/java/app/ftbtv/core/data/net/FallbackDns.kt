package app.ftbtv.core.data.net

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * System DNS first; if it can't resolve the name, ask DNS-over-HTTPS resolvers (Cloudflare, then Google).
 *
 * Why: a resolver that looked up a hostname before it existed keeps the NXDOMAIN for the zone's negative TTL
 * (30 min on Cloudflare, longer on some home routers), and some networks' resolvers are just broken. The browser often
 * still works (it may use its own DoH), so the app shouldn't be the one thing that can't reach the server.
 * Names that only exist on the local network (`nas`, `media.local`) are never sent to a public resolver.
 * The DoH endpoints are contacted by IP (bootstrap), so this works even when system DNS is completely down.
 */
class FallbackDns(
    private val primary: Dns = Dns.SYSTEM,
    private val fallbacks: List<Dns>,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        var last: UnknownHostException
        try {
            return primary.lookup(hostname)
        } catch (e: UnknownHostException) {
            last = e
        }
        if (ServerAddress.isLocalHost(hostname)) throw last
        for (dns in fallbacks) {
            try {
                val r = dns.lookup(hostname)
                if (r.isNotEmpty()) return r
            } catch (e: UnknownHostException) {
                last = e
            } catch (e: Exception) {
                last = UnknownHostException("$hostname: ${e.message}").apply { initCause(e) }
            }
        }
        throw last
    }

    companion object {
        /** Built on a minimal client (no interceptors) so DoH requests don't recurse through the app's stack. */
        fun create(bootstrapClient: OkHttpClient): FallbackDns {
            fun ips(vararg a: String) = a.map { InetAddress.getByName(it) } // literals: no DNS query
            val cloudflare = DnsOverHttps.Builder().client(bootstrapClient)
                .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                .bootstrapDnsHosts(ips("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001"))
                .includeIPv6(true).build()
            val google = DnsOverHttps.Builder().client(bootstrapClient)
                .url("https://dns.google/dns-query".toHttpUrl())
                .bootstrapDnsHosts(ips("8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844"))
                .includeIPv6(true).build()
            return FallbackDns(Dns.SYSTEM, listOf(cloudflare, google))
        }
    }
}
