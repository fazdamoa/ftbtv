package app.ftbtv.feature.mobile.player

import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.content.ContextCompat
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.player.CastState
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.ui.components.VideoSurface
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.playerViewModel
import app.ftbtv.core.ui.di.sourcesViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.feature.mobile.detail.VersionsSheetContent
import app.ftbtv.feature.mobile.account.SubtitleAppearanceSheetContent
import kotlinx.coroutines.delay

private enum class TrackSheet { Tracks, Online, Appearance }

private const val ACTION_PIP_TOGGLE = "app.ftbtv.PIP_TOGGLE"

fun Context.findActivity(): ComponentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is ComponentActivity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Full-screen local player: landscape (sensor), immersive, keeps the screen on while playing, PiP on home/back while
 * playing (with a play/pause action), double-tap ±10 s, tracks and versions sheets. When a Cast session connects it
 * hands the current position over to the Cast device ([onCastHandoff]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    itemId: String,
    sourceId: String?,
    startPositionMs: Long?,
    castState: CastState,
    onExit: () -> Unit,
    /** Restart the player for another version at a position. */
    onReplace: (itemId: String, sourceId: String?, startPositionMs: Long?) -> Unit,
    /** Local playback stopped; continue on the Cast device at this position. */
    onCastHandoff: (itemId: String, positionMs: Long) -> Unit,
    onCastButton: () -> Unit,
) {
    val vm = ftViewModel(key = "player:$itemId:$sourceId:$startPositionMs") { playerViewModel(itemId, sourceId, startPositionMs) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val view = LocalView.current

    var chrome by remember { mutableStateOf(PlayerChrome()) }
    var showTracks by remember { mutableStateOf(false) }
    var showSync by remember { mutableStateOf(false) }
    var trackSheet by remember { mutableStateOf(TrackSheet.Tracks) }
    var showVersions by remember { mutableStateOf(false) }
    var inPip by remember { mutableStateOf(activity?.isInPictureInPictureMode == true) }
    var lastInteraction by remember { mutableIntStateOf(0) }
    val playing = state.playback.isPlaying

    // Orientation: landscape with sensor; rotation lock pins the current orientation.
    DisposableEffect(activity, chrome.rotationLocked) {
        activity?.requestedOrientation = if (chrome.rotationLocked) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { }
    }
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) activity?.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
        }
    }
    // Keep the screen on while playing.
    DisposableEffect(view, playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }
    // App backgrounded (not PiP: in PiP the activity is paused, not stopped) → pause + save progress.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vm.onBackground() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // ---- Picture-in-picture
    val pipSupported = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }
    val currentPlaying by rememberUpdatedState(playing)
    fun pipParams(): PictureInPictureParams {
        val icon = Icon.createWithResource(context, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        val intent = PendingIntent.getBroadcast(context, 0, Intent(ACTION_PIP_TOGGLE).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val action = RemoteAction(icon, if (playing) "Pause" else "Play", if (playing) "Pause" else "Play", intent)
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
            .setActions(listOf(action))
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(playing).setSeamlessResizeEnabled(true) }
            .build()
    }
    fun enterPip() {
        if (pipSupported) runCatching { activity?.enterPictureInPictureMode(pipParams()) }
    }
    val enterPipLatest by rememberUpdatedState(::enterPip)
    LaunchedEffect(playing, pipSupported) { if (pipSupported) runCatching { activity?.setPictureInPictureParams(pipParams()) } }
    DisposableEffect(activity) {
        val a = activity ?: return@DisposableEffect onDispose { }
        val pipListener = Consumer<PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
        val leaveHint = Runnable { if (currentPlaying && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) enterPipLatest() }
        a.addOnPictureInPictureModeChangedListener(pipListener)
        a.addOnUserLeaveHintListener(leaveHint)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { vm.togglePlayPause() }
        }
        ContextCompat.registerReceiver(a, receiver, IntentFilter(ACTION_PIP_TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            a.removeOnPictureInPictureModeChangedListener(pipListener)
            a.removeOnUserLeaveHintListener(leaveHint)
            runCatching { a.unregisterReceiver(receiver) }
        }
    }
    BackHandler(enabled = playing && pipSupported && !inPip) { enterPip() }

    // ---- Cast handoff: a session connected while we play locally → continue there at the same position.
    var castWasConnected by remember { mutableStateOf(castState is CastState.Connected) }
    LaunchedEffect(castState) {
        val connected = castState is CastState.Connected
        if (connected && !castWasConnected) {
            val p = state.playback
            val id = p.playback?.item?.id ?: p.itemId ?: itemId
            val pos = p.positionMs
            vm.controller.stop()
            onCastHandoff(id, pos)
        }
        castWasConnected = connected
    }

    // Auto-hide controls while playing.
    LaunchedEffect(chrome.controlsVisible, playing, lastInteraction, showTracks, showVersions) {
        if (chrome.controlsVisible && playing && !showTracks && !showVersions) {
            delay(4_000)
            chrome = chrome.copy(controlsVisible = false)
        }
    }
    // One-shot messages ("English · OpenSubtitles added", subtitle errors) while playing; the error screen keeps its own.
    LaunchedEffect(state.message) {
        if (state.message != null && state.playback.phase != PlaybackPhase.Error) {
            delay(3_000)
            vm.messageShown()
        }
    }
    LaunchedEffect(chrome.seekFeedback, chrome.seekFeedbackSeconds) {
        if (chrome.seekFeedback != 0) {
            delay(650)
            chrome = chrome.copy(seekFeedback = 0, seekFeedbackSeconds = 10)
        }
    }

    val actions = PlayerActions(
        onBack = onExit,
        onTogglePlay = { vm.togglePlayPause(); lastInteraction++ },
        onSeekBy = { vm.seekBy(it); lastInteraction++ },
        onSeekTo = { vm.seekTo(it); lastInteraction++ },
        onTracks = { trackSheet = TrackSheet.Tracks; showTracks = true },
        onVersions = { showVersions = true },
        onNext = vm::playNext,
        onDismissUpNext = vm::dismissUpNext,
        onRetry = vm::retry,
        onRequest = vm::request,
        onRotationLock = { chrome = chrome.copy(rotationLocked = !chrome.rotationLocked); lastInteraction++ },
        onCast = onCastButton,
        onStartOver = vm::startOver,
    )

    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTapGestures(
                onTap = { chrome = chrome.copy(controlsVisible = !chrome.controlsVisible) },
                onDoubleTap = { offset ->
                    val third = size.width / 3f
                    when {
                        offset.x < third -> {
                            vm.seekBy(-10_000)
                            chrome = chrome.copy(seekFeedback = -1, seekFeedbackSeconds = if (chrome.seekFeedback == -1) chrome.seekFeedbackSeconds + 10 else 10)
                        }
                        offset.x > third * 2 -> {
                            vm.seekBy(10_000)
                            chrome = chrome.copy(seekFeedback = 1, seekFeedbackSeconds = if (chrome.seekFeedback == 1) chrome.seekFeedbackSeconds + 10 else 10)
                        }
                        else -> vm.togglePlayPause()
                    }
                },
            )
        },
    ) {
        VideoSurface(vm.player, Modifier.fillMaxSize(), subtitleStyle = state.subtitleStyle)
        if (!inPip) {
            val backdrop = state.playback.playback?.item?.images?.let { it.backdrop ?: it.still }
            PlayerOverlayContent(state, chrome, castState, actions, backdrop)
            if (showSync) {
                SubtitleSyncBar(
                    state.playback.subtitleDelayMs, vm::adjustSubtitleDelay, vm::resetSubtitleDelay, onDone = { showSync = false },
                    Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp),
                )
            }
        }
    }

    if (showTracks) {
        ModalBottomSheet(onDismissRequest = { showTracks = false }, containerColor = FtColors.Surface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            when (trackSheet) {
                TrackSheet.Tracks -> TrackSheetContent(
                    state.tracks,
                    onAudio = { vm.selectAudio(it); showTracks = false },
                    onSubtitle = { vm.selectSubtitle(it); showTracks = false },
                    online = state.online,
                    style = state.subtitleStyle,
                    onSearchOnline = {
                        trackSheet = TrackSheet.Online
                        if (!state.online.searched || state.online.error != null) vm.searchOnlineSubtitles()
                    },
                    onAppearance = { trackSheet = TrackSheet.Appearance },
                    subtitleDelayMs = state.playback.subtitleDelayMs,
                    onSubtitleSync = { showTracks = false; showSync = true; chrome = chrome.copy(controlsVisible = false) },
                )
                TrackSheet.Online -> OnlineSubtitlesSheetContent(
                    state.online,
                    onLanguage = { vm.searchOnlineSubtitles(it) },
                    onPick = { r -> vm.pickOnlineSubtitle(r) { showTracks = false } },
                    onBack = { trackSheet = TrackSheet.Tracks },
                )
                TrackSheet.Appearance -> SubtitleAppearanceSheetContent(state.subtitleStyle, vm::setSubtitleStyle)
            }
        }
    }
    if (showVersions) {
        val id = state.playback.playback?.item?.id ?: itemId
        val svm = ftViewModel(key = "sources:$id") { sourcesViewModel(id) }
        val sources by svm.state.collectAsStateWithLifecycle()
        ModalBottomSheet(onDismissRequest = { showVersions = false }, containerColor = FtColors.Surface) {
            VersionsSheetContent(
                sources,
                onPick = { s ->
                    showVersions = false
                    onReplace(id, s.sourceId, state.playback.positionMs.takeIf { state.playback.phase != PlaybackPhase.Error || it > 0 })
                },
                onRetry = svm::retry,
                subtitle = state.playback.playback?.source?.label?.let { "Playing: $it" },
            )
        }
    }
}
