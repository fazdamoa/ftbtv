package app.ftbtv.core.player

import app.ftbtv.core.data.api.ApiError
import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.settings.InMemoryTrackMemory
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.PlayPending
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.ProgressEvent
import app.ftbtv.core.model.ProgressRequest
import app.ftbtv.core.model.SourceInfo
import androidx.media3.common.Player
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scripted server: everything else falls through to the demo fake. */
private class ScriptedApi(
    private val onPlay: (PlayRequest, Int) -> PlayResult,
    private val onJob: (String, Int) -> Job = { id, _ -> job(id, JobStatus.Ready) },
) : FtbtvApi by FakeFtbtvApi(latencyMs = 0) {
    val playRequests = mutableListOf<PlayRequest>()
    val progress = mutableListOf<ProgressRequest>()
    var jobPolls = 0
    override suspend fun play(body: PlayRequest): PlayResult { playRequests += body; return onPlay(body, playRequests.size) }
    override suspend fun job(jobId: String): Job = onJob(jobId, ++jobPolls)
    override suspend fun progress(body: ProgressRequest) { progress += body }
}

private fun job(id: String, status: JobStatus) = Job(id, "m603", JobKind.Play, status)

private fun playback(sourceId: String = "v1", url: String = "https://srv/s/$sourceId", resume: Long = 60_000, itemId: String = "m603") = Playback(
    playSessionId = "ps_$sourceId", streamUrl = url, mimeType = "video/x-matroska",
    source = SourceInfo(sourceId, "1080p"), resumePositionMs = resume, durationMs = 7_200_000,
    item = Card(itemId, ItemKind.Movie, "The Matrix"),
)

private class FakeEngine : PlayerEngine {
    var listener: PlayerEngine.Listener? = null
        private set
    val loads = mutableListOf<LoadRequest>()
    override val player: Player? = null
    override var positionMs = 0L
    override var durationMs = 7_200_000L
    override val bufferedPositionMs get() = positionMs
    override var isPlaying = false
        private set
    var released = false
    var audioSelected: String? = null
    var tracks = TrackLists()
    override fun setListener(listener: PlayerEngine.Listener?) { this.listener = listener }
    override fun load(request: LoadRequest) { loads += request; positionMs = request.startPositionMs }
    override fun play() = changePlaying(true)
    override fun pause() = changePlaying(false)
    override fun seekTo(positionMs: Long) { this.positionMs = positionMs }
    override fun stop() { isPlaying = false }
    override fun release() { released = true }
    override fun tracks() = tracks
    override fun selectAudio(trackId: String) { audioSelected = trackId }
    var subtitleSelected: String? = null
    data class Attach(val subtitles: List<ExternalSubtitle>, val selectId: String?, val positionMs: Long)
    val attaches = mutableListOf<Attach>()
    override fun selectSubtitle(trackId: String?) { subtitleSelected = trackId }
    override fun attachSubtitles(subtitles: List<ExternalSubtitle>, selectId: String?, positionMs: Long) {
        attaches += Attach(subtitles, selectId, positionMs)
        // Like ExoPlayerEngine: re-prepare at the given position, then the new text track appears and gets selected.
        this.positionMs = positionMs
        tracks = tracks.copy(subtitles = tracks.subtitles.map { it.copy(selected = false) }.filter { it.externalId == null } +
            subtitles.mapIndexed { i, sub -> TrackInfo("9:$i", TrackType.Text, sub.label, sub.language, "SRT", selected = sub.id == selectId, externalId = sub.id) })
        listener?.onTracksChanged(tracks)
    }

