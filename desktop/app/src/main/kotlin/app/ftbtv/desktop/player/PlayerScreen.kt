package app.ftbtv.desktop.player

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.playerViewModel
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.core.ui.vm.PlayerUiState
import app.ftbtv.core.ui.vm.PlayerViewModel
import app.ftbtv.desktop.mpv.MpvEngine
import app.ftbtv.desktop.mpv.video.MpvVideoWindow
import app.ftbtv.desktop.window.DesktopServices
import app.ftbtv.desktop.window.LocalDesktopServices
import androidx.compose.runtime.Stable
import app.ftbtv.core.ui.theme.FtTheme
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.Frame
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

/** Phases in which mpv has (or is about to have) a picture. */
private val VIDEO_PHASES = setOf(PlaybackPhase.Preparing, PlaybackPhase.Buffering, PlaybackPhase.Playing, PlaybackPhase.Paused, PlaybackPhase.Ended)

/**
 * The player destination. One [PlayerViewModel] (and so one engine) per entry.
 *
 * - libmpv missing → [PlayerUnavailable] (no `/v1/play` call is made).
 * - [MpvEngine], overlay mode → [MpvVideoWindow] (its own native frame placed over the main window, which is hidden
 *   meanwhile) with [PlayerOverlay] in the transparent overlay window.
 * - [MpvEngine], "Use mpv's built-in controls" → the same window without our overlay. Status screens (resolving,
 *   waiting, errors) are shown in the main window until mpv has something to show; an error after that closes the
 *   video window (the engine goes with it), so "Try again" re-opens the route ([onRestart]).
 * - any other engine (tests, NoOp) → the overlay over black inside the main window.
 *
 * Leaving: [onExit] pops the route; the video window closes at once (engine released) and the ViewModel's onCleared
 * stops the controller, which reports progress `stop`. Quitting the app goes through `ActivePlayback`.
 */
@Composable
fun PlayerRoute(
    route: Route.Player,
    onExit: () -> Unit,
    onRestart: () -> Unit = onExit,
    hideControlsAfterMs: Long = 3_000,
) {
    val services = LocalDesktopServices.current
    val unavailable = remember { services.playerUnavailableReason() }
    if (unavailable != null) {
        PlayerUnavailable(unavailable, onExit)
        return
    }
    val vm = ftViewModel(key = "player:${route.itemId}:${route.sourceId}:${route.startPositionMs}") {
        playerViewModel(route.itemId, route.sourceId, route.startPositionMs)
    }
    val state by vm.state.collectAsState()
    val extras = remember(vm) { PlayerExtras.of(vm.player) { services.prefs.setVolume(it) } }

    DisposableEffect(vm) {
        val stop: () -> Unit = { vm.controller.stop() }
        services.activePlayback.register(stop)
        onDispose { services.activePlayback.unregister(stop) }
    }

    val engine = vm.player as? MpvEngine
    val windows = services.playerWindows
    if (engine != null && windows != null) {
        // The video window lives at application level (PlayerWindowHost): this window is hidden while it plays, and a
        // hidden Compose window doesn't recompose. Here: hand over the session, and show status screens while the
        // video window isn't up (mpv-controls mode before the video starts / after it failed).
        val session = remember(vm) { PlayerSession(vm, engine, extras, onExit, onRestart, hideControlsAfterMs) }
        DisposableEffect(session) {
            windows.open(session)
            onDispose { windows.close(session) }
        }
        if (session.closing || session.showVideo(state.playback.phase)) {
            Box(Modifier.fillMaxSize().background(Color.Black))
        } else {
            val volume by extras.volume.collectAsState(extras.currentVolume)
            val actions = session.actions()
            PlayerOverlay(state, session.chrome(state, volume), if (session.errorAfterVideo(state.playback.phase)) actions.copy(onRetry = onRestart) else actions)
        }
        return
    }

    // No libmpv engine (tests, NoOp) or no window host: the overlay over black inside this window.
    val session = remember(vm) { PlayerSession(vm, null, extras, onExit, onRestart, hideControlsAfterMs) }
    session.Effects(state)
    val volume by extras.volume.collectAsState(extras.currentVolume)
    InWindowPlayer(state, session.chrome(state, volume), session.actions(), hideControlsAfterMs)
}

