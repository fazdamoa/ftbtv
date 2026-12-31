package app.ftbtv.core.data.auth

import app.ftbtv.core.data.net.BaseUrlInterceptor
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Adds `Authorization: Bearer …` to every API call except the public endpoints listed in docs/api.md.
 *
 * Only requests addressed to [BaseUrlInterceptor.PLACEHOLDER_BASE] get it: those, and no others, are about to be sent to
 * the configured server (exactly its scheme, host and port). A full address that came out of a server's answer never
 * does, so it can't lead the token somewhere else. OkHttp drops the header on redirects to another origin.
 */
class AuthInterceptor(private val tokenStore: TokenStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = tokenStore.accessToken
        if (token == null || !isForServer(request.url) || isPublic(request.url.encodedPath) || request.header("Authorization") != null) {
            return chain.proceed(request)
        }
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
    }

    private fun isForServer(url: HttpUrl) = url.scheme == "http" && url.host == BaseUrlInterceptor.PLACEHOLDER_HOST && url.port == 80

    companion object {
        private val PUBLIC_SUFFIXES = listOf(
            "/healthz", "/v1/auth/login", "/v1/auth/register", "/v1/auth/refresh",
            "/v1/auth/device/start", "/v1/auth/device/poll", "/link",
        )

        fun isPublic(path: String): Boolean =
            PUBLIC_SUFFIXES.any { path.endsWith(it) } || "/s/" in path || "/downloads/" in path
    }
}
