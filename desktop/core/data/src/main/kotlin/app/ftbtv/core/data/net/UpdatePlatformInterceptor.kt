package app.ftbtv.core.data.net

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Adds `platform=<platform>` to `GET /v1/app/update` (the server then offers the Windows installer instead of the
 * APK). The shared FtbtvApi signature stays Android's; the versionCode sent is the desktop's own (BuildInfo).
 * Matches the path suffix, so a server URL with a path prefix still works. Other requests pass through untouched.
 */
class UpdatePlatformInterceptor(private val platform: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        if (!url.encodedPath.trimEnd('/').endsWith(UPDATE_PATH) || url.queryParameter("platform") != null) return chain.proceed(request)
        return chain.proceed(request.newBuilder().url(url.newBuilder().addQueryParameter("platform", platform).build()).build())
    }

    companion object {
        const val UPDATE_PATH = "/v1/app/update"
    }
}