    fun becomeReadyAndPlay() {
        listener?.onStateChanged(EngineState.Ready)
        changePlaying(true)
    }
    fun changePlaying(p: Boolean) { isPlaying = p; listener?.onIsPlayingChanged(p) }
    fun fail(status: Int?) = listener?.onError(PlaybackFailure(status, "HTTP $status"))
}

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerTest {

    private fun TestScope.controller(api: ScriptedApi, engine: FakeEngine, memory: InMemoryTrackMemory? = null) =
        PlaybackController(
            repo = PlaybackRepository(api, DataChanges()),
            engine = engine,
            deviceProfile = { DeviceProfile() },
            scope = backgroundScope,
            trackMemory = memory,
            deviceLanguage = "de",
        )

    @Test fun pending202_pollsJob_thenRePosts_andPlaysAtResume() = runTest {
        val api = ScriptedApi(
            onPlay = { _, n -> if (n == 1) PlayResult.Pending(PlayPending(job = job("j1", JobStatus.Queued), pollAfterMs = 2000)) else PlayResult.Ready(playback()) },
            onJob = { id, n -> job(id, if (n < 2) JobStatus.Downloading else JobStatus.Ready) },
        )
        val engine = FakeEngine()
        val c = controller(api, engine)
        c.start("m603")
        runCurrent()
        assertEquals(PlaybackPhase.Waiting, c.state.value.phase)
        assertEquals("j1", c.state.value.job!!.jobId)
        advanceTimeBy(2_001); runCurrent()
        assertEquals(JobStatus.Downloading, c.state.value.job!!.status)
        advanceTimeBy(2_001); runCurrent()
        assertEquals(2, api.playRequests.size)
        assertEquals(PlaybackPhase.Preparing, c.state.value.phase)
        assertEquals(1, engine.loads.size)
        assertEquals("https://srv/s/v1", engine.loads[0].url)
        assertEquals("video/x-matroska", engine.loads[0].mimeType)
        assertEquals(60_000L, engine.loads[0].startPositionMs)

        engine.becomeReadyAndPlay(); runCurrent()
        assertEquals(PlaybackPhase.Playing, c.state.value.phase)
        assertEquals(ProgressEvent.Start, api.progress.single().event)
        advanceTimeBy(10_001); runCurrent()
        assertEquals(ProgressEvent.Tick, api.progress.last().event)
        assertEquals("ps_v1", api.progress.last().playSessionId)

        engine.changePlaying(false); runCurrent()
        assertEquals(PlaybackPhase.Paused, c.state.value.phase)
        assertEquals(ProgressEvent.Pause, api.progress.last().event)
        c.stop(); runCurrent()
        assertEquals(ProgressEvent.Stop, api.progress.last().event)
    }

    @Test fun sourceGone404_reResolvesWithExclude_andResumesAtPosition() = runTest {
        val api = ScriptedApi(onPlay = { req, n -> PlayResult.Ready(if (n == 1) playback("v1") else playback("v2")) })
        val engine = FakeEngine()
        val c = controller(api, engine)
        c.start("m603"); runCurrent()
        engine.becomeReadyAndPlay()
        engine.positionMs = 1_234_000
        engine.fail(404); runCurrent()

        assertEquals(2, api.playRequests.size)
        assertEquals(listOf("v1"), api.playRequests[1].excludeSourceIds)
        assertEquals(2, engine.loads.size)
        assertEquals("https://srv/s/v2", engine.loads[1].url)
        assertEquals(1_234_000L, engine.loads[1].startPositionMs)
        assertEquals(listOf("v1"), c.state.value.excludedSourceIds)
    }

    @Test fun expired410_freshSession_noExclude() = runTest {
        val api = ScriptedApi(onPlay = { _, _ -> PlayResult.Ready(playback("v1")) })
        val engine = FakeEngine()
        val c = controller(api, engine)
        c.start("m603"); runCurrent()
        engine.positionMs = 500_000
        engine.fail(410); runCurrent()
        assertEquals(null, api.playRequests[1].excludeSourceIds)
        assertEquals(500_000L, engine.loads[1].startPositionMs)
    }

    @Test fun repeatedFailures_stopAfterMaxRetries() = runTest {
        val api = ScriptedApi(onPlay = { _, n -> PlayResult.Ready(playback("v$n")) })
        val engine = FakeEngine()
        val c = controller(api, engine)
        c.start("m603"); runCurrent()
        repeat(3) { engine.fail(404); runCurrent() }
        assertEquals(3, api.playRequests.size) // initial + 2 retries
        assertEquals(PlaybackPhase.Error, c.state.value.phase)
        assertEquals(ErrorType.SourceGone, c.state.value.error!!.type)
    }

    @Test fun noSource_isErrorWithRequest() = runTest {
        val api = ScriptedApi(onPlay = { _, _ -> throw ApiException(ApiError(ErrorType.NoSource, 404, detail = "nothing")) })
        val c = controller(api, FakeEngine())
        c.start("m603"); runCurrent()
        assertEquals(PlaybackPhase.Error, c.state.value.phase)
        assertTrue(c.state.value.canRequest)
    }

    @Test fun failedJob_isError() = runTest {
        val api = ScriptedApi(
            onPlay = { _, _ -> PlayResult.Pending(PlayPending(job = job("j", JobStatus.Searching), pollAfterMs = 1000)) },
            onJob = { id, _ -> job(id, JobStatus.Failed).copy(message = "Nothing cached") },
        )
        val c = controller(api, FakeEngine())
        c.start("m603"); runCurrent()
        advanceTimeBy(1_001); runCurrent()
        assertEquals(PlaybackPhase.Error, c.state.value.phase)
        assertEquals("Nothing cached", c.state.value.error!!.detail)
    }

    @Test fun ended_sendsEnd() = runTest {
        val api = ScriptedApi(onPlay = { _, _ -> PlayResult.Ready(playback()) })
        val engine = FakeEngine()
        val c = controller(api, engine)
        c.start("m603"); runCurrent()
        engine.becomeReadyAndPlay(); runCurrent()
        engine.listener!!.onStateChanged(EngineState.Ended); runCurrent()
        assertEquals(PlaybackPhase.Ended, c.state.value.phase)
        assertEquals(ProgressEvent.End, api.progress.last().event)
        assertEquals(7_200_000L, api.progress.last().positionMs)
    }

    @Test fun trackChoice_rememberedPerShow_andAppliedToNextEpisode() = runTest {
        val memory = InMemoryTrackMemory()
        val api = ScriptedApi(onPlay = { req, _ -> PlayResult.Ready(playback(itemId = req.itemId)) })
        val engine = FakeEngine()
        val c = controller(api, engine, memory)
        c.start("s1399:1:1"); runCurrent()
        // default: device language first, then English; subtitles off
        assertEquals(listOf("de", "en"), engine.loads[0].tracks.audioLanguages)
        assertTrue(engine.loads[0].tracks.textLanguages.isEmpty())

        engine.tracks = TrackLists(
            audio = listOf(TrackInfo("0:0", TrackType.Audio, "Turkish", "tur", "AAC"), TrackInfo("1:0", TrackType.Audio, "English", "en", "E-AC3")),
            subtitles = listOf(TrackInfo("2:0", TrackType.Text, "English · SRT", "en", "SRT")),
        )
        engine.listener!!.onTracksChanged(engine.tracks)
        c.selectAudio("1:0")
        c.selectSubtitle("2:0")
        runCurrent()

        c.start("s1399:1:2"); runCurrent()
        val prefs = engine.loads.last().tracks
        assertEquals(listOf("en", "de"), prefs.audioLanguages)
        assertTrue(prefs.subtitlesOn)
        assertEquals("en", prefs.textLanguages.first())
    }

    private val sub = ExternalSubtitle("os_1", "https://srv/sub/tok1", "application/x-subrip", "en", "English · OpenSubtitles")

    @Test fun sideLoad_keepsPosition_selectsTrack_andRemembersLanguage() = runTest {
        val memory = InMemoryTrackMemory()
        val api = ScriptedApi(onPlay = { _, _ -> PlayResult.Ready(playback("v1")) })
        val engine = FakeEngine()
        val c = controller(api, engine, memory)
        c.start("m603"); runCurrent()
        engine.becomeReadyAndPlay()
        engine.positionMs = 2_345_000

        c.addExternalSubtitle(sub); runCurrent()

        val attach = engine.attaches.single()
        assertEquals(2_345_000L, attach.positionMs)
        assertEquals("os_1", attach.selectId)
        assertEquals(listOf(sub), attach.subtitles)
        assertEquals(1, engine.loads.size) // no re-resolve, no new /v1/play
        assertEquals(1, api.playRequests.size)
        assertTrue(engine.isPlaying)
        val selected = c.tracks.value.subtitles.single { it.selected }
        assertEquals("os_1", selected.externalId)
        assertEquals(listOf(sub), c.state.value.externalSubtitles)
        val remembered = memory.get(app.ftbtv.core.data.settings.TrackMemory.keyFor("m603"))!!
        assertTrue(remembered.subtitlesOn == true)
        assertEquals("en", remembered.subtitleLanguage)
    }

    @Test fun sideLoaded_survivesSourceGoneRetry_andStaysSelected() = runTest {
        val api = ScriptedApi(onPlay = { _, n -> PlayResult.Ready(if (n == 1) playback("v1") else playback("v2")) })
        val engine = FakeEngine()
        val c = controller(api, engine)
        c.start("m603"); runCurrent()
        engine.becomeReadyAndPlay()
        c.addExternalSubtitle(sub); runCurrent()
        engine.positionMs = 3_000_000
        engine.fail(404); runCurrent()

        assertEquals(2, engine.loads.size)
        val retry = engine.loads[1]
        assertEquals("https://srv/s/v2", retry.url)
        assertEquals(3_000_000L, retry.startPositionMs)
        assertEquals(listOf(sub), retry.externalSubtitles)
        assertEquals("os_1", retry.selectExternalId)
        assertEquals(listOf(sub), c.state.value.externalSubtitles)
    }

    @Test fun sideLoaded_notReselectedAfterUserPicksEmbedded_andClearedForNextItem() = runTest {
        val api = ScriptedApi(onPlay = { req, _ -> PlayResult.Ready(playback(itemId = req.itemId)) })
        val engine = FakeEngine()
        engine.tracks = TrackLists(subtitles = listOf(TrackInfo("2:0", TrackType.Text, "English · SRT", "en", "SRT")))
        val c = controller(api, engine)
        c.start("s1399:1:1"); runCurrent()
        engine.listener!!.onTracksChanged(engine.tracks)
        c.addExternalSubtitle(sub); runCurrent()
        c.selectSubtitle("2:0"); runCurrent()
        engine.fail(410); runCurrent()
        assertEquals(listOf(sub), engine.loads.last().externalSubtitles)
        assertEquals(null, engine.loads.last().selectExternalId)

        c.start("s1399:1:2"); runCurrent()
        assertTrue(engine.loads.last().externalSubtitles.isEmpty())
        assertTrue(c.state.value.externalSubtitles.isEmpty())
    }

    private val notWebAddresses = listOf(
        "file:///data/data/app.ftbtv/files/downloads.json", "content://media/external/1", "\\\\host\\share\\a.mkv", "//host/share/a.mkv", "/etc/passwd",
        "C:\\Users\\a.mkv", "smb://host/a.mkv", "data:text/plain,x", "http://cdn.example.com/a.mkv", "",
    )

    @Test fun streamAddress_mustBeAWebAddress() = runTest {
        for (bad in notWebAddresses) {
            val engine = FakeEngine()
            val c = controller(ScriptedApi(onPlay = { _, _ -> PlayResult.Ready(playback("v1", url = bad)) }), engine)
            c.start("m603"); runCurrent()
            assertTrue(bad, engine.loads.isEmpty())
            assertEquals(bad, PlaybackPhase.Error, c.state.value.phase)
            assertTrue(bad, c.state.value.error!!.userMessage.contains("won't open"))
        }
    }

    @Test fun subtitleAndArtworkAddresses_mustBeWebAddresses() = runTest {
        for (bad in notWebAddresses) {
            val p = playback("v1").let { it.copy(item = it.item.copy(images = app.ftbtv.core.model.Images(backdrop = bad))) }
            val engine = FakeEngine()
            val c = controller(ScriptedApi(onPlay = { _, _ -> PlayResult.Ready(p) }), engine)
            c.start("m603"); runCurrent()
            assertEquals(bad, null, engine.loads.single().artworkUrl)
            engine.becomeReadyAndPlay()
            assertEquals(bad, false, c.addExternalSubtitle(sub.copy(url = bad)))
            runCurrent()
            assertTrue(bad, engine.attaches.isEmpty() && c.state.value.externalSubtitles.isEmpty())
        }
    }

    @Test fun subtitleFileFailure_detachesIt_withoutReResolving() = runTest {
        val api = ScriptedApi(onPlay = { _, _ -> PlayResult.Ready(playback("v1")) })
        val engine = FakeEngine()
        val c = controller(api, engine)
        c.start("m603"); runCurrent()
        engine.becomeReadyAndPlay()
        c.addExternalSubtitle(sub); runCurrent()
        engine.listener!!.onError(PlaybackFailure(404, "HTTP 404 for subtitles", subtitleUrl = sub.url)); runCurrent()

        assertEquals(1, api.playRequests.size)
        assertTrue(c.state.value.externalSubtitles.isEmpty())
        assertTrue(engine.attaches.last().subtitles.isEmpty())
        assertTrue(c.state.value.subtitleError!!.contains("English"))
        assertTrue(c.state.value.phase != PlaybackPhase.Error)
    }
}

