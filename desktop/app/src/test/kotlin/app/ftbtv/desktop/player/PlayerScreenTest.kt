package app.ftbtv.desktop.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.core.ui.di.ProvideAppContainer
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtTheme
import app.ftbtv.core.ui.vm.PlayerUiState
import app.ftbtv.core.ui.vm.UpNextUi
import app.ftbtv.desktop.FakeEngine
import app.ftbtv.desktop.PlayerFixtures
import app.ftbtv.desktop.Screenshots
import app.ftbtv.desktop.WithTestLifecycle
import app.ftbtv.desktop.window.ActivePlayback
import app.ftbtv.desktop.window.DesktopServices
import app.ftbtv.desktop.window.LocalDesktopServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalTestApi::class)
class PlayerScreenTest {
    @get:Rule val tmp = TemporaryFolder()

    // ------------------------------------------------------------------ overlay → callbacks (stateless)

    private class Recorder {
        val calls = mutableListOf<String>()
        val actions = PlayerActions(
            onBack = { calls += "back" },
            onTogglePlay = { calls += "toggle" },
            onSeekTo = { calls += "seekTo" },
            onSeekBy = { calls += "seekBy:$it" },
            onNext = { calls += "next" },
            onVolume = { calls += "volume:$it" },
            onMute = { calls += "mute:$it" },
            onSelectAudio = { calls += "audio:$it" },
            onSelectSubtitle = { calls += "sub:$it" },
            onSearchOnline = { calls += "search:$it" },
            onPickOnline = { calls += "pick:${it.subtitleId}" },
            onSubtitleDelay = { calls += "delay:$it" },
            onFullscreen = { calls += "fullscreen:$it" },
            onMenu = { calls += "menu:$it" },
            onRetry = { calls += "retry" },
            onRequest = { calls += "request" },
            onDismissUpNext = { calls += "dismissUpNext" },
        )
    }

    @Test fun overlayButtons_callTheActions() = runDesktopComposeUiTest(1280, 800) {
        val r = Recorder()
        setContent { FtTheme { PlayerOverlay(PlayerFixtures.playing(), PlayerChrome(), r.actions) } }
        listOf(
            PlayerTags.PLAY_PAUSE, PlayerTags.SEEK_BACK, PlayerTags.SEEK_FORWARD, PlayerTags.NEXT, PlayerTags.MUTE,
            PlayerTags.AUDIO, PlayerTags.SUBTITLES, PlayerTags.FULLSCREEN, PlayerTags.BACK, PlayerTags.CENTER_PLAY,
        ).forEach { onNodeWithTag(it).performClick() }
        waitForIdle()
        assertEquals(
            listOf("toggle", "seekBy:-10000", "seekBy:30000", "next", "mute:true", "menu:Audio", "menu:Subtitles", "fullscreen:true", "back", "toggle"),
            r.calls,
        )
    }

    @Test fun audioAndSubtitleMenus() = runDesktopComposeUiTest(1280, 800) {
        val r = Recorder()
        var menu by mutableStateOf<PlayerMenu?>(PlayerMenu.Audio)
        setContent { FtTheme { PlayerOverlay(PlayerFixtures.playing(), PlayerChrome(menu = menu), r.actions) } }
        onNodeWithTag(PlayerTags.audioTrack("a:3")).performClick()
        menu = PlayerMenu.Subtitles
        waitForIdle()
        onNodeWithTag(PlayerTags.MENU_OFF).performClick()
        onNodeWithTag(PlayerTags.subtitleTrack("s:3")).performClick()
        onNodeWithTag(PlayerTags.DELAY_PLUS).performClick()
        onNodeWithTag(PlayerTags.DELAY_MINUS).performClick()
        onNodeWithTag(PlayerTags.SEARCH_ONLINE).performClick()
        menu = PlayerMenu.Online
        waitForIdle()
        assertEquals(listOf("audio:a:3", "sub:null", "sub:s:3", "delay:100", "delay:-100", "menu:Online", "search:null"), r.calls)
    }

