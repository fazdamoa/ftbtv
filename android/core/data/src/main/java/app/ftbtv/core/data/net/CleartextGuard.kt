package app.ftbtv.core.data.net

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.Proxy

/** No server address has been set, so there is nowhere to send the request. */
class NoServerAddressException : IOException("No server address has been set yet.")

/** The request (or a redirect) would have gone over plain http to somewhere that isn't on the local network. */
class CleartextBlockedException(url: HttpUrl) :
    IOException("Blocked an insecure connection to ${url.host}. Plain http is only allowed on your own network.")

/**
 * Enforces [ServerAddress.isAllowed] on every request. Android's network security config can only allow cleartext for
 * hosts known at build time, so the app allows it there and this is what actually keeps it to the local network.
 *
 * Installed as a network interceptor it sees each hop: it also refuses any redirect from https to http. Installed as an
 * application interceptor as well, it refuses before a connection is opened.
 *
 * A name doesn't prove where a host is (`nas` may resolve to a public address), so for http the network interceptor also
 * checks the address it is connected to. That happens before anything is sent.
 */
object CleartextGuard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!ServerAddress.isAllowed(url)) throw CleartextBlockedException(url)
        if (!url.isHttps) chain.connection()?.route()?.let { route ->
            // Behind a proxy there's no telling where the request really goes.
            val local = route.proxy.type() == Proxy.Type.DIRECT && route.socketAddress.address?.let(ServerAddress::isLocalAddress) == true
            if (!local) throw CleartextBlockedException(url)
        }
        val response = chain.proceed(chain.request())
        if (url.isHttps && response.code in REDIRECTS) {
            val target = response.header("Location")?.let(url::resolve)
            if (target != null && !target.isHttps) {
                response.close()
                throw CleartextBlockedException(target)
            }
        }
        return response
    }

    private val REDIRECTS = setOf(300, 301, 302, 303, 307, 308)
}