private class FakeDownloads(private val done: Map<String, Pair<app.ftbtv.core.data.downloads.DownloadRecord, java.io.File>>) :
    app.ftbtv.core.data.downloads.LocalDownloads {
    val saved = mutableListOf<Triple<String, Long, String?>>()
    override suspend fun completed(itemId: String) = done[itemId]
    override suspend fun savePosition(itemId: String, positionMs: Long, durationMs: Long, unsyncedEvent: String?) {
        saved += Triple(itemId, positionMs, unsyncedEvent)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerDownloadsAndSyncTest {
    private val file = java.io.File("/data/Movies/m603-v1.mkv")
    private val record = app.ftbtv.core.data.downloads.DownloadRecord(
        itemId = "m603", card = Card("m603", ItemKind.Movie, "The Matrix"), source = SourceInfo("v1", "1080p · WEB-DL"),
        mimeType = "video/x-matroska", fileName = "m603-v1.mkv", systemId = 1, createdAtMs = 0, durationMs = 7_200_000, positionMs = 90_000,
    )

    private fun TestScope.controller(api: ScriptedApi, engine: FakeEngine, downloads: FakeDownloads?) = PlaybackController(
        repo = PlaybackRepository(api, DataChanges()), engine = engine, deviceProfile = { DeviceProfile() },
        scope = backgroundScope, deviceLanguage = "en", downloads = downloads,
    )

    @Test fun downloadedItemPlaysFromDisk_withoutPlayRequest() = runTest {
        val api = object : FtbtvApi by FakeFtbtvApi(latencyMs = 0) {
            val plays = mutableListOf<PlayRequest>()
            val progress = mutableListOf<ProgressRequest>()
            override suspend fun play(body: PlayRequest): PlayResult { plays += body; return PlayResult.Ready(playback()) }
            override suspend fun item(id: String) = throw java.io.IOException("offline")
            override suspend fun progress(body: ProgressRequest) = throw java.io.IOException("offline")
        }
        val engine = FakeEngine()
        val downloads = FakeDownloads(mapOf("m603" to (record to file)))
        val c = PlaybackController(PlaybackRepository(api, DataChanges()), engine, { DeviceProfile() }, backgroundScope, deviceLanguage = "en", downloads = downloads)
        c.start("m603")
        runCurrent()
        assertTrue(api.plays.isEmpty())
        assertTrue(c.state.value.isLocal)
        assertEquals("file:/data/Movies/m603-v1.mkv", engine.loads.single().url)
        assertEquals(90_000L, engine.loads.single().startPositionMs) // offline: this phone's last position
        engine.becomeReadyAndPlay(); runCurrent()
        engine.positionMs = 120_000
        engine.changePlaying(false); runCurrent()
        val last = downloads.saved.last()
        assertEquals("m603", last.first)
        assertEquals(120_000L, last.second)
        assertEquals("Pause", last.third) // not sent: kept for later
    }

    @Test fun specificSourceStillStreams() = runTest {
        val api = ScriptedApi(onPlay = { _, _ -> PlayResult.Ready(playback("v2")) })
        val engine = FakeEngine()
        val c = controller(api, engine, FakeDownloads(mapOf("m603" to (record to file))))
        c.start("m603", sourceId = "v2")
        runCurrent()
        assertEquals("https://srv/s/v2", engine.loads.single().url)
        assertEquals(false, c.state.value.isLocal)
    }

    @Test fun subtitleDelay_clamped_and_resetForNextItem() = runTest {
        val api = ScriptedApi(onPlay = { _, _ -> PlayResult.Ready(playback()) })
        val delays = mutableListOf<Long>()
        val engine = object : PlayerEngine by FakeEngine() {
            override fun setSubtitleDelayMs(delayMs: Long) { delays += delayMs }
        }
        val c = PlaybackController(PlaybackRepository(api, DataChanges()), engine, { DeviceProfile() }, backgroundScope, deviceLanguage = "en")
        c.start("m603"); runCurrent()
        c.adjustSubtitleDelay(100); c.adjustSubtitleDelay(100); c.adjustSubtitleDelay(-1_000)
        assertEquals(-800L, c.state.value.subtitleDelayMs)
        c.setSubtitleDelay(99_000)
        assertEquals(PlaybackController.MAX_SUBTITLE_DELAY_MS, c.state.value.subtitleDelayMs)
        c.start("m604"); runCurrent()
        assertEquals(0L, c.state.value.subtitleDelayMs)
        assertEquals(listOf(0L, 100L, 200L, -800L, 30_000L, 0L), delays)
    }
}