    @Test fun onlineResults_pick() = runDesktopComposeUiTest(1280, 800) {
        val r = Recorder()
        val s = PlayerFixtures.playing().let { it.copy(online = it.online.copy(searched = true, results = PlayerFixtures.onlineResults)) }
        setContent { FtTheme { PlayerOverlay(s, PlayerChrome(menu = PlayerMenu.Online), r.actions) } }
        onNodeWithTag(PlayerTags.onlineResult("os2")).performClick()
        onNodeWithTag("player.menu.lang.es").performClick()
        waitForIdle()
        assertEquals(listOf("pick:os2", "search:es"), r.calls)
    }

    @Test fun errorWithRequest_andUpNext() = runDesktopComposeUiTest(1280, 800) {
        val r = Recorder()
        var state by mutableStateOf(PlayerFixtures.noSource())
        setContent { FtTheme { PlayerOverlay(state, PlayerChrome(), r.actions) } }
        onNodeWithTag(PlayerTags.REQUEST).performClick()
        onNodeWithTag(PlayerTags.RETRY).performClick()
        state = upNextState(5)
        waitForIdle()
        onNodeWithTag(PlayerTags.UP_NEXT_PLAY).performClick()
        onNodeWithTag(PlayerTags.UP_NEXT_DISMISS).performClick()
        assertEquals(listOf("request", "retry", "next", "dismissUpNext"), r.calls)
    }

    @Test fun waitingState_showsJobProgress() = runDesktopComposeUiTest(1280, 800) {
        setContent { FtTheme { PlayerOverlay(PlayerFixtures.waiting(), PlayerChrome(), PlayerActions.None) } }
        onNodeWithTag(PlayerTags.WAITING).assertExists()
        onNodeWithTag(PlayerTags.CONTROLS).assertDoesNotExist()
    }

    // ------------------------------------------------------------------ stateful: PlayerRoute → PlayerViewModel → engine

    private fun demoContainer(engine: FakeEngine): AppContainer {
        val c = AppContainer(
            BuildInfo("app.ftbtv.desktop", 1, "0.1.0", debug = true),
            engineFactory = { engine },
            dataDir = File(tmp.root, "data"),
            cacheDir = File(tmp.root, "cache"),
            windows = false,
        )
        runBlocking { c.data.settingsStore.update { it.copy(demoMode = true) } }
        return c
    }

    @Test fun playerRoute_keysAndButtonsReachTheEngine_andLeavingReportsStop() = runDesktopComposeUiTest(1280, 800) {
        val engine = FakeEngine()
        val c = demoContainer(engine)
        val services = DesktopServices()
        var exited = 0
        var show by mutableStateOf(true)
        setContent {
            WithTestLifecycle {
                ProvideAppContainer(c) {
                    CompositionLocalProvider(LocalDesktopServices provides services) {
                        FtTheme { if (show) PlayerRoute(Route.Player("m603"), onExit = { exited++; show = false }, hideControlsAfterMs = 60_000) }
                    }
                }
            }
        }
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag(PlayerTags.PLAY_PAUSE)).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(engine.calls.toString(), "load" in engine.calls)
        engine.calls.clear()
        assertTrue(services.activePlayback.isActive)

        onNodeWithTag(PlayerTags.PLAY_PAUSE).performClick() // playing → pause
        onNodeWithTag(PlayerTags.ROOT).performKeyInput { pressKey(Key.Spacebar) } // → play
        onNodeWithTag(PlayerTags.ROOT).performKeyInput { pressKey(Key.DirectionRight) }
        onNodeWithTag(PlayerTags.ROOT).performKeyInput { pressKey(Key.A) }
        onNodeWithTag(PlayerTags.ROOT).performKeyInput { pressKey(Key.RightBracket) }
        waitForIdle()
        assertEquals(engine.calls.toString(), listOf("pause", "play"), engine.calls.take(2))
        assertTrue(engine.calls.any { it.startsWith("seek:") })
        assertTrue("audio cycled: ${engine.calls}", "audio:a:2" in engine.calls)
        assertTrue("delay: ${engine.calls}", "delay:100" in engine.calls)

