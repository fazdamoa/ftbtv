package app.ftbtv.core.ui

import androidx.media3.common.Player
import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.InMemorySettingsStore
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.player.EngineState
import app.ftbtv.core.player.ExternalSubtitle
import app.ftbtv.core.player.LoadRequest
import app.ftbtv.core.player.PlaybackController
import app.ftbtv.core.player.PlayerEngine
import app.ftbtv.core.player.TrackLists
import app.ftbtv.core.ui.vm.PlayerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

private const val DURATION = 45 * 60_000L

private class UpNextApi(private val creditsMs: Long?) : FtbtvApi by FakeFtbtvApi(latencyMs = 0) {
    val plays = mutableListOf<String>()
    val prepared = mutableListOf<String>()
    override suspend fun play(body: PlayRequest): PlayResult {
        plays += body.itemId
        val n = body.itemId.substringAfterLast(':').toInt()
        return PlayResult.Ready(
            Playback(
                playSessionId = "ps${plays.size}", streamUrl = "https://srv/s/${body.itemId}", mimeType = "video/x-matroska",
                source = SourceInfo("v$n", "1080p"), resumePositionMs = 0, durationMs = DURATION,
                item = Card(body.itemId, ItemKind.Episode, "Episode $n"),
                next = Card("s1:1:${n + 1}", ItemKind.Episode, "Episode ${n + 1}"),
                creditsMs = creditsMs,
            ),
        )
    }
    override suspend fun prepare(body: PlayRequest) { prepared += body.itemId }
    override suspend fun progress(body: app.ftbtv.core.model.ProgressRequest) {}
}

private class ClockEngine : PlayerEngine {
    var listener: PlayerEngine.Listener? = null
        private set
    override val player: Player? = null
    override var positionMs = 0L
    override var durationMs = DURATION
    override val bufferedPositionMs get() = positionMs
    override var isPlaying = false
    override fun setListener(listener: PlayerEngine.Listener?) { this.listener = listener }
    override fun load(request: LoadRequest) { positionMs = request.startPositionMs }
    override fun play() { isPlaying = true; listener?.onIsPlayingChanged(true) }
    override fun pause() { isPlaying = false; listener?.onIsPlayingChanged(false) }
    override fun seekTo(positionMs: Long) { this.positionMs = positionMs }
    override fun stop() { isPlaying = false }
    override fun release() {}
    override fun tracks() = TrackLists()
    override fun selectAudio(trackId: String) {}
    override fun selectSubtitle(trackId: String?) {}
    override fun attachSubtitles(subtitles: List<ExternalSubtitle>, selectId: String?, positionMs: Long) {}
    fun start() { listener?.onStateChanged(EngineState.Ready); play() }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UpNextTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.player(api: UpNextApi, engine: ClockEngine, autoplay: Boolean = true): PlayerViewModel {
        val repo = PlaybackRepository(api, DataChanges())
        val settings = InMemorySettingsStore(AppSettings(autoplayNext = autoplay))
        val vm = PlayerViewModel(
            "s1:1:1", null, null,
            { _ -> PlaybackController(repo, engine, { DeviceProfile() }, backgroundScope, settings = { settings.current }) },
            repo, settings,
        )
        runCurrent()
        engine.start()
        runCurrent()
        return vm
    }

    /** Jump the playhead and let the controller's 1 s position loop see it. */
    private fun TestScope.at(engine: ClockEngine, positionMs: Long) {
        engine.positionMs = positionMs
        advanceTimeBy(1_100)
        runCurrent()
    }

    @Test fun countdownStartsAtTheCreditsAndPlaysNext() = runTest(dispatcher) {
        val api = UpNextApi(creditsMs = 90_000)
        val engine = ClockEngine()
        val vm = player(api, engine)

        at(engine, DURATION - 6 * 60_000)
        assertEquals(emptyList<String>(), api.prepared)
        at(engine, DURATION - 4 * 60_000) // 5 min before the end: the next episode is warmed up once
        at(engine, DURATION - 3 * 60_000)
        assertEquals(listOf("s1:1:2"), api.prepared)
        assertNull(vm.state.value.upNext)

        at(engine, DURATION - 89_000) // in the credits: countdown
        assertEquals("s1:1:2", vm.state.value.upNext?.next?.id)
        assertEquals(PlayerViewModel.AUTOPLAY_SECONDS, vm.state.value.upNext?.secondsLeft)

        engine.positionMs += 3_000
        advanceTimeBy(10_500)
        runCurrent()
        assertEquals(listOf("s1:1:1", "s1:1:2"), api.plays) // well before the file ends
    }

    @Test fun seekingBackOutOfTheCreditsCancels_andPauseHoldsTheCountdown() = runTest(dispatcher) {
        val api = UpNextApi(creditsMs = 120_000)
        val engine = ClockEngine()
        val vm = player(api, engine)

        at(engine, DURATION - 100_000)
        assertEquals(PlayerViewModel.AUTOPLAY_SECONDS, vm.state.value.upNext?.secondsLeft)
        at(engine, DURATION - 10 * 60_000) // sought back
        assertNull(vm.state.value.upNext)

        at(engine, DURATION - 100_000)
        vm.pause()
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(listOf("s1:1:1"), api.plays) // held while paused
        vm.play()
        advanceTimeBy(11_000)
        runCurrent()
        assertEquals(listOf("s1:1:1", "s1:1:2"), api.plays)
    }

    @Test fun withoutAMarkerTheCountdownEndsWithTheFile_andAutoplayOffOnlyOffersIt() = runTest(dispatcher) {
        val api = UpNextApi(creditsMs = null)
        val engine = ClockEngine()
        val vm = player(api, engine)
        at(engine, DURATION - 25_000)
        assertEquals(null, vm.state.value.upNext?.secondsLeft) // card only
        at(engine, DURATION - 9_000)
        assertEquals(PlayerViewModel.AUTOPLAY_SECONDS, vm.state.value.upNext?.secondsLeft)

        val api2 = UpNextApi(creditsMs = 90_000)
        val engine2 = ClockEngine()
        val vm2 = player(api2, engine2, autoplay = false)
        at(engine2, DURATION - 60_000)
        assertEquals("s1:1:2", vm2.state.value.upNext?.next?.id)
        assertNull(vm2.state.value.upNext?.secondsLeft)
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(listOf("s1:1:1"), api2.plays)
    }

    @Test fun implausibleMarkersAreIgnored() {
        assertEquals(10_000L, PlayerViewModel.countdownLeadMs(null, DURATION))
        assertEquals(10_000L, PlayerViewModel.countdownLeadMs(2_000, DURATION)) // too short
        assertEquals(10_000L, PlayerViewModel.countdownLeadMs(20 * 60_000, DURATION)) // 44 % of the file
        assertEquals(90_000L, PlayerViewModel.countdownLeadMs(90_000, DURATION))
    }
}
