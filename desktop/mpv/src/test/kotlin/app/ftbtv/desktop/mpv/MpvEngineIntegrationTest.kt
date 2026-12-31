package app.ftbtv.desktop.mpv

import app.ftbtv.core.player.EngineState
import app.ftbtv.core.player.ExternalSubtitle
import app.ftbtv.core.player.LoadRequest
import app.ftbtv.core.player.ResolvedTrackPreferences
import app.ftbtv.core.player.TrackLists
import app.ftbtv.desktop.mpv.binding.LibMpvLoader
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.experimental.categories.Category
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Against a real libmpv (`vo=null ao=null`): FTBTV_MPV_IT=1 ./gradlew :mpv:test
 * libmpv: -Dftbtv.mpvDir (the build sets it from FTBTV_MPV_DIR, default ~/.cache/ftbtv-desktop/libmpv-linux/lib).
 * Media: a 60 s MKV (H.264, English AAC [default flag] + German AC3 5.1, English SRT + forced German SRT) made with
 * ffmpeg (FTBTV_FFMPEG, default the one on the PATH) and served by MockWebServer with range support,
 * behind a `/s/…` 302 like the real server. One test also plays a public Big Buck Bunny clip (skipped offline).
 */
@Category(MpvIntegration::class)
class MpvEngineIntegrationTest {

    companion object {
        private lateinit var media: ByteArray
        private val workDir = File("build/mpv-it")
        const val PUBLIC_CLIP = "https://test-videos.co.uk/vids/bigbuckbunny/mp4/h264/360/Big_Buck_Bunny_360_10s_1MB.mp4"

        @BeforeClass @JvmStatic
        fun setUp() {
            assumeTrue("FTBTV_MPV_IT=1 to run", System.getenv("FTBTV_MPV_IT") == "1")
            assumeTrue("libmpv not found in ${LibMpvLoader.mpvDir()}", LibMpvLoader.isAvailable())
            media = makeMedia()
        }

        @AfterClass @JvmStatic
        fun cleanUp() {
            workDir.listFiles()?.filter { it.name.endsWith(".srt") }?.forEach { it.delete() }
        }

        /** Creates (once) and returns the test MKV; skips the calling test when ffmpeg is missing. */
        fun makeMedia(): ByteArray {
            workDir.mkdirs()
            val out = File(workDir, "test.mkv")
            if (out.isFile && out.length() > 0) return out.readBytes()
            val ffmpeg = System.getenv("FTBTV_FFMPEG")
                ?: System.getenv("PATH").orEmpty().split(File.pathSeparator).map { File(it, "ffmpeg").path }.firstOrNull { File(it).canExecute() }
            assumeTrue("ffmpeg not found (set FTBTV_FFMPEG)", ffmpeg != null && File(ffmpeg).canExecute())
            ffmpeg!!
            val eng = File(workDir, "eng.srt").apply { writeText(srt("Hello")) }
            val ger = File(workDir, "ger.srt").apply { writeText(srt("Hallo (forced)")) }
            val cmd = listOf(
                ffmpeg, "-y", "-loglevel", "error",
                "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24:duration=60",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=60",
                "-f", "lavfi", "-i", "sine=frequency=880:duration=60",
                "-i", eng.path, "-i", ger.path,
                "-map", "0:v", "-map", "1:a", "-map", "2:a", "-map", "3", "-map", "4",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "40", "-g", "48",
                "-c:a:0", "aac", "-b:a:0", "32k", "-c:a:1", "ac3", "-b:a:1", "96k", "-ac:a:1", "6",
                "-c:s", "srt",
                "-metadata:s:a:0", "language=eng", "-metadata:s:a:1", "language=ger",
                "-metadata:s:s:0", "language=eng", "-metadata:s:s:1", "language=ger",
                "-disposition:a:0", "default", "-disposition:a:1", "0", "-disposition:s:0", "0", "-disposition:s:1", "forced",
                out.path,
            )
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val log = p.inputStream.bufferedReader().readText()
            check(p.waitFor(120, TimeUnit.SECONDS) && p.exitValue() == 0) { "ffmpeg failed: $log" }
            return out.readBytes()
        }

        private fun srt(text: String) = (0 until 30).joinToString("\n") { i ->
            val s = i * 2
            "${i + 1}\n00:00:${"%02d".format(s)},000 --> 00:00:${"%02d".format(s + 1)},500\n$text $i\n"
        }
    }

    private val server = MockWebServer()
    private val main = Executors.newSingleThreadExecutor { Thread(it, "test-main") }
    private val listener = RecordingListener()
    private val requests = CopyOnWriteArrayList<String>()
    private lateinit var engine: MpvEngine

