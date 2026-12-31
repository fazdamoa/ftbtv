package app.ftbtv.desktop.mpv

import app.ftbtv.core.data.net.ServerAddress
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * mpv doesn't expose the HTTP status of a failed open, but [app.ftbtv.core.player.PlaybackController]
 * needs it (404 ⇒ source gone, 410/403 ⇒ expired session). After mpv reports a load/network failure the engine asks
 * the URL itself.
 */
fun interface StreamProber {
    /** The HTTP status [url] answers with now, or null when it couldn't be reached / isn't http(s). Blocking. */
    fun status(url: String): Int?
}

/**
 * What mpv may be told to open. The addresses come from the server, and mpv would also take files, network shares and its
 * own protocols, so only http(s) addresses that follow the app's rule ([ServerAddress.isAllowed]: plain http only to the
 * local network) are allowed. OkHttp's parser forgives more than mpv's (`https:x`, backslashes, spaces), so the text must
 * also be a plain address that both read the same way.
 */
internal fun mayOpen(url: String): Boolean =
    PLAIN_HTTP.matches(url) && url.toHttpUrlOrNull()?.let(ServerAddress::isAllowed) ?: false

private val PLAIN_HTTP = Regex("""https?://[^\\/?#\s\p{Cntrl}][^\\\s\p{Cntrl}]*""", RegexOption.IGNORE_CASE)

/**
 * A ranged GET (`Range: bytes=0-0`) without following redirects: `/s/<token>` answers 302 when the source is fine,
 * 404 `source_gone`, 410 `expired_token`. Nothing is downloaded beyond the headers (and at most one byte).
 * An address, or a redirect to one, that breaks the http rule ([mayOpen]) counts as unreachable, so it's never retried.
 * Pass the app's shared OkHttp client (its interceptors don't add auth to `/s/`; the token is the credential).
 */
class OkHttpStreamProber(base: OkHttpClient = OkHttpClient(), private val userAgent: String? = null) : StreamProber {
    private val client = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    override fun status(url: String): Int? {
        if (!mayOpen(url)) return null
        val request = Request.Builder().url(url).header("Range", "bytes=0-0")
            .apply { userAgent?.let { header("User-Agent", it) } }
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val from = response.request.url
                val target = if (response.isRedirect) response.header("Location")?.let(from::resolve) else null
                val insecure = target != null && (!ServerAddress.isAllowed(target) || (from.isHttps && !target.isHttps))
                if (insecure) null else response.code
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** How a probed status is handled. */
enum class ProbeVerdict {
    /** 404/410/403: hand to the controller (re-resolve). */
    ReportHttp,

    /** 2xx/3xx: the URL is fine, the failure was transient (dropped connection, expired CDN link mid-file): reload here. */
    Recoverable,

    /** Anything else (5xx, 401, unreachable): report as a generic failure. */
    Report,
}

object ProbeVerdicts {
    fun of(status: Int?): ProbeVerdict = when (status) {
        404, 410, 403 -> ProbeVerdict.ReportHttp
        null -> ProbeVerdict.Report
        in 200..399 -> ProbeVerdict.Recoverable
        else -> ProbeVerdict.Report
    }
}