        onNodeWithTag(PlayerTags.ROOT).performKeyInput { pressKey(Key.Escape) } // not fullscreen, no menu → back
        waitForIdle()
        assertEquals(1, exited)
        assertFalse(services.activePlayback.isActive)
    }

    @Test fun activePlayback_stopAndFlush_waitsForTheStopReport() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val ap = ActivePlayback()
        var reported = false
        val stop: () -> Unit = { scope.launch { delay(200); reported = true } }
        ap.register(stop)
        ap.stopAndFlush(scope, timeoutMs = 2_000)
        assertTrue(reported)
        assertFalse(ap.isActive)
    }

    @Test fun unavailablePlayer_showsMessageAndDoesNotPlay() = runDesktopComposeUiTest(1280, 800) {
        val engine = FakeEngine()
        val c = demoContainer(engine)
        val services = DesktopServices(playerUnavailableReason = { "libmpv not found (mpvDir=C:\\Program Files\\ftbtv\\mpv)" })
        setContent {
            WithTestLifecycle {
                ProvideAppContainer(c) {
                    CompositionLocalProvider(LocalDesktopServices provides services) { FtTheme { PlayerRoute(Route.Player("m603"), onExit = {}) } }
                }
            }
        }
        onNodeWithTag(PlayerTags.UNAVAILABLE).assertExists()
        assertTrue(engine.calls.isEmpty())
    }

    // ------------------------------------------------------------------ screenshots

    private fun upNextState(secondsLeft: Int?): PlayerUiState {
        val s = PlayerFixtures.playing(positionMs = 3_318_000)
        return s.copy(upNext = UpNextUi(PlayerFixtures.episode.next!!, secondsLeft))
    }

    /** The overlay over a still of the episode (stands in for the video frame mpv draws underneath). */
    private fun overVideo(name: String, state: PlayerUiState, chrome: PlayerChrome = PlayerChrome(volume = VolumeUi(80))) =
        Screenshots.capture(name) {
            Box(Modifier.fillMaxSize()) {
                FtImage(TmdbSize.resize(PlayerFixtures.episode.item.images.backdrop, TmdbSize.W1280), null, Modifier.fillMaxSize())
                PlayerOverlay(state, chrome, PlayerActions.None)
            }
        }

    @Test fun screenshots() {
        overVideo("player_overlay", PlayerFixtures.playing())
        overVideo("player_paused_seek_hover", PlayerFixtures.playing(PlaybackPhase.Paused), PlayerChrome(volume = VolumeUi(0, muted = true), seekPreview = 0.62f))
        overVideo("player_menu_audio", PlayerFixtures.playing(), PlayerChrome(menu = PlayerMenu.Audio, volume = VolumeUi(80)))
        overVideo("player_menu_subtitles", PlayerFixtures.playing().copy(playback = PlayerFixtures.playing().playback.copy(subtitleDelayMs = 300)), PlayerChrome(menu = PlayerMenu.Subtitles, volume = VolumeUi(80)))
        overVideo(
            "player_menu_online",
            PlayerFixtures.playing().let { it.copy(online = it.online.copy(searched = true, results = PlayerFixtures.onlineResults, fetchingId = "os2", attachedIds = setOf("os1"))) },
            PlayerChrome(menu = PlayerMenu.Online, volume = VolumeUi(80)),
        )
        overVideo("player_up_next", upNextState(7), PlayerChrome(controlsVisible = false, volume = VolumeUi(80)))
        overVideo("player_buffering_hidden_controls", PlayerFixtures.playing(PlaybackPhase.Buffering), PlayerChrome(controlsVisible = false))
        Screenshots.capture("player_waiting") { PlayerOverlay(PlayerFixtures.waiting(), PlayerChrome(), PlayerActions.None) }
        Screenshots.capture("player_resolving") {
            PlayerOverlay(PlayerFixtures.playing(PlaybackPhase.Preparing, playback = PlayerFixtures.movie), PlayerChrome(started = false), PlayerActions.None)
        }
        Screenshots.capture("player_error_request") { PlayerOverlay(PlayerFixtures.noSource(), PlayerChrome(), PlayerActions.None) }
        Screenshots.capture("player_unavailable") { PlayerUnavailable("libmpv not found (mpvDir=C:\\Program Files\\ftbtv\\mpv). Tried: libmpv-2.dll", onBack = {}) }
    }
}
