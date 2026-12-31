package app.ftbtv.desktop.mpv

import app.ftbtv.core.player.EngineState
import app.ftbtv.core.player.ExternalSubtitle
import app.ftbtv.core.player.LoadRequest
import app.ftbtv.core.player.ResolvedTrackPreferences
import app.ftbtv.desktop.mpv.binding.MpvC
import app.ftbtv.desktop.mpv.binding.MpvEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class MpvEngineTest {
    private val fake = FakeMpvClient()
    private val main = TestMain()
    private val probes = mutableListOf<String>()
    private var probeStatus: (String) -> Int? = { 302 }
    private val listener = RecordingListener()

    private fun engine(settings: MpvSettings = MpvSettings(output = MpvVideoOutput.Headless)) = MpvEngine(
        settings = settings,
        prober = { url -> probes += url; probeStatus(url) },
        clientFactory = { fake },
        mainExecutor = main,
        ioExecutor = Executor { it.run() },
        logger = { _, _, _ -> },
    ).also { it.setListener(listener) }

    private var engine: MpvEngine? = null

    @After
    fun tearDown() {
        engine?.release()
    }

    private val stream = "https://media.example.com/s/token"
    private fun request(start: Long = 0, subs: List<ExternalSubtitle> = emptyList(), select: String? = null) = LoadRequest(
        url = stream, mimeType = "video/x-matroska", startPositionMs = start, title = "Dune", subtitle = "2021",
        tracks = ResolvedTrackPreferences(listOf("de", "en"), emptyList(), subtitlesOn = false),
        externalSubtitles = subs, selectExternalId = select,
    )

    private val trackJson = """[
        {"id":1,"type":"video","codec":"hevc","demux-h":2160,"selected":true},
        {"id":1,"type":"audio","lang":"eng","codec":"truehd","demux-channel-count":8,"selected":true},
        {"id":2,"type":"audio","lang":"ger","codec":"eac3","codec-profile":"Dolby Digital Plus + Dolby Atmos","demux-channel-count":6},
        {"id":1,"type":"sub","lang":"eng","codec":"subrip","forced":true}
    ]"""

    /** load → file opens → first frame. */
    private fun startPlaying(e: MpvEngine, start: Long = 0) {
        e.load(request(start))
        fake.trackListJson = trackJson
        fake.emit(
            MpvEvent.StartFile(1),
            MpvEvent.FileLoaded,
            MpvEvent.PropertyChange(8, "track-list", trackJson),
            MpvEvent.PropertyChange(4, "pause", false),
            MpvEvent.PlaybackRestart,
        )
        main.drain()
    }

    @Test fun `plain http is only opened on the local network`() {
        val e = engine().also { engine = it }
        e.load(request().copy(url = "http://cdn.example.com/video.mkv"))
        main.drain()
        assertTrue(fake.commands.none { it.first() == "loadfile" })
        assertTrue(mayOpen("http://192.168.1.10:8000/s/token"))
        assertTrue(mayOpen("https://cdn.example.com/video.mkv"))
        assertTrue(mayOpen("HTTPS://cdn.example.com/video.mkv"))
        for (bad in listOf(
            "HTTP://cdn.example.com/video.mkv", "C:\\Videos\\film.mkv", "\\\\host\\share\\film.mkv", "//host/share/film.mkv", "/etc/passwd",
            "file:///C:/film.mkv", "file:/x.mkv", "smb://host/share/x", "ftp://host/x", "lavf://http://a/b", "edl://x.mkv", "memory://x",
            "av://lavfi:testsrc", "concat:https://a/b", "dvd://", "-", "", "https://", "https:cdn.example.com/x", "https:/cdn.example.com/x", "https:\\\\cdn.example.com\\x",
            " https://cdn.example.com", "https://cdn.example.com/a b", "https://cdn.example.com/a\nb",
        )) assertFalse(bad, mayOpen(bad))
    }

    @Test fun `the prober treats an insecure redirect as unreachable`() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(302).setHeader("Location", "https://cdn.example.com/v"))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(302).setHeader("Location", "http://cdn.example.com/v"))
            val url = server.url("/s/token").toString()
            assertEquals(302, OkHttpStreamProber().status(url))
            assertEquals(null, OkHttpStreamProber().status(url))
            assertEquals(null, OkHttpStreamProber().status("http://cdn.example.com/v"))
        }
    }

    @Test fun `headless engine initializes at once with null outputs and observes properties`() {
        engine = engine()
        assertTrue(fake.initialized)
        assertTrue("vo" to "null" in fake.options)
        assertTrue("ao" to "null" in fake.options)
        assertTrue(fake.observed.containsAll(listOf("time-pos", "duration", "pause", "paused-for-cache", "eof-reached", "track-list")))
    }

    @Test fun `embedded engine waits for the window and queues the load`() {
        val e = engine(MpvSettings(output = MpvVideoOutput.Embedded)).also { engine = it }
        assertFalse(fake.initialized)
        e.load(request(start = 90_000))
        assertTrue(fake.commands.isEmpty())
        assertEquals(EngineState.Buffering, listener.states.last())
        e.attachVideo(0x1234)
        assertTrue(fake.initialized)
        assertTrue("wid" to "4660" in fake.options)
        assertEquals(listOf("loadfile", stream, "replace"), fake.commands.last())
        assertEquals("90.000", fake.lastProperty("start"))
    }

    @Test fun `load sets languages, start and title before loadfile`() {
        val e = engine().also { engine = it }
        e.load(request(start = 0))
        assertEquals("de,deu,ger,en,eng", fake.lastProperty("alang"))
        assertEquals("", fake.lastProperty("slang"))
        assertEquals("no", fake.lastProperty("subs-fallback"))
        assertEquals("none", fake.lastProperty("start"))
        assertEquals("Dune · 2021", fake.lastProperty("force-media-title"))
        assertEquals("auto", fake.lastProperty("sid"))
        assertEquals("loadfile", fake.commands.last()[0])
    }

    @Test fun `state goes buffering then ready and playing, pause flips isPlaying`() {
        val e = engine().also { engine = it }
        startPlaying(e)
        assertEquals(listOf(EngineState.Buffering, EngineState.Ready), listener.states)
        assertEquals(listOf(true), listener.playing)
        assertTrue(e.isPlaying)
        // state is reported before isPlaying (the controller relies on that order)
        assertEquals(listOf("state:Buffering", "state:Ready", "playing:true"), listener.log)

        fake.emit(MpvEvent.PropertyChange(4, "pause", true))
        main.drain()
        assertFalse(e.isPlaying)
        assertEquals(EngineState.Ready, listener.states.last())

        fake.emit(MpvEvent.PropertyChange(5, "paused-for-cache", true))
        main.drain()
        assertEquals(EngineState.Buffering, listener.states.last())
    }

    @Test fun `tracks are mapped with stable ids and selection goes to aid and sid`() {
        val e = engine().also { engine = it }
        startPlaying(e)
        val t = e.tracks()
        assertEquals(listOf("a:1", "a:2"), t.audio.map { it.id })
        assertEquals("English · TrueHD · 7.1", t.audio[0].label)
        assertEquals("de", t.audio[1].language)
        assertEquals("E-AC3 Atmos", t.audio[1].codec)
        assertEquals("s:1", t.subtitles.single().id)
        assertTrue(t.subtitles.single().forced)
        assertEquals("2160p · HEVC", t.video.single().label)

        e.selectAudio("a:2")
        assertEquals("2", fake.lastSet("aid"))
        e.selectSubtitle(null)
        assertEquals("no", fake.lastSet("sid"))
        e.selectSubtitle("s:1")
        assertEquals("1", fake.lastSet("sid"))
        e.selectSubtitle("a:1") // wrong type: ignored
        assertEquals("1", fake.lastSet("sid"))
    }

    @Test fun `positions come from observed properties`() {
        val e = engine().also { engine = it }
        startPlaying(e, start = 5_000)
        fake.emit(
            MpvEvent.PropertyChange(1, "time-pos", 12.5),
            MpvEvent.PropertyChange(2, "duration", 600.0),
            MpvEvent.PropertyChange(3, "demuxer-cache-time", 70.0),
            MpvEvent.PropertyChange(4, "pause", false),
        )
        main.drain()
        assertEquals(12_500, e.positionMs)
        assertEquals(600_000, e.durationMs)
        assertEquals(70_000, e.bufferedPositionMs)
    }

    @Test fun `seek sends an absolute seek and updates the position at once`() {
        val e = engine().also { engine = it }
        startPlaying(e)
        e.seekTo(61_250)
        assertEquals(listOf("seek", "61.250", "absolute"), fake.commands.last())
        assertEquals(61_250, e.positionMs)
    }

    @Test fun `seek before the file is open is applied when it opens`() {
        val e = engine().also { engine = it }
        e.load(request())
        e.seekTo(30_000)
        assertFalse(fake.commands.any { it[0] == "seek" })
        fake.emit(MpvEvent.StartFile(1), MpvEvent.FileLoaded)
        main.drain()
        assertEquals(listOf("seek", "30.000", "absolute"), fake.commands.last())
    }

    @Test fun `end of file reports Ended`() {
        val e = engine().also { engine = it }
        startPlaying(e)
        fake.emit(MpvEvent.PropertyChange(2, "duration", 100.0), MpvEvent.PropertyChange(1, "time-pos", 99.9))
        fake.emit(MpvEvent.PropertyChange(7, "eof-reached", true), MpvEvent.PropertyChange(4, "pause", true))
        main.drain()
        assertEquals(EngineState.Ended, listener.states.last())
        assertFalse(e.isPlaying)
        assertTrue(listener.errors.isEmpty())
    }

    @Test fun `load failure with a 404 stream is reported as source gone`() {
        probeStatus = { 404 }
        val e = engine().also { engine = it }
        e.load(request())
        fake.emit(MpvEvent.StartFile(1), MpvEvent.EndFile(MpvC.END_ERROR, MpvC.ERROR_LOADING_FAILED, 1))
        main.drain()
        val f = listener.errors.single()
        assertEquals(404, f.httpStatus)
        assertTrue(f.isSourceGone)
        assertNull(f.subtitleUrl)
        assertEquals(listOf(stream), probes)
        assertEquals(EngineState.Idle, listener.states.last())
    }

    @Test fun `load failure with a 410 stream is reported as expired`() {
        probeStatus = { 410 }
        val e = engine().also { engine = it }
        e.load(request())
        fake.emit(MpvEvent.StartFile(1), MpvEvent.EndFile(MpvC.END_ERROR, MpvC.ERROR_LOADING_FAILED, 1))
        main.drain()
        assertTrue(listener.errors.single().isExpired)
    }

    @Test fun `unreachable probe falls back to the HTTP status mpv logged`() {
        probeStatus = { null }
        val e = engine().also { engine = it }
        e.load(request())
        fake.emit(
            MpvEvent.LogMessage("ffmpeg", "error", "https: HTTP error 403 Forbidden"),
            MpvEvent.StartFile(1),
            MpvEvent.EndFile(MpvC.END_ERROR, MpvC.ERROR_LOADING_FAILED, 1),
        )
        main.drain()
        assertEquals(403, listener.errors.single().httpStatus)
    }

    @Test fun `a transient failure on a healthy URL reloads at the same position, then gives up`() {
        probeStatus = { 302 }
        val e = engine().also { engine = it }
        startPlaying(e)
        fake.emit(MpvEvent.PropertyChange(1, "time-pos", 1234.0))
        main.drain()
        val loadsBefore = fake.commands.count { it[0] == "loadfile" }
        fake.emit(MpvEvent.EndFile(MpvC.END_ERROR, -20, 1))
        main.drain()
        assertTrue(listener.errors.isEmpty())
        assertEquals(loadsBefore + 1, fake.commands.count { it[0] == "loadfile" })
        assertEquals("1234.000", fake.lastProperty("start"))
        assertEquals("1", fake.lastProperty("aid")) // the selected audio track is restored
        assertEquals(EngineState.Buffering, listener.states.last())

        repeat(MpvEngine.MAX_RECOVERIES) {
            fake.emit(MpvEvent.StartFile(2L + it), MpvEvent.EndFile(MpvC.END_ERROR, -20, 2L + it))
            main.drain()
        }
        val f = listener.errors.single()
        assertNull(f.httpStatus)
        assertFalse(f.isSourceGone)
    }

    @Test fun `premature end of file is treated as a network failure`() {
        probeStatus = { 404 }
        val e = engine().also { engine = it }
        startPlaying(e)
        fake.emit(MpvEvent.PropertyChange(2, "duration", 3600.0), MpvEvent.PropertyChange(1, "time-pos", 600.0))
        fake.emit(MpvEvent.PropertyChange(7, "eof-reached", true))
        main.drain()
        assertEquals(404, listener.errors.single().httpStatus)
        assertFalse(listener.states.contains(EngineState.Ended))
    }

    @Test fun `stop end-file of the previous item is ignored`() {
        val e = engine().also { engine = it }
        startPlaying(e)
        e.load(request(start = 0))
        fake.emit(MpvEvent.EndFile(MpvC.END_STOP, 0, 1), MpvEvent.StartFile(2))
        main.drain()
        assertTrue(listener.errors.isEmpty())
    }

    @Test fun `external subtitles are added once the file is open and the chosen one is selected`() {
        val e = engine().also { engine = it }
        val a = ExternalSubtitle("os1", "https://media.example.com/sub/a", "application/x-subrip", "en", "English · hash match")
        e.load(request(subs = listOf(a), select = "os1"))
        assertFalse(fake.commands.any { it[0] == "sub-add" })
        fake.emit(MpvEvent.StartFile(1), MpvEvent.FileLoaded)
        main.drain()
        assertEquals(listOf("sub-add", a.url, "select", a.label, "en"), fake.commands.last())

        // mpv lists it: label and externalId come from the ExternalSubtitle
        val json = """[{"id":3,"type":"sub","lang":"en","codec":"subrip","external":true,"external-filename":"${a.url}","selected":true}]"""
        fake.emit(MpvEvent.PropertyChange(8, "track-list", json))
        main.drain()
        val sub = e.tracks().subtitles.single()
        assertEquals("os1", sub.externalId)
        assertEquals("English · hash match", sub.label)
    }

    @Test fun `attaching mid-playback adds without reloading and removing calls sub-remove`() {
        val e = engine().also { engine = it }
        startPlaying(e)
        val a = ExternalSubtitle("os1", "https://media.example.com/sub/a", "application/x-subrip", "en", "English")
        val b = ExternalSubtitle("os2", "https://media.example.com/sub/b", "application/x-subrip", "fr", "French")
        val loads = fake.commands.count { it[0] == "loadfile" }
        e.attachSubtitles(listOf(a), "os1", 10_000)
        e.attachSubtitles(listOf(a, b), "os2", 10_000)
        assertEquals(loads, fake.commands.count { it[0] == "loadfile" })
        assertEquals(listOf("sub-add", a.url, "select", "English", "en"), fake.commands.first { it[0] == "sub-add" })
        assertEquals(listOf("sub-add", b.url, "select", "French", "fr"), fake.commands.last { it[0] == "sub-add" })

        val json = """[{"id":5,"type":"sub","external":true,"external-filename":"${a.url}"},{"id":6,"type":"sub","external":true,"external-filename":"${b.url}","selected":true}]"""
        fake.emit(MpvEvent.PropertyChange(8, "track-list", json))
        main.drain()
        e.attachSubtitles(listOf(b), "os2", 10_000)
        assertEquals(listOf("sub-remove", "5"), fake.commands.last { it[0] == "sub-remove" })
        // re-selecting an attached one just sets sid
        e.attachSubtitles(listOf(b), "os2", 10_000)
        assertEquals("6", fake.lastSet("sid"))
    }

    @Test fun `a failing subtitle is reported with its url`() {
        probeStatus = { url -> if (url.contains("/sub/")) 410 else 302 }
        val e = engine().also { engine = it }
        startPlaying(e)
        val a = ExternalSubtitle("os1", "https://media.example.com/sub/a", "application/x-subrip", "en", "English")
        e.attachSubtitles(listOf(a), "os1", 0)
        val tagIndex = fake.commands.indexOfLast { it[0] == "sub-add" }
        val tag = fake.asyncTags[tagIndex]
        fake.emit(MpvEvent.CommandReply(tag, MpvC.ERROR_LOADING_FAILED))
        main.drain()
        val f = listener.errors.single()
        assertEquals(a.url, f.subtitleUrl)
        assertEquals(410, f.httpStatus)
        assertFalse(f.isExpired) // subtitle failures never trigger a stream re-resolve
    }

    @Test fun `subtitle delay and volume`() {
        val e = engine().also { engine = it }
        e.setSubtitleDelayMs(-1500)
        assertEquals("-1.500", fake.lastSet("sub-delay"))
        e.setVolume(150)
        assertEquals("100", fake.lastSet("volume"))
        fake.emit(MpvEvent.PropertyChange(9, "volume", 42.0), MpvEvent.PropertyChange(10, "mute", true))
        main.drain()
        assertEquals(MpvVolume(42, true), e.volume.value)
    }

    @Test fun `stop goes idle and play reloads at the last position`() {
        val e = engine().also { engine = it }
        startPlaying(e)
        fake.emit(MpvEvent.PropertyChange(1, "time-pos", 42.0))
        main.drain()
        e.stop()
        assertEquals(EngineState.Idle, listener.states.last())
        assertFalse(e.isPlaying)
        assertEquals(listOf("stop"), fake.commands.last())
        e.play()
        assertEquals("loadfile", fake.commands.last()[0])
        assertEquals("42.000", fake.lastProperty("start"))
    }

    @Test fun `missing libmpv is reported as a failure on load`() {
        val e = MpvEngine(
            settings = MpvSettings(output = MpvVideoOutput.Headless),
            prober = { null }, clientFactory = { throw UnsatisfiedLinkError("libmpv-2.dll not found") },
            mainExecutor = main, ioExecutor = Executor { it.run() }, logger = { _, _, _ -> },
        )
        e.setListener(listener)
        assertFalse(e.isAvailable)
        e.load(request())
        main.drain()
        val f = listener.errors.single()
        assertNull(f.httpStatus)
        assertTrue(f.message.contains("libmpv"))
        e.release()
    }

    @Test fun `release destroys the handle and is idempotent`() {
        val e = engine()
        startPlaying(e)
        e.release()
        e.release()
        assertTrue(fake.destroyed)
        assertNotNull(e.player)
    }

    @Test fun `subtitles are only added from allowed addresses`() {
        val e = engine().also { engine = it }
        val good = ExternalSubtitle("os1", "https://media.example.com/sub/a", "application/x-subrip", "en", "English")
        val bad = ExternalSubtitle("os2", "\\\\host\\share\\a.srt", "application/x-subrip", "en", "English")
        e.load(request(subs = listOf(good, bad)))
        fake.emit(MpvEvent.StartFile(1), MpvEvent.FileLoaded)
        main.drain()
        assertEquals(listOf(good.url), fake.commands.filter { it.first() == "sub-add" }.map { it[1] })
        assertEquals(bad.url, listener.errors.last().subtitleUrl)
    }

    @Test fun `each file gets a protocol list without http for an https address`() {
        val e = engine().also { engine = it }
        e.load(request())
        assertFalse(protocols(fake.lastProperty("stream-lavf-o")).contains("http"))
        assertTrue(protocols(fake.lastProperty("demuxer-lavf-o")).contains("https"))
        e.load(request().copy(url = "http://192.168.1.10:8000/s/token"))
        assertTrue(protocols(fake.lastProperty("stream-lavf-o")).containsAll(listOf("http", "https")))
        for (o in listOf("stream-lavf-o", "demuxer-lavf-o")) assertFalse(protocols(fake.lastProperty(o)).contains("file"))
    }

    private fun protocols(option: String?) = option!!.substringAfter("protocol_whitelist=[").substringBefore("]").split(",")

    @Test fun `a playlist instead of a video is an error, not followed`() {
        val e = engine().also { engine = it }
        e.load(request())
        fake.emit(MpvEvent.StartFile(1), MpvEvent.EndFile(MpvC.END_REDIRECT, 0, 1))
        main.drain()
        assertEquals("stop", fake.commandNames().last())
        assertEquals("The server sent something that isn't a video.", listener.errors.single().message)
    }

    @Test fun `log lines carry no tokens`() {
        val lines = mutableListOf<String>()
        val e = MpvEngine(
            MpvSettings(output = MpvVideoOutput.Headless), prober = { null }, clientFactory = { fake }, mainExecutor = main,
            ioExecutor = Executor { it.run() }, logger = { _, _, text -> synchronized(lines) { lines += text } },
        ).also { engine = it }
        e.setListener(listener)
        fake.emit(MpvEvent.LogMessage("ffmpeg", "error", "Opening https://media.example.com/s/SECRET failed, https://cdn.example.com/f?token=SECRET2"))
        fake.emit(MpvEvent.StartFile(1))
        main.drain()
        assertTrue(lines.toString(), lines.any { "/s/" in it } && lines.none { "SECRET" in it })
    }

    @Test fun `unknown option names fall back to the old name`() {
        fake.unknownOptions = setOf("sub-outline-size")
        engine = engine()
        assertTrue(fake.options.any { it.first == "sub-border-size" })
    }
}
