package app.ftbtv.core.data.net

import app.ftbtv.core.data.auth.AuthInterceptor
import app.ftbtv.core.data.auth.TokenAuthenticator
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit

/**
 * One OkHttp connection pool, four clients, all of which refuse plain http outside the local network ([CleartextGuard]):
 * - [api]: JSON API with base-URL rewrite, bearer token and refresh-on-401.
 * - [bare]: base-URL rewrite only (used for `/v1/auth/refresh` itself, so refresh never recurses).
 * - [media]: no auth, follows redirects (the `/s/{token}` → 302 → TorBox CDN hop) for ExoPlayer, Coil and app updates.
 * - [probe]: no auth, no rewrite, short timeouts; checks an address before it becomes the server ([ServerChecker]).
 */
class HttpClients(
    baseUrl: () -> String,
    userAgent: String,
    debugLogging: Boolean,
    authInterceptorFactory: (() -> AuthInterceptor)? = null,
    authenticatorFactory: (() -> TokenAuthenticator)? = null,
) {
    /** Plain client used only to bootstrap DNS-over-HTTPS lookups. */
    private val dohBootstrap: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    val root: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .dns(FallbackDns.create(dohBootstrap)) // system DNS, then DoH if the system resolver can't find the host
        .addInterceptor(UserAgentInterceptor(userAgent))
        .addNetworkInterceptor(CleartextGuard) // every hop, redirects included
        .build()

    val bare: OkHttpClient = root.newBuilder()
        .addInterceptor(BaseUrlInterceptor(baseUrl))
        .addInterceptor(CleartextGuard)
        .apply { if (debugLogging) addInterceptor(logging()) }
        .build()

    val api: OkHttpClient by lazy {
        bare.newBuilder()
            .apply {
                authInterceptorFactory?.let { interceptors().add(0, it()) } // before logging, so the log shows the request
                authenticatorFactory?.let { authenticator(it()) }
            }
            .build()
    }

    val media: OkHttpClient = root.newBuilder()
        .addInterceptor(CleartextGuard)
        .followRedirects(true)
        .followSslRedirects(true) // a local http server redirects to an https CDN; https → http is refused by the guard
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    val probe: OkHttpClient by lazy {
        root.newBuilder()
            .addInterceptor(CleartextGuard)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private fun logging() = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
        redactHeader("Authorization")
    }
}

private class UserAgentInterceptor(private val ua: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain) =
        chain.proceed(chain.request().newBuilder().header("User-Agent", ua).build())
}