    private val srtBody = srt("Side-loaded")

    @org.junit.Before
    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requests += path
                return when {
                    path == "/s/ok" -> MockResponse().setResponseCode(302).setHeader("Location", server.url("/media/test.mkv"))
                    path == "/s/public" -> MockResponse().setResponseCode(302).setHeader("Location", PUBLIC_CLIP)
                    path == "/s/gone" -> problem(404, "source_gone")
                    path == "/s/expired" -> problem(410, "expired_token")
                    path == "/media/test.mkv" -> MediaDispatcher.ranged(media, request.getHeader("Range"))
                    path == "/sub/ok.srt" -> MockResponse().setHeader("Content-Type", "application/x-subrip").setBody(srtBody)
                    path == "/sub/gone.srt" -> problem(404, "not_found")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        engine = onMain {
            MpvEngine(
                settings = MpvSettings(output = MpvVideoOutput.Headless, appVersion = "it", cacheMegabytes = 16, cacheBackMegabytes = 8, readaheadSeconds = 10, logLevel = "error"),
                prober = OkHttpStreamProber(OkHttpClient()),
                mainExecutor = main,
                logger = { level, prefix, text -> if (level == "error" || level == "fatal") println("mpv[$prefix] $text") },
            ).also { it.setListener(listener) }
        }
    }

    @After
    fun stop() {
        onMain { engine.release() }
        main.shutdown()
        main.awaitTermination(5, TimeUnit.SECONDS)
        server.shutdown()
    }

    private fun problem(code: Int, type: String) = MockResponse().setResponseCode(code)
        .setHeader("Content-Type", "application/problem+json").setBody("""{"type":"$type","status":$code}""")

    private fun <T> onMain(block: () -> T): T = main.submit(block).get(10, TimeUnit.SECONDS)

