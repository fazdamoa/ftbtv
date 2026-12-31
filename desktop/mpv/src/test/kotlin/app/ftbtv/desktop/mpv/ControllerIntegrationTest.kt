package app.ftbtv.desktop.mpv

import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.player.PlaybackController
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.desktop.mpv.binding.LibMpvLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The shared PlaybackController driving the real libmpv engine: a stream URL that 404s (source_gone) or 410s
 * (expired) must make the controller re-POST /v1/play (with excludeSourceIds for 404) and continue playing.
 * Uses the MKV from [MpvEngineIntegrationTest.makeMedia]. Run with `FTBTV_MPV_IT=1 ./gradlew :mpv:test`.
 */
@Category(MpvIntegration::class)
class ControllerIntegrationTest {
    private val server = MockWebServer()
    private val mainExecutor = Executors.newSingleThreadExecutor { Thread(it, "test-main") }
    private val scope = CoroutineScope(SupervisorJob() + mainExecutor.asCoroutineDispatcher())
    private val requests = CopyOnWriteArrayList<String>()
    private val playBodies = CopyOnWriteArrayList<PlayRequest>()
    private lateinit var media: ByteArray
    private var firstStream = "/s/gone"

    @Before
    fun setUp() {
        assumeTrue(System.getenv("FTBTV_MPV_IT") == "1")
        assumeTrue(LibMpvLoader.isAvailable())
        media = MpvEngineIntegrationTest.makeMedia()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requests += path
                return when (path) {
                    "/s/ok" -> MockResponse().setResponseCode(302).setHeader("Location", server.url("/media/test.mkv"))
                    "/s/gone" -> MockResponse().setResponseCode(404)
                    "/s/expired" -> MockResponse().setResponseCode(410)
                    "/media/test.mkv" -> {
                        val m = Regex("""bytes=(\d+)-(\d*)""").find(request.getHeader("Range").orEmpty())
                        val start = m?.groupValues?.get(1)?.toInt() ?: 0
                        val end = m?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }?.toInt()?.coerceAtMost(media.size - 1) ?: (media.size - 1)
                        MockResponse().setResponseCode(if (m != null) 206 else 200).setHeader("Accept-Ranges", "bytes")
                            .apply { if (m != null) setHeader("Content-Range", "bytes $start-$end/${media.size}") }
                            .setBody(Buffer().write(media, start, end - start + 1))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        scope.cancel()
        mainExecutor.shutdown()
        mainExecutor.awaitTermination(5, TimeUnit.SECONDS)
        runCatching { server.shutdown() }
    }

    /** The demo API, except that /v1/play hands out our MockWebServer stream URLs: [firstStream] first, then a good one. */
    private fun api(): FtbtvApi {
        val fake = FakeFtbtvApi(latencyMs = 0)
        return object : FtbtvApi by fake {
            override suspend fun play(body: PlayRequest): PlayResult {
                playBodies += body
                val r = fake.play(body) as PlayResult.Ready
                val path = if (playBodies.size == 1) firstStream else "/s/ok"
                return PlayResult.Ready(r.playback.copy(streamUrl = server.url(path).toString(), resumePositionMs = 0, durationMs = null))
            }
        }
    }

    private fun run(first: String): Pair<PlaybackController, MpvEngine> {
        firstStream = first
        val onMain = { block: () -> Any? -> mainExecutor.submit(block).get(10, TimeUnit.SECONDS) }
        val engine = onMain {
            MpvEngine(
                settings = MpvSettings(output = MpvVideoOutput.Headless, cacheMegabytes = 16, readaheadSeconds = 10, logLevel = "error"),
                prober = OkHttpStreamProber(OkHttpClient()), mainExecutor = mainExecutor, logger = { _, _, _ -> },
            )
        } as MpvEngine
        val controller = onMain {
            PlaybackController(
                repo = PlaybackRepository(api(), DataChanges()),
                engine = engine,
                deviceProfile = { DesktopDeviceProfileMapper.map(DesktopCapabilities("it", listOf(1920 to 1080), false), null) },
                scope = scope,
                deviceLanguage = "en",
            ).also { it.start("m603") }
        } as PlaybackController
        val deadline = System.currentTimeMillis() + 25_000
        while (System.currentTimeMillis() < deadline && controller.state.value.phase != PlaybackPhase.Playing) Thread.sleep(50)
        return controller to engine
    }

    private fun release(c: PlaybackController) = mainExecutor.submit { c.release() }.get(10, TimeUnit.SECONDS)

    @Test fun `404 stream re-resolves with the failed source excluded and plays`() {
        val (c, _) = run("/s/gone")
        val s = c.state.value
        try {
            assertEquals("phase=${s.phase} error=${s.error} requests=$requests", PlaybackPhase.Playing, s.phase)
            assertEquals(2, playBodies.size)
            val firstSource = s.excludedSourceIds.single()
            assertEquals(listOf(firstSource), playBodies[1].excludeSourceIds)
            assertNotEquals(firstSource, s.playback!!.source.sourceId)
            assertTrue(requests.indexOf("/s/gone") < requests.indexOf("/s/ok"))
            assertTrue(c.tracks.value.audio.isNotEmpty())
        } finally {
            release(c)
        }
    }

    @Test fun `410 stream starts a fresh session for the same source`() {
        val (c, _) = run("/s/expired")
        val s = c.state.value
        try {
            assertEquals("phase=${s.phase} error=${s.error} requests=$requests", PlaybackPhase.Playing, s.phase)
            assertEquals(2, playBodies.size)
            assertTrue(playBodies[1].excludeSourceIds.isNullOrEmpty())
            assertTrue(s.excludedSourceIds.isEmpty())
        } finally {
            release(c)
        }
    }
}