/**
 * Everything one playback on screen needs, shared by [PlayerRoute] (in the main window) and [PlayerWindowHost]
 * (application level). UI state lives here as snapshot state so both compositions see it.
 */
@Stable
class PlayerSession(
    val vm: PlayerViewModel,
    val engine: MpvEngine?,
    val extras: PlayerExtras,
    private val onExit: () -> Unit,
    val onRestart: () -> Unit,
    val hideControlsAfterMs: Long = 3_000,
) {
    var menu by mutableStateOf<PlayerMenu?>(null)
    var fullscreen by mutableStateOf(false)
    var closing by mutableStateOf(false)
        private set
    private var startedFor by mutableStateOf<String?>(null)
    private var videoOpened by mutableStateOf(false)

    private val builtIn: Boolean get() = engine?.settings?.builtInControls == true

    /** Leave the player: the video window goes at once (engine released), then the route is popped. */
    fun exit() {
        if (closing) return
        closing = true
        fullscreen = false
        menu = null
        onExit()
    }

    fun errorAfterVideo(phase: PlaybackPhase) = builtIn && videoOpened && phase == PlaybackPhase.Error

    /** Whether the video window should be up for [phase]. */
    fun showVideo(phase: PlaybackPhase): Boolean =
        engine != null && !closing && !errorAfterVideo(phase) && (!builtIn || videoOpened || phase in VIDEO_PHASES)

    fun chrome(state: PlayerUiState, volume: VolumeUi) = PlayerChrome(
        fullscreen = fullscreen, volume = volume, menu = menu,
        started = startedFor != null && startedFor == state.playback.playback?.playSessionId,
    )

    fun actions(): PlayerActions = playerActions(vm, extras, onBack = ::exit, onMenu = { menu = it }, onFullscreen = { fullscreen = it })

    /** State bookkeeping; composed once, by whoever hosts the session. */
    @Composable
    fun Effects(state: PlayerUiState) {
        val phase = state.playback.phase
        val sessionId = state.playback.playback?.playSessionId
        LaunchedEffect(phase, sessionId) {
            if (phase == PlaybackPhase.Playing || phase == PlaybackPhase.Paused) startedFor = sessionId
            if (builtIn && phase in VIDEO_PHASES) videoOpened = true
            if (phase !in setOf(PlaybackPhase.Playing, PlaybackPhase.Paused, PlaybackPhase.Buffering)) menu = null
        }
        LaunchedEffect(state.subtitleStyle) { extras.applySubtitleStyle(state.subtitleStyle) }
    }
}

/** The session currently shown in a video window (at most one). */
class PlayerWindows {
    var session by mutableStateOf<PlayerSession?>(null)
        private set

    fun open(s: PlayerSession) { session = s }
    fun close(s: PlayerSession) { if (session === s) session = null }
}

/**
 * Application-level host of the [MpvVideoWindow] (call it inside `application {}` next to the main `Window`): the
 * native video frame placed over the main window, which is hidden meanwhile, with [PlayerOverlay] in its transparent
 * overlay window (or mpv's own controls). Leaving composition releases the engine.
 */