    private fun await(what: String, timeoutMs: Long = 20_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (onMain(cond)) return
            Thread.sleep(50)
        }
        throw AssertionError("timed out waiting for $what; states=${listener.states} errors=${listener.errors} requests=$requests")
    }

    private fun request(url: String, start: Long = 0, audio: List<String> = listOf("de", "en"), subs: List<ExternalSubtitle> = emptyList(), select: String? = null) =
        LoadRequest(url, "video/x-matroska", start, "Test", tracks = ResolvedTrackPreferences(audio, emptyList(), false), externalSubtitles = subs, selectExternalId = select)

    private fun tracks(): TrackLists = onMain { engine.tracks() }

    @Test fun `plays through a 302, picks the preferred audio over the default flag, seeks and reports positions`() {
        onMain { engine.load(request(server.url("/s/ok").toString(), start = 5_000)) }
        await("playing") { engine.isPlaying }
        assertEquals(EngineState.Ready, listener.states.last())
        assertTrue(listener.states.first() == EngineState.Buffering)
        assertTrue(requests.contains("/s/ok"))

        await("tracks") { engine.tracks().audio.size == 2 }
        val t = tracks()
        println("tracks: $t")
        assertEquals(listOf("en", "de"), t.audio.map { it.language })
        assertEquals("de", t.audio.single { it.selected }.language) // German preferred although English has the default flag
        assertEquals(2, t.subtitles.size)
        assertTrue(t.subtitles.single { it.language == "de" }.forced)
        // Subtitles off, German audio ⇒ the forced German track is still shown, the English one isn't.
        assertEquals("de", t.subtitles.singleOrNull { it.selected }?.language)
        assertEquals("180p · H.264", t.video.single().label)

        val p0 = onMain { engine.positionMs }
        assertTrue("start position honoured: $p0", p0 in 4_500..8_000)
        await("duration") { engine.durationMs in 59_000..61_000 }
        await("position advances") { engine.positionMs > p0 + 800 }

        onMain { engine.seekTo(40_000) }
        await("seeked") { engine.positionMs in 40_000..43_000 && engine.isPlaying }

        val audioEn = t.audio.single { it.language == "en" }.id
        onMain { engine.selectAudio(audioEn) }
        await("english audio") { engine.tracks().audio.any { it.selected && it.id == audioEn } }
        onMain { engine.selectSubtitle(null) }
        await("subs off") { engine.tracks().subtitlesOff }
        val subEn = t.subtitles.single { it.language == "en" }.id
        onMain { engine.selectSubtitle(subEn) }
        await("english subs") { engine.tracks().subtitles.any { it.selected && it.id == subEn } }

        onMain { engine.pause() }
        await("paused") { !engine.isPlaying }
        assertEquals(EngineState.Ready, listener.states.last())
        onMain { engine.play() }
        await("resumed") { engine.isPlaying }
        assertTrue(listener.errors.isEmpty())
    }

    @Test fun `plays to the end and reports Ended`() {
        onMain { engine.load(request(server.url("/s/ok").toString(), start = 57_000)) }
        await("ended", 30_000) { listener.states.lastOrNull() == EngineState.Ended }
        assertFalse(onMain { engine.isPlaying })
        assertTrue(listener.errors.isEmpty())
    }

    @Test fun `404 from the stream URL is source gone`() {
        onMain { engine.load(request(server.url("/s/gone").toString())) }
        await("error") { listener.errors.isNotEmpty() }
        val f = listener.errors.single()
        assertEquals(404, f.httpStatus)
        assertTrue(f.isSourceGone)
        assertEquals(EngineState.Idle, listener.states.last())
        assertFalse(onMain { engine.isPlaying })
    }

    @Test fun `410 from the stream URL is an expired session`() {
        onMain { engine.load(request(server.url("/s/expired").toString())) }
        await("error") { listener.errors.isNotEmpty() }
        assertTrue(listener.errors.single().isExpired)
        assertEquals(410, listener.errors.single().httpStatus)
    }

    @Test fun `side-loaded subtitles attach mid-playback, a missing one is reported with its url`() {
        onMain { engine.load(request(server.url("/s/ok").toString())) }
        await("playing") { engine.isPlaying }
        val ok = ExternalSubtitle("os1", server.url("/sub/ok.srt").toString(), "application/x-subrip", "en", "English · hash match")
        onMain { engine.attachSubtitles(listOf(ok), "os1", engine.positionMs) }
        await("external track selected") { engine.tracks().subtitles.any { it.externalId == "os1" && it.selected } }
        assertEquals("English · hash match", tracks().subtitles.single { it.externalId == "os1" }.label)
        assertTrue(onMain { engine.isPlaying }) // no reload

        val gone = ExternalSubtitle("os2", server.url("/sub/gone.srt").toString(), "application/x-subrip", "fr", "French")
        onMain { engine.attachSubtitles(listOf(ok, gone), "os2", engine.positionMs) }
        await("subtitle error") { listener.errors.isNotEmpty() }
        val f = listener.errors.single()
        assertEquals(gone.url, f.subtitleUrl)
        assertEquals(404, f.httpStatus)
        assertFalse(f.isSourceGone)
        assertTrue(onMain { engine.isPlaying }) // the stream keeps playing
    }

    @Test fun `every option we set is accepted by this libmpv`() {
        val rejected = CopyOnWriteArrayList<String>()
        val logger = MpvLogger { _, prefix, text -> if (prefix == "ftbtv" && text.startsWith("option ")) rejected += text }
        for (s in listOf(
            MpvSettings(output = MpvVideoOutput.Embedded, audioPassthrough = true),
            MpvSettings(output = MpvVideoOutput.Embedded, builtInControls = true),
            MpvSettings(output = MpvVideoOutput.Headless),
        )) {
            onMain { MpvEngine(settings = s, prober = { null }, mainExecutor = main, logger = logger) }.let { e ->
                onMain { e.applySubtitleStyle(app.ftbtv.core.data.settings.SubtitleStyle(background = app.ftbtv.core.data.settings.SubtitleBackground.Black)) }
                onMain { e.release() }
            }
        }
        // osc/ytdl are Lua scripts: missing from Lua-less builds (conda-forge's), present in the shinchiro Windows builds.
        // curl-enabled is newer than mpv 0.42.0; an mpv without it has no libcurl client to turn off.
        val optional = Regex("^option (osc|ytdl|curl-enabled)=")
        println("rejected options: $rejected")
        assertEquals(emptyList<String>(), rejected.filterNot { optional.containsMatchIn(it) })
    }

    @Test fun `public Big Buck Bunny clip through a 302 (network)`() {
        val reachable = runCatching {
            OkHttpClient().newCall(Request.Builder().url(PUBLIC_CLIP).header("Range", "bytes=0-0").build()).execute().use { it.code in 200..299 }
        }.getOrDefault(false)
        assumeTrue("public clip unreachable", reachable)
        onMain { engine.load(request(server.url("/s/public").toString(), audio = listOf("en"))) }
        await("playing", 30_000) { engine.isPlaying }
        await("tracks") { engine.tracks().video.isNotEmpty() }
        val t = tracks()
        println("public clip tracks: $t")
        assertNotNull(t.video.single().codec)
        await("duration") { engine.durationMs in 9_000..11_000 }
        onMain { engine.seekTo(5_000) }
        await("seeked") { engine.positionMs in 5_000..7_500 }
    }
}
