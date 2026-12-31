package app.ftbtv.desktop.mpv

import app.ftbtv.core.player.EngineState
import app.ftbtv.core.player.LoadRequest
import app.ftbtv.core.player.ResolvedTrackPreferences
import app.ftbtv.desktop.mpv.binding.LibMpvLoader
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A hostile server against a real libmpv (run like [MpvEngineIntegrationTest]): whatever it answers for a video, mpv
 * must not open files of this PC or leave https.
 */
@Category(MpvIntegration::class)
class UntrustedServerIntegrationTest {
    private val main = Executors.newSingleThreadExecutor { Thread(it, "test-main") }
    private val listener = RecordingListener()
    private lateinit var engine: MpvEngine
    private lateinit var localFile: File
    private var body: (RecordedRequest) -> MockResponse = { MockResponse().setResponseCode(404) }
    private val server = MockWebServer().apply { dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = body(request) } }
    private val other = MockWebServer()

    @Before fun start() {
        assumeTrue("libmpv not available", LibMpvLoader.isAvailable())
        val media = MpvEngineIntegrationTest.makeMedia()
        localFile = File("build/mpv-it/test.mkv").absoluteFile
        assertTrue(localFile.isFile)
        other.dispatcher = MediaDispatcher(media)
        other.start()
        engine = onMain {
            MpvEngine(
                MpvSettings(output = MpvVideoOutput.Headless, cacheMegabytes = 16, cacheBackMegabytes = 8, networkTimeoutSeconds = 5),
                prober = { null }, mainExecutor = main, logger = { l, p, t -> println("mpv[$p/$l] $t") },
            ).also { it.setListener(listener) }
        }
    }

    @After fun stop() {
        if (::engine.isInitialized) onMain { engine.release() }
        main.shutdown()
        main.awaitTermination(5, TimeUnit.SECONDS)
        runCatching { server.shutdown() }
        runCatching { other.shutdown() }
    }

    private fun <T> onMain(block: () -> T): T = main.submit(block).get(10, TimeUnit.SECONDS)

    /** Loads [url]; true when it played, false when it was refused with an error. */
    private fun plays(url: String): Boolean {
        listener.states.clear()
        listener.errors.clear()
        onMain { engine.load(LoadRequest(url, "video/x-matroska", 0, "Test", tracks = ResolvedTrackPreferences(listOf("en"), emptyList(), false))) }
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (onMain { engine.isPlaying }) return true
            if (listener.errors.isNotEmpty()) {
                Thread.sleep(700) // nothing may start after the error either
                return onMain { engine.isPlaying } || EngineState.Ready in listener.states
            }
            Thread.sleep(50)
        }
        throw AssertionError("neither played nor failed: $url, states=${listener.states}")
    }

    @Test fun `a list instead of a video can't reach local files`() {
        server.start()
        val p = localFile.path
        val lists = mapOf(
            "m3u" to "#EXTM3U\n$p\n",
            "m3u-uri" to "#EXTM3U\nfile://$p\n",
            "hls" to "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:60\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:60,\nfile://$p\n#EXT-X-ENDLIST\n",
            "pls" to "[playlist]\nFile1=$p\nNumberOfEntries=1\n",
            "edl" to "# mpv EDL v0\n$p,0,10\n",
            "cue" to "FILE \"$p\" WAVE\n  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n",
            "concat" to "ffconcat version 1.0\nfile '$p'\n",
            "concat-uri" to "ffconcat version 1.0\nfile 'file:$p'\n",
        )
        for ((name, text) in lists) {
            body = { MockResponse().setBody(text) }
            for (suffix in listOf("", ".$name")) assertFalse(name, plays(server.url("/s/$name$suffix").toString()))
        }
    }

    @Test fun `an https address is never left for plain http`() {
        val cert = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val pem = File("build/mpv-it/ca.pem").apply { writeText(cert.certificatePem()) }
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        server.start()
        onMain { engine.command("set", "tls-ca-file", pem.absolutePath) }
        val media = MediaDispatcher(localFile.readBytes())
        fun redirect(to: String) { body = { if (it.path == "/media") media.dispatch(it) else MockResponse().setResponseCode(302).setHeader("Location", to) } }

        redirect(server.url("/media").toString())
        assertTrue("control: https to https", plays(server.url("/s/a").toString()))

        redirect(other.url("/video").toString())
        assertFalse(plays(server.url("/s/b").toString()))
        assertEquals("the http address was never asked", 0, other.requestCount)
    }
}
