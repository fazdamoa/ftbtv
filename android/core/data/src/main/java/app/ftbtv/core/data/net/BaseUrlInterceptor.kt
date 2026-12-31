package app.ftbtv.core.data.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Retrofit is built once against [PLACEHOLDER_BASE]; this interceptor rewrites each request to the server address the
 * user set, so changing the server needs no rebuild of the API graph. Other hosts pass through. While no address is
 * set, requests fail with [NoServerAddressException] and nothing touches the network.
 */
class BaseUrlInterceptor(private val baseUrl: () -> String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != PLACEHOLDER_HOST) return chain.proceed(request)
        val base = parseBaseUrl(baseUrl()) ?: throw NoServerAddressException()
        return chain.proceed(request.newBuilder().url(rewrite(request.url, base)).build())
    }

    companion object {
        const val PLACEHOLDER_HOST = "ftbtv.invalid"
        const val PLACEHOLDER_BASE = "http://$PLACEHOLDER_HOST/"

        /** The stored address as a URL, or null if it is empty or not allowed (see [ServerAddress.parse]). */
        fun parseBaseUrl(raw: String): HttpUrl? =
            (ServerAddress.parse(raw) as? AddressResult.Valid)?.url?.toHttpUrlOrNull()

        internal fun rewrite(url: HttpUrl, base: HttpUrl): HttpUrl =
            url.newBuilder().scheme(base.scheme).host(base.host).port(base.port).build()
    }
}