@Composable
fun PlayerWindowHost(services: DesktopServices) {
    val windows = services.playerWindows ?: return
    val s = windows.session ?: return
    val engine = s.engine ?: return
    val state by s.vm.state.collectAsState()
    s.Effects(state)
    val volume by s.extras.volume.collectAsState(s.extras.currentVolume)
    if (!s.showVideo(state.playback.phase)) return

    val host = services.mainWindow
    DisposableEffect(s) {
        host.playerWindowOpen(true)
        onDispose { host.playerWindowOpen(false) }
    }
    val builtIn = engine.settings.builtInControls
    val chrome = s.chrome(state, volume)
    val actions = s.actions()
    val (line1, line2) = titleLines(state.playback.playback?.item)
    FtTheme {
        MpvVideoWindow(
            engine = engine,
            title = (listOf(line1, line2.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }?.let { "$it – " } ?: "") + BRAND_NAME,
            fullscreen = s.fullscreen,
            onFullscreenChange = { s.fullscreen = it },
            onCloseRequest = s::exit,
            onKeyEvent = { e ->
                val cmd = if (builtIn) null else PlayerKeys.commandFor(e)
                cmd?.run(state, chrome, actions)
                cmd != null
            },
            hideControlsAfterMs = s.hideControlsAfterMs,
            onWindowCreated = { frame ->
                frame.minimumSize = Dimension(640, 360)
                host.icons.takeIf { it.isNotEmpty() }?.let { frame.iconImages = it }
                host.placement()?.let { (bounds, maximized) ->
                    frame.bounds = bounds
                    if (maximized) frame.extendedState = Frame.MAXIMIZED_BOTH
                }
                host.playerFrame = frame
            },
        ) {
            val hold = s.menu != null || state.playback.phase != PlaybackPhase.Playing
            LaunchedEffect(hold) { holdControls(hold) }
            PlayerOverlay(
                state,
                chrome.copy(controlsVisible = controlsVisible, fullscreen = isFullscreen),
                actions.copy(onActivity = ::showControls),
            )
        }
    }
}

/** Wires the overlay to the shared ViewModel and the desktop extras. */
internal fun playerActions(
    vm: PlayerViewModel,
    extras: PlayerExtras,
    onBack: () -> Unit,
    onMenu: (PlayerMenu?) -> Unit,
    onFullscreen: (Boolean) -> Unit,
) = PlayerActions(
    onBack = onBack,
    onTogglePlay = vm::togglePlayPause,
    onSeekTo = vm::seekTo,
    onSeekBy = vm::seekBy,
    onNext = vm::playNext,
    onVolume = extras::setVolume,
    onMute = extras::setMuted,
    onSelectAudio = vm::selectAudio,
    onSelectSubtitle = vm::selectSubtitle,
    onSearchOnline = { vm.searchOnlineSubtitles(it) },
    onPickOnline = { r -> vm.pickOnlineSubtitle(r) { onMenu(null) } },
    onSubtitleDelay = vm::adjustSubtitleDelay,
    onResetSubtitleDelay = vm::resetSubtitleDelay,
    onSubtitleStyle = vm::setSubtitleStyle,
    onFullscreen = onFullscreen,
    onMenu = onMenu,
    onRetry = vm::retry,
    onRequest = vm::request,
    onDismissUpNext = vm::dismissUpNext,
    onStartOver = { vm.startOver(); vm.play() },
    onMessageShown = vm::messageShown,
)

/**
 * The overlay inside the main window over black (no libmpv engine: tests and the NoOp engine). Own auto-hide (controls
 * and cursor after [hideAfterMs] without mouse/keyboard), keyboard via [PlayerKeys].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun InWindowPlayer(state: PlayerUiState, chrome: PlayerChrome, actions: PlayerActions, hideAfterMs: Long) {
    var lastActivity by remember { mutableLongStateOf(System.nanoTime()) }
    var visible by remember { mutableStateOf(true) }
    val hold = chrome.menu != null || state.playback.phase != PlaybackPhase.Playing
    LaunchedEffect(lastActivity, hold) {
        if (hold) return@LaunchedEffect
        delay(hideAfterMs)
        visible = false
    }
    val activity = {
        lastActivity = System.nanoTime()
        visible = true
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val c = chrome.copy(controlsVisible = visible || hold)
    val a = actions.copy(onActivity = activity)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { e ->
                val cmd = PlayerKeys.commandFor(e) ?: return@onPreviewKeyEvent false
                activity()
                cmd.run(state, c, a)
                true
            }
            .onPointerEvent(PointerEventType.Move) { activity() }
            .pointerHoverIcon(if (c.controlsVisible) PointerIcon.Default else BlankCursor),
    ) {
        PlayerOverlay(state, c, a)
    }
}

private val BlankCursor: PointerIcon by lazy {
    runCatching {
        PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "ftbtv-hidden"))
    }.getOrDefault(PointerIcon.Default)
}
