package app.ftbtv.feature.mobile.cast

import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.MimeTypes
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.ProgressEvent
import app.ftbtv.core.model.ProgressRequest
import app.ftbtv.core.player.CastState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeRemote : CastRemote {
    override val connection = MutableStateFlow<CastState>(CastState.DevicesAvailable)
    override val playerState = MutableStateFlow(RemotePlayerState.Idle)
    override val attachedMedia = MutableStateFlow<RemoteMedia?>(null)
    override var positionMs = 0L
    override var durationMs = 0L
    val loads = mutableListOf<CastMedia>()
    var stopped = 0
    var ended = 0
    var paused = 0

    override fun load(media: CastMedia) {
        loads += media
        positionMs = media.startPositionMs
        durationMs = media.durationMs ?: 0
        playerState.value = RemotePlayerState.Loading
    }
    override fun play() { playerState.value = RemotePlayerState.Playing }
    override fun pause() { paused++; playerState.value = RemotePlayerState.Paused }
    override fun seekTo(positionMs: Long) { this.positionMs = positionMs }
    override fun stopMedia() { stopped++ }
    override fun endSession() { ended++; connection.value = CastState.DevicesAvailable }

    fun connect() { connection.value = CastState.Connected("Living room TV") }
}

/** Records play/progress calls on top of the demo API. */
private class RecordingApi(private val inner: FtbtvApi) : FtbtvApi by inner {
    val plays = mutableListOf<PlayRequest>()
    val progress = mutableListOf<ProgressRequest>()
    override suspend fun play(body: PlayRequest): PlayResult { plays += body; return inner.play(body) }
    override suspend fun progress(body: ProgressRequest) { progress += body; inner.progress(body) }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CastSessionControllerTest {
    private val remote = FakeRemote()

    private fun TestScope.setup(): Pair<CastSessionController, RecordingApi> {
        val start = 1_800_000_000_000L
        val api = RecordingApi(FakeFtbtvApi(latencyMs = 0, clock = { start + testScheduler.currentTime }))
        val repo = PlaybackRepository(api, DataChanges())
        val c = CastSessionController(remote, repo, { DeviceProfile(model = "Pixel") }, backgroundScope)
        runCurrent()
        return c to api
    }

    private fun RecordingApi.events() = progress.map { it.event }

    @Test fun castItem_postsPurposeCast_andLoadsStreamWithMetadataAndResume() = runTest {
        val (c, api) = setup()
        remote.connect(); runCurrent()
        c.castItem("m603")
        runCurrent()

        val req = api.plays.single()
        assertEquals("m603", req.itemId)
        assertEquals(PlayPurpose.Cast, req.purpose)
        assertEquals("Pixel", req.device.model)

        val media = remote.loads.single()
        val pb = c.playback.value.playback!!
        assertEquals(pb.streamUrl, media.url)
        assertEquals(MimeTypes.MP4, media.contentType)
        assertEquals("The Matrix", media.title)
        assertTrue("resume position from the server", media.startPositionMs > 0)
        assertEquals(pb.resumePositionMs, media.startPositionMs)
        assertEquals(pb.item.images.poster, media.images.first())
        assertEquals("m603", media.itemId)
        assertEquals(pb.playSessionId, media.playSessionId)
        assertFalse(media.isEpisode)
        assertEquals(CastPhase.Loading, c.playback.value.phase)
        assertEquals("Living room TV", c.playback.value.deviceName)
    }

    @Test fun addressesThatArentWebAddresses_neverReachTheReceiver() = runTest {
        val good = demoPlayback()
        for (bad in listOf("file:///etc/passwd", "content://x/y", "//host/share", "http://cdn.example.com/a.mp4", "")) {
            val api = object : app.ftbtv.core.data.api.FtbtvApi by FakeFtbtvApi(latencyMs = 0) {
                override suspend fun play(body: PlayRequest) = PlayResult.Ready(good.copy(streamUrl = bad))
            }
            val c = CastSessionController(remote, PlaybackRepository(api, DataChanges()), { DeviceProfile() }, backgroundScope)
            remote.connect(); runCurrent()
            c.castItem("m603"); runCurrent()
            assertEquals(bad, CastPhase.Error, c.playback.value.phase)
        }
        assertTrue(remote.loads.isEmpty())
        val images = app.ftbtv.core.model.Images(poster = "file:///x.png", backdrop = "https://img.example.com/b.jpg")
        assertEquals(listOf("https://img.example.com/b.jpg"), CastSessionController.mediaFor(good.copy(item = good.item.copy(images = images)), 0).images)
    }

    private suspend fun demoPlayback() =
        (FakeFtbtvApi(latencyMs = 0).play(PlayRequest("m603", DeviceProfile())) as PlayResult.Ready).playback

    @Test fun progress_start_ticksEvery10s_pause_end() = runTest {
        val (c, api) = setup()
        remote.connect(); runCurrent()
        c.castItem("m603", startPositionMs = 60_000)
        runCurrent()
        assertEquals(60_000, remote.loads.single().startPositionMs)

        remote.playerState.value = RemotePlayerState.Playing; runCurrent()
        assertEquals(CastPhase.Playing, c.playback.value.phase)
        assertEquals(listOf(ProgressEvent.Start), api.events())

        remote.positionMs = 70_000
        advanceTimeBy(10_001); runCurrent()
        assertEquals(listOf(ProgressEvent.Start, ProgressEvent.Tick), api.events())
        assertEquals(70_000, api.progress.last().positionMs)
        assertEquals(c.playback.value.playback!!.playSessionId, api.progress.last().playSessionId)
        assertEquals(70_000, c.playback.value.positionMs)

        c.pause(); runCurrent()
        assertEquals(CastPhase.Paused, c.playback.value.phase)
        assertEquals(ProgressEvent.Pause, api.events().last())
        advanceTimeBy(20_000); runCurrent()
        assertEquals("no ticks while paused", 3, api.progress.size)

        c.resume(); runCurrent()
        remote.playerState.value = RemotePlayerState.Ended; runCurrent()
        assertEquals(CastPhase.Ended, c.playback.value.phase)
        assertEquals(ProgressEvent.End, api.events().last())
        assertEquals(remote.durationMs, api.progress.last().positionMs)
    }

    @Test fun pending202_showsWaitingWithJob_thenLoads() = runTest {
        val (c, api) = setup()
        remote.connect(); runCurrent()
        c.castItem("m157336") // Interstellar: not in the demo library → 202
        runCurrent()
        val waiting = c.playback.value
        assertEquals(CastPhase.Waiting, waiting.phase)
        assertNotNull(waiting.job)
        assertTrue(remote.loads.isEmpty())

        advanceTimeBy(1_500); runCurrent()
        assertEquals(JobStatus.Downloading, c.playback.value.job?.status)

        advanceTimeBy(3_000); runCurrent()
        assertEquals(CastPhase.Loading, c.playback.value.phase)
        assertEquals(1, remote.loads.size)
        assertTrue(api.plays.size >= 2)
        assertTrue(api.plays.all { it.purpose == PlayPurpose.Cast })
    }

    @Test fun noSource_isErrorWithRequest() = runTest {
        val (c, _) = setup()
        remote.connect(); runCurrent()
        c.castItem("m545611")
        runCurrent()
        val s = c.playback.value
        assertEquals(CastPhase.Error, s.phase)
        assertEquals(ErrorType.NoSource, s.error?.type)
        assertTrue(s.canRequest)
        assertTrue(remote.loads.isEmpty())

        c.request(); runCurrent()
        assertNotNull(c.playback.value.requestJob)
        assertNotNull(c.playback.value.message)
    }

    @Test fun castBeforeConnecting_waitsForSession_thenStartsAtPosition() = runTest {
        val (c, api) = setup()
        c.castItem("m603", startPositionMs = 123_000)
        runCurrent()
        assertEquals("m603", c.pendingItemId)
        assertTrue(api.plays.isEmpty())

        remote.connection.value = CastState.Connecting("TV"); runCurrent()
        assertTrue(api.plays.isEmpty())
        remote.connect(); runCurrent()
        assertEquals(1, api.plays.size)
        assertEquals(123_000, remote.loads.single().startPositionMs)
        assertNull(c.pendingItemId)
    }

    @Test fun handOffToLocal_returnsPosition_reportsStop_andEndsSession() = runTest {
        val (c, api) = setup()
        remote.connect(); runCurrent()
        c.castItem("s1399:1:3", startPositionMs = 1_000)
        runCurrent()
        assertTrue(remote.loads.single().isEpisode)
        remote.playerState.value = RemotePlayerState.Playing; runCurrent()
        remote.positionMs = 456_000

        val h = c.handOffToLocal()
        runCurrent()
        assertEquals(Handoff("s1399:1:3", 456_000), h)
        assertEquals(ProgressEvent.Stop, api.events().last())
        assertEquals(456_000, api.progress.last().positionMs)
        assertEquals(1, remote.stopped)
        assertEquals(1, remote.ended)
        assertFalse(c.playback.value.active)
    }

    @Test fun sessionDrop_reportsStop_andOffersLocalHandoff() = runTest {
        val (c, api) = setup()
        remote.connect(); runCurrent()
        c.castItem("m603", startPositionMs = 5_000)
        runCurrent()
        remote.playerState.value = RemotePlayerState.Playing; runCurrent()
        remote.positionMs = 99_000
        advanceTimeBy(1_001); runCurrent()

        remote.positionMs = 0 // SDK no longer knows after the drop
        remote.connection.value = CastState.DevicesAvailable; runCurrent()
        assertEquals(Handoff("m603", 99_000), c.playback.value.disconnectedHandoff)
        assertEquals(ProgressEvent.Stop, api.events().last())
        assertEquals(99_000, api.progress.last().positionMs)
        assertFalse(c.playback.value.active)

        // A later tick must not report anything for the old session.
        val count = api.progress.size
        advanceTimeBy(30_000); runCurrent()
        assertEquals(count, api.progress.size)
    }

    @Test fun receiverError_retriesOnceWithExcludedSource() = runTest {
        val (c, api) = setup()
        remote.connect(); runCurrent()
        c.castItem("m603")
        runCurrent()
        val first = c.playback.value.playback!!.source.sourceId
        remote.playerState.value = RemotePlayerState.Error; runCurrent()

        assertEquals(2, api.plays.size)
        assertEquals(listOf(first), api.plays.last().excludeSourceIds)
        assertEquals(2, remote.loads.size)

        remote.playerState.value = RemotePlayerState.Error; runCurrent()
        assertEquals("only one automatic retry", 2, api.plays.size)
        assertEquals(CastPhase.Error, c.playback.value.phase)
    }

    @Test fun stoppedFromTvRemote_reportsStop_andGoesIdle() = runTest {
        val (c, api) = setup()
        remote.connect(); runCurrent()
        c.castItem("m603")
        runCurrent()
        remote.playerState.value = RemotePlayerState.Playing; runCurrent()
        remote.playerState.value = RemotePlayerState.Idle; runCurrent()
        assertEquals(ProgressEvent.Stop, api.events().last())
        assertEquals(CastPhase.Idle, c.playback.value.phase)
    }

    @Test fun mediaFor_prefersPosterThenBackdrop_andDefaultsMime() {
        val pb = kotlinx.coroutines.runBlocking {
            (FakeFtbtvApi(latencyMs = 0).play(PlayRequest("m603", DeviceProfile())) as PlayResult.Ready).playback
        }
        val m = CastSessionController.mediaFor(pb.copy(mimeType = null), 42)
        assertEquals(MimeTypes.MP4, m.contentType)
        assertEquals(listOfNotNull(pb.item.images.poster, pb.item.images.backdrop), m.images)
        assertEquals(42, m.startPositionMs)
    }
}
