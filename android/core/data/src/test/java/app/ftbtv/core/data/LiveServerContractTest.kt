package app.ftbtv.core.data

import app.ftbtv.core.data.api.RetrofitFtbtvApi
import app.ftbtv.core.data.net.BaseUrlInterceptor
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.LoginRequest
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.ProgressEvent
import app.ftbtv.core.model.ProgressRequest
import app.ftbtv.core.model.Quality
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Drives the real Retrofit client against a running dev server to prove the Kotlin DTOs and the Python server agree.
 * Skipped unless FTBTV_LIVE_BASE (e.g. http://127.0.0.1:8100), FTBTV_LIVE_USER and FTBTV_LIVE_PASSWORD are set.
 * Only plays items already in the library with a 4K TV profile, so it never adds anything to TorBox.
 */
class LiveServerContractTest {
    private val base = System.getenv("FTBTV_LIVE_BASE")
    private var token: String? = null

    private val api by lazy {
        val client = OkHttpClient.Builder()
            .addInterceptor(BaseUrlInterceptor { base!! })
            .addInterceptor { chain ->
                val t = token
                val req = if (t == null) chain.request() else chain.request().newBuilder().header("Authorization", "Bearer $t").build()
                chain.proceed(req)
            }
            .followRedirects(false)
            .build()
        RetrofitFtbtvApi(client) to client
    }

    private val tv = DeviceProfile(
        model = "contract-test-tv", formFactor = FormFactor.Tv, maxWidth = 3840, maxHeight = 2160,
        videoCodecs = listOf("h264", "hevc", "av1"), hdr = listOf("hdr10", "hlg", "dv"), dolbyVisionProfiles = listOf(5, 8),
        audioDecode = listOf("aac", "ac3", "eac3", "dts", "truehd", "flac", "opus"),
        audioPassthrough = listOf("ac3", "eac3", "dts", "dtshd", "truehd"),
        containers = listOf("mkv", "mp4", "webm", "ts"), quality = Quality.Best,
    )

    @Test
    fun everyEndpointDecodes() = runBlocking {
        assumeTrue("set FTBTV_LIVE_BASE to run", base != null)
        val (a, client) = api
        val log = mutableListOf<String>()
        fun ok(name: String, detail: Any? = "") = log.add("OK  $name ${detail ?: ""}".trim())

        ok("health", a.health().ok)
        val tokens = a.login(LoginRequest(System.getenv("FTBTV_LIVE_USER"), System.getenv("FTBTV_LIVE_PASSWORD"), "contract-test", DeviceKind.Tv))
        token = tokens.accessToken
        ok("login", tokens.user.username)
        ok("me", a.me().username)
        ok("sessions", a.sessions().size)

        val home = a.home()
        ok("home", "hero=${home.hero.size} rows=${home.rows.map { it.id }}")
        ok("genres", a.genres().movie.size)
        ok("browse movie trending", a.browse(MediaType.Movie, page = 1).items.size)
        ok("search", a.search("dune").items.firstOrNull()?.title)
        val movies = a.library(MediaType.Movie)
        val shows = a.library(MediaType.Show)
        ok("library", "movies=${movies.items.size}/${movies.totalPages}p shows=${shows.items.size}")

        val movie = movies.items.first()
        val movieDetail = a.item(movie.id)
        ok("item movie", "${movieDetail.title} cast=${movieDetail.cast.size} similar=${movieDetail.similar.size}")
        ok("ratings", movieDetail.ratings)
        ok("reviews", "${movieDetail.reviews.size} first=${movieDetail.reviews.firstOrNull()?.author}")
        ok("subtitle status", a.subtitleStatus())
        val show = a.item(shows.items.first().id)
        ok("item show", "${show.title} seasons=${show.seasons?.size} nextUp=${show.nextUp?.id}")
        val season = a.season(show.id, show.seasons!!.first { it.number >= 1 }.number)
        ok("season", "${season.episodes.size} episodes")
        ok("item episode", a.item(season.episodes.first().id).title)

        a.addToWatchlist(movie.id); ok("watchlist", a.watchlist().items.any { it.id == movie.id }); a.removeFromWatchlist(movie.id)
        a.follow(show.id); ok("follows", a.follows().size); a.unfollow(show.id)

        val played = a.play(PlayRequest(itemId = movie.id, device = tv))
        check(played is PlayResult.Ready) { "expected Ready for a library movie, got $played" }
        val pb = played.playback
        ok("play", "${pb.source.label} mime=${pb.mimeType} next=${pb.next?.id}")
        client.newCall(Request.Builder().url(pb.streamUrl).head().build()).execute().use { r ->
            assertEquals(302, r.code)
            assertTrue(r.header("Location")!!.startsWith("https://"))
            ok("stream redirect", r.code)
        }
        a.progress(ProgressRequest(movie.id, pb.playSessionId, 120_000, 5_000_000, ProgressEvent.Pause)); ok("progress")
        a.setWatched(movie.id); a.clearWatched(movie.id); ok("watched/unwatched")
        ok("requests", a.requests().size)
        ok("app update", a.appUpdate(1).latest?.versionName)

        // clean up: revoke the sessions this test created (the device-flow one is revoked via the API below)
        val dev = a.deviceStart("contract-test-tv")
        a.deviceApprove(dev.userCode)
        ok("device code flow", a.devicePoll(dev.deviceCode).user.username)
        ok("refresh", a.refresh(tokens.refreshToken).expiresIn)
        println(log.joinToString("\n"))
        // clean up: other test sessions first, then this one
        a.sessions().filter { it.deviceName.startsWith("contract-test") && !it.current }.forEach { a.revokeSession(it.sessionId) }
        a.logout()

    }
}
