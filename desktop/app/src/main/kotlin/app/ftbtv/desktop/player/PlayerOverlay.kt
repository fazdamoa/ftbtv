package app.ftbtv.desktop.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.components.landscape
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.PlayerUiState
import app.ftbtv.core.ui.vm.UpNextUi
import kotlinx.coroutines.delay

object PlayerTags {
    const val ROOT = "player.root"
    const val BACK = "player.back"
    const val PLAY_PAUSE = "player.playPause"
    const val CENTER_PLAY = "player.centerPlay"
    const val SEEK_BACK = "player.seekBack"
    const val SEEK_FORWARD = "player.seekForward"
    const val NEXT = "player.next"
    const val MUTE = "player.mute"
    const val VOLUME = "player.volume"
    const val AUDIO = "player.audio"
    const val SUBTITLES = "player.subtitles"
    const val FULLSCREEN = "player.fullscreen"
    const val SEEK_BAR = "player.seekBar"
    const val SEEK_TOOLTIP = "player.seekTooltip"
    const val CONTROLS = "player.controls"
    const val LOADING = "player.loading"
    const val WAITING = "player.waiting"
    const val ERROR = "player.error"
    const val RETRY = "player.retry"
    const val REQUEST = "player.request"
    const val UP_NEXT = "player.upNext"
    const val UP_NEXT_PLAY = "player.upNext.play"
    const val UP_NEXT_DISMISS = "player.upNext.dismiss"
    const val ENDED = "player.ended"
    const val MENU = "player.menu"
    const val MENU_OFF = "player.menu.off"
    const val SEARCH_ONLINE = "player.menu.searchOnline"
    const val DELAY_MINUS = "player.menu.delayMinus"
    const val DELAY_PLUS = "player.menu.delayPlus"
    const val UNAVAILABLE = "player.unavailable"
    fun audioTrack(id: String) = "player.menu.audio.$id"
    fun subtitleTrack(id: String) = "player.menu.sub.$id"
    fun onlineResult(id: String) = "player.menu.online.$id"
}

/** Text on dark video: white, with a soft shadow for legibility on bright frames. */
private val OnVideo = Color.White
private val OnVideoDim = Color(0xCCFFFFFF)

/**
 * The player overlay (stateless): status screens for [PlaybackPhase] Resolving/Waiting/Preparing/Error, and while
 * playing the player chrome (top bar, centre play/pause, seek bar, transport, volume, track menus), the
 * Up next card and one-shot messages. Drawn in the transparent overlay window above the mpv video (or, without mpv,
 * over black), so outside the status screens everything not drawn is see-through.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerOverlay(state: PlayerUiState, chrome: PlayerChrome, actions: PlayerActions, modifier: Modifier = Modifier) {
    val p = state.playback
    Box(modifier.fillMaxSize().testTag(PlayerTags.ROOT)) {
        when (p.phase) {
            PlaybackPhase.Idle, PlaybackPhase.Resolving -> LoadingScreen(state, actions, "Starting playback…")
            PlaybackPhase.Waiting -> WaitingScreen(state, actions)
            PlaybackPhase.Error -> ErrorScreen(state, actions)
            PlaybackPhase.Preparing -> LoadingScreen(state, actions, "Loading video…")
            else -> {
                if (!chrome.started && p.phase == PlaybackPhase.Buffering) {
                    LoadingScreen(state, actions, "Buffering…")
                } else {
                    PlayingChrome(state, chrome, actions)
                }
            }
        }
        MessageToast(state, actions, Modifier.align(Alignment.TopCenter).padding(top = 88.dp))
    }
}

// ------------------------------------------------------------------ Playing

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PlayingChrome(state: PlayerUiState, chrome: PlayerChrome, actions: PlayerActions) {
    val p = state.playback
    val paused = p.phase == PlaybackPhase.Paused
    val ended = p.phase == PlaybackPhase.Ended
    val showControls = chrome.controlsVisible || chrome.menu != null || ended
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(chrome.menu, chrome.fullscreen) {
                detectTapGestures(
                    onTap = {
                        actions.onActivity()
                        if (chrome.menu != null) actions.onMenu(null) else actions.onTogglePlay()
                    },
                    onDoubleTap = { actions.onFullscreen(!chrome.fullscreen) },
                )
            }
            .onPointerEvent(PointerEventType.Scroll) { e ->
                val dy = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                if (dy != 0f) {
                    actions.onActivity()
                    val step = if (dy < 0) PlayerKeys.VOLUME_STEP else -PlayerKeys.VOLUME_STEP
                    actions.onVolume((chrome.volume.volume + step).coerceIn(0, 100))
                }
            },
    ) {
        if (p.phase == PlaybackPhase.Buffering) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(64.dp).testTag(PlayerTags.LOADING), color = FtColors.Accent, strokeWidth = 4.dp)
        }
        AnimatedVisibility(showControls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().testTag(PlayerTags.CONTROLS)) {
                TopBar(state, actions, Modifier.align(Alignment.TopCenter))
                if (!ended && p.phase != PlaybackPhase.Buffering) {
                    CenterPlay(paused, actions, Modifier.align(Alignment.Center))
                }
                BottomBar(state, chrome, actions, Modifier.align(Alignment.BottomCenter))
            }
        }
        if (ended && state.upNext == null) EndedPanel(state, actions, Modifier.align(Alignment.Center))
        state.upNext?.let { up ->
            UpNextCard(
                up, actions,
                Modifier.align(Alignment.BottomEnd).padding(end = FtSpacing.xl, bottom = if (showControls) 132.dp else FtSpacing.xl),
            )
        }
        chrome.menu?.let { menu ->
            PlayerMenuPanel(
                menu, state, actions,
                Modifier.align(Alignment.BottomEnd).padding(end = FtSpacing.l, bottom = 112.dp),
            )
        }
    }
}

@Composable
private fun TopBar(state: PlayerUiState, actions: PlayerActions, modifier: Modifier) {
    val playback = state.playback.playback
    val (line1, line2) = titleLines(playback?.item)
    Row(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color(0xCC000000), 1f to Color.Transparent))
            .padding(start = FtSpacing.m, end = FtSpacing.xl, top = FtSpacing.m, bottom = FtSpacing.xxxl),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OverlayIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", actions.onBack, PlayerTags.BACK)
        Spacer(Modifier.width(FtSpacing.s))
        Column(Modifier.weight(1f)) {
            Text(line1, style = FtType.title.copy(color = OnVideo), maxLines = 1, overflow = TextOverflow.Ellipsis)
            line2?.let { Text(it, style = FtType.body.copy(color = OnVideoDim), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        playback?.source?.label?.takeIf { it.isNotBlank() }?.let { label ->
            Text(
                label,
                style = FtType.label.copy(color = OnVideoDim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .border(1.dp, Color(0x55FFFFFF), FtShapes.chip)
                    .padding(horizontal = FtSpacing.s, vertical = FtSpacing.xs),
            )
        }
    }
}

@Composable
private fun CenterPlay(paused: Boolean, actions: PlayerActions, modifier: Modifier) {
    val interaction = androidx.compose.runtime.remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier
            .size(84.dp)
            .clip(CircleShape)
            .background(if (hovered) Color(0x99000000) else Color(0x66000000))
            .border(2.dp, Color(0x80FFFFFF), CircleShape)
            .hoverable(interaction)
            .pointerInput(Unit) { detectTapGestures(onTap = { actions.onActivity(); actions.onTogglePlay() }) }
            .testTag(PlayerTags.CENTER_PLAY),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (paused) Icons.Filled.PlayArrow else PlayerIcons.Pause, if (paused) "Play" else "Pause", Modifier.size(48.dp), tint = OnVideo)
    }
}

@Composable
private fun BottomBar(state: PlayerUiState, chrome: PlayerChrome, actions: PlayerActions, modifier: Modifier) {
    val p = state.playback
    val playing = p.phase == PlaybackPhase.Playing || p.phase == PlaybackPhase.Buffering
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to Color(0x99000000), 1f to Color(0xE6000000)))
            .padding(start = FtSpacing.xl, end = FtSpacing.xl, top = FtSpacing.xxxl, bottom = FtSpacing.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Format.clock(p.positionMs), style = TimeStyle, modifier = Modifier.widthIn(min = 56.dp))
            Spacer(Modifier.width(FtSpacing.m))
            SeekBar(p.positionMs, p.durationMs, p.bufferedPositionMs, onSeek = { actions.onActivity(); actions.onSeekTo(it) }, modifier = Modifier.weight(1f), hoverPreview = chrome.seekPreview)
            Spacer(Modifier.width(FtSpacing.m))
            Text(
                if (p.durationMs > 0) "−" + Format.clock((p.durationMs - p.positionMs).coerceAtLeast(0)) else "--:--",
                style = TimeStyle, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 56.dp),
            )
        }
        Spacer(Modifier.height(FtSpacing.xs))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OverlayIconButton(if (playing) PlayerIcons.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", actions.onTogglePlay, PlayerTags.PLAY_PAUSE, iconSize = 30.dp)
            SkipButton(back = true, label = "10", description = "Back 10 seconds", tag = PlayerTags.SEEK_BACK) { actions.onSeekBy(-PlayerSteps.BACK_MS) }
            SkipButton(back = false, label = "30", description = "Forward 30 seconds", tag = PlayerTags.SEEK_FORWARD) { actions.onSeekBy(PlayerSteps.FORWARD_BUTTON_MS) }
            if (p.playback?.next != null) OverlayIconButton(PlayerIcons.SkipNext, "Next episode", actions.onNext, PlayerTags.NEXT)
            Spacer(Modifier.width(FtSpacing.s))
            VolumeControl(chrome.volume, actions)
            Spacer(Modifier.weight(1f))
            OverlayIconButton(
                PlayerIcons.Audiotrack, "Audio", { actions.onMenu(if (chrome.menu == PlayerMenu.Audio) null else PlayerMenu.Audio) }, PlayerTags.AUDIO,
                selected = chrome.menu == PlayerMenu.Audio,
            )
            OverlayIconButton(
                PlayerIcons.Subtitles, "Subtitles",
                { actions.onMenu(if (chrome.menu in SUBTITLE_MENUS) null else PlayerMenu.Subtitles) }, PlayerTags.SUBTITLES,
                selected = chrome.menu in SUBTITLE_MENUS,
            )
            OverlayIconButton(
                if (chrome.fullscreen) PlayerIcons.FullscreenExit else PlayerIcons.Fullscreen,
                if (chrome.fullscreen) "Exit full screen" else "Full screen",
                { actions.onFullscreen(!chrome.fullscreen) }, PlayerTags.FULLSCREEN,
            )
        }
    }
}

private val SUBTITLE_MENUS = setOf(PlayerMenu.Subtitles, PlayerMenu.Online, PlayerMenu.Appearance)
private val TimeStyle = FtType.label.copy(color = OnVideo, fontSize = 13.sp, fontWeight = FontWeight.Medium)

@Composable
private fun VolumeControl(volume: VolumeUi, actions: PlayerActions) {
    val muted = volume.muted || volume.volume == 0
    Row(verticalAlignment = Alignment.CenterVertically) {
        OverlayIconButton(if (muted) PlayerIcons.VolumeOff else PlayerIcons.VolumeUp, if (muted) "Unmute" else "Mute", { actions.onMute(!volume.muted) }, PlayerTags.MUTE)
        VolumeSlider(
            value = if (volume.muted) 0f else volume.volume / 100f,
            onChange = { actions.onActivity(); actions.onVolume((it * 100).toInt()) },
            modifier = Modifier.width(100.dp).testTag(PlayerTags.VOLUME),
        )
    }
}

@Composable
private fun SkipButton(back: Boolean, label: String, description: String, tag: String, onClick: () -> Unit) {
    OverlayButtonBox(description, onClick, tag) {
        Box(contentAlignment = Alignment.Center) {
            Icon(PlayerIcons.Replay, null, Modifier.size(30.dp).graphicsLayer { if (!back) scaleX = -1f }, tint = OnVideo)
            Text(label, style = FtType.badge.copy(color = OnVideo, fontSize = 9.sp), modifier = Modifier.padding(top = 3.dp))
        }
    }
}

/** A round, hover-highlighted icon button for the overlay. */
@Composable
internal fun OverlayIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    tag: String,
    iconSize: Dp = 26.dp,
    selected: Boolean = false,
) {
    OverlayButtonBox(description, onClick, tag, selected) {
        Icon(icon, description, Modifier.size(iconSize), tint = if (selected) FtColors.Accent else OnVideo)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun OverlayButtonBox(description: String, onClick: () -> Unit, tag: String, selected: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val interaction = androidx.compose.runtime.remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    androidx.compose.material3.TooltipBox(
        positionProvider = androidx.compose.material3.TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(description) } },
        state = androidx.compose.material3.rememberTooltipState(),
        // Tag + click semantics on the anchor: TooltipBox merges its content's semantics into it.
        modifier = Modifier.testTag(tag).then(Modifier.semanticsButton(description, onClick)),
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (hovered || selected) Color(0x33FFFFFF) else Color.Transparent)
                .hoverable(interaction)
                .pointerInput(onClick) { detectTapGestures(onTap = { onClick() }) },
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

/** Click semantics for the custom buttons (so tests and screen readers can press them). */
private fun Modifier.semanticsButton(description: String, onClick: () -> Unit) = semantics {
    role = Role.Button
    contentDescription = description
    onClick(label = description) { onClick(); true }
}

// ------------------------------------------------------------------ Up next / ended / messages

@Composable
private fun UpNextCard(up: UpNextUi, actions: PlayerActions, modifier: Modifier) {
    val (show, code) = titleLines(up.next)
    Column(
        modifier
            .width(340.dp)
            .clip(FtShapes.cardLarge)
            .background(Color(0xF014141B))
            .border(1.dp, Color(0x33FFFFFF), FtShapes.cardLarge)
            .testTag(PlayerTags.UP_NEXT),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            FtImage(TmdbSize.resize(up.next.images.landscape(), TmdbSize.W780), up.next.title, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xCC000000))))
            Text(
                "UP NEXT", style = FtType.badge.copy(color = FtColors.OnAccent),
                modifier = Modifier.padding(FtSpacing.s).background(FtColors.Accent, FtShapes.chip).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            up.secondsLeft?.let { left ->
                Box(Modifier.align(Alignment.Center).size(56.dp).background(Color(0x99000000), CircleShape), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { left / app.ftbtv.core.ui.vm.PlayerViewModel.AUTOPLAY_SECONDS.toFloat() },
                        modifier = Modifier.fillMaxSize(), color = FtColors.Accent, trackColor = Color(0x33FFFFFF), strokeWidth = 3.dp,
                    )
                    Text("$left", style = FtType.title.copy(color = Color.White))
                }
            }
        }
        Column(Modifier.padding(FtSpacing.m)) {
            Text(code ?: up.next.title, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(show, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(FtSpacing.s))
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = actions.onNext,
                    colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent),
                    modifier = Modifier.testTag(PlayerTags.UP_NEXT_PLAY),
                ) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(up.secondsLeft?.let { "Play now" } ?: "Play next", style = FtType.label.copy(color = FtColors.OnAccent))
                }
                TextButton(onClick = actions.onDismissUpNext, modifier = Modifier.testTag(PlayerTags.UP_NEXT_DISMISS)) {
                    Text(if (up.secondsLeft != null) "Cancel" else "Hide", style = FtType.label.copy(color = FtColors.TextSecondary))
                }
            }
        }
    }
}

@Composable
private fun EndedPanel(state: PlayerUiState, actions: PlayerActions, modifier: Modifier) {
    Column(
        modifier.background(Color(0xCC0A0A0F), FtShapes.cardLarge).padding(FtSpacing.xl).testTag(PlayerTags.ENDED),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Finished", style = FtType.headline.copy(color = OnVideo))
        Spacer(Modifier.height(FtSpacing.xs))
        Text(titleLines(state.playback.playback?.item).first, style = FtType.body)
        Spacer(Modifier.height(FtSpacing.l))
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            OutlinedButton(onClick = actions.onStartOver) {
                Icon(PlayerIcons.Replay, null, Modifier.size(18.dp), tint = OnVideo); Spacer(Modifier.width(6.dp)); Text("Watch again", color = OnVideo)
            }
            Button(onClick = actions.onBack, colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent)) {
                Text("Back to ftbtv", color = FtColors.OnAccent)
            }
        }
    }
}

@Composable
private fun MessageToast(state: PlayerUiState, actions: PlayerActions, modifier: Modifier) {
    val message = state.message?.takeIf { state.playback.phase != PlaybackPhase.Error } ?: return
    LaunchedEffect(message) {
        delay(3_500)
        actions.onMessageShown()
    }
    Text(
        message,
        style = FtType.bodyStrong.copy(color = OnVideo),
        modifier = modifier.background(Color(0xE61C1C26), FtShapes.pill).border(1.dp, Color(0x33FFFFFF), FtShapes.pill)
            .padding(horizontal = FtSpacing.l, vertical = FtSpacing.s),
    )
}

// ------------------------------------------------------------------ Status screens

@Composable
private fun StatusBackground(state: PlayerUiState, actions: PlayerActions, content: @Composable BoxScope.() -> Unit) {
    val card = state.playback.playback?.item
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { actions.onActivity() } }) {
        val backdrop = card?.images?.let { it.backdrop ?: it.still ?: it.poster }
        if (backdrop != null) {
            FtImage(TmdbSize.resize(backdrop, TmdbSize.W1280), null, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Color(0xD90A0A0F)))
        }
        Row(Modifier.padding(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
            OverlayIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", actions.onBack, PlayerTags.BACK)
            if (card != null) {
                Spacer(Modifier.width(FtSpacing.s))
                val (l1, l2) = titleLines(card)
                Column {
                    Text(l1, style = FtType.title.copy(color = OnVideo), maxLines = 1)
                    l2?.let { Text(it, style = FtType.body.copy(color = OnVideoDim), maxLines = 1) }
                }
            }
        }
        content()
    }
}

@Composable
private fun LoadingScreen(state: PlayerUiState, actions: PlayerActions, label: String) {
    StatusBackground(state, actions) {
        Column(Modifier.align(Alignment.Center).testTag(PlayerTags.LOADING), horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.size(56.dp), color = FtColors.Accent, strokeWidth = 4.dp)
            Spacer(Modifier.height(FtSpacing.l))
            Text(label, style = FtType.title.copy(color = OnVideo))
            state.playback.playback?.source?.label?.let {
                Spacer(Modifier.height(FtSpacing.xs))
                Text(it, style = FtType.body)
            }
        }
    }
}

@Composable
private fun WaitingScreen(state: PlayerUiState, actions: PlayerActions) {
    val job = state.playback.job
    StatusBackground(state, actions) {
        Column(
            Modifier.align(Alignment.Center).widthIn(max = 460.dp).padding(FtSpacing.xl).testTag(PlayerTags.WAITING),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val progress = job?.progress?.takeIf { job.status == JobStatus.Downloading }
            CircularProgressIndicator(Modifier.size(56.dp), color = FtColors.Accent, strokeWidth = 4.dp)
            Spacer(Modifier.height(FtSpacing.l))
            Text(waitingTitle(job?.status), style = FtType.headline.copy(color = OnVideo), textAlign = TextAlign.Center)
            Spacer(Modifier.height(FtSpacing.xs))
            Text(waitingDetail(job?.status, job?.message), style = FtType.body, textAlign = TextAlign.Center)
            if (progress != null) {
                Spacer(Modifier.height(FtSpacing.l))
                LinearProgressIndicator(
                    progress = { progress }, modifier = Modifier.width(320.dp).height(6.dp).clip(FtShapes.pill),
                    color = FtColors.Accent, trackColor = Color(0x33FFFFFF), drawStopIndicator = {},
                )
                Spacer(Modifier.height(FtSpacing.s))
                Text("${(progress * 100).toInt()}%", style = FtType.label.copy(color = FtColors.Accent))
            }
            Spacer(Modifier.height(FtSpacing.xl))
            TextButton(onClick = actions.onBack) { Text("Cancel", style = FtType.label.copy(color = FtColors.TextSecondary)) }
        }
    }
}

internal fun waitingTitle(status: JobStatus?): String = when (status) {
    JobStatus.Queued -> "Queued…"
    JobStatus.Searching -> "Finding the best release…"
    JobStatus.Downloading -> "Adding to TorBox…"
    JobStatus.Ready -> "Almost ready…"
    else -> "Getting it ready…"
}

internal fun waitingDetail(status: JobStatus?, message: String?): String = when (status) {
    null -> "Getting the stream ready…"
    JobStatus.Searching -> "Looking for a release that plays directly on this PC."
    JobStatus.Downloading -> "It's cached on TorBox, so this only takes a few seconds."
    JobStatus.Ready -> "Starting the stream…"
    else -> message ?: "This usually takes a few seconds."
}

@Composable
private fun ErrorScreen(state: PlayerUiState, actions: PlayerActions) {
    val p = state.playback
    val canRequest = p.canRequest
    StatusBackground(state, actions) {
        Column(
            Modifier.align(Alignment.Center).widthIn(max = 520.dp).padding(FtSpacing.xl).testTag(PlayerTags.ERROR),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                if (canRequest) PlayerIcons.CloudDownload else PlayerIcons.ErrorOutline, null, Modifier.size(52.dp),
                tint = if (canRequest) FtColors.Accent else FtColors.Error,
            )
            Spacer(Modifier.height(FtSpacing.m))
            Text(
                if (canRequest) "Not available to stream yet" else p.error?.title?.takeIf { it.isNotBlank() } ?: "Playback failed",
                style = FtType.headline.copy(color = OnVideo), textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(FtSpacing.xs))
            Text(p.error?.userMessage ?: "Something went wrong.", style = FtType.body, textAlign = TextAlign.Center)
            val requested = state.requestJob != null
            if (requested) {
                Spacer(Modifier.height(FtSpacing.m))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = FtColors.Success)
                    Spacer(Modifier.width(6.dp))
                    Text(state.message ?: "Requested. We'll fetch it in the background.", style = FtType.body.copy(color = FtColors.Success))
                }
            } else if (state.message != null) {
                Spacer(Modifier.height(FtSpacing.m))
                Text(state.message.orEmpty(), style = FtType.body.copy(color = FtColors.Warning), textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(FtSpacing.xl))
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                if (canRequest && !requested) {
                    Button(
                        onClick = actions.onRequest,
                        colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent),
                        modifier = Modifier.testTag(PlayerTags.REQUEST),
                    ) {
                        Icon(PlayerIcons.CloudDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Request it", color = FtColors.OnAccent)
                    }
                }
                OutlinedButton(onClick = actions.onRetry, modifier = Modifier.testTag(PlayerTags.RETRY)) {
                    Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp), tint = OnVideo); Spacer(Modifier.width(6.dp)); Text("Try again", color = OnVideo)
                }
                TextButton(onClick = actions.onBack) { Text("Back", color = FtColors.TextSecondary) }
            }
            if (p.error?.type == ErrorType.SourceGone) {
                Spacer(Modifier.height(FtSpacing.s))
                Text("Try again picks another version.", style = FtType.caption)
            }
        }
    }
}

/** libmpv couldn't be loaded: shown in the main window instead of opening a black video window. */
@Composable
fun PlayerUnavailable(reason: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().background(FtColors.Background).testTag(PlayerTags.UNAVAILABLE)) {
        Row(Modifier.padding(FtSpacing.m)) { OverlayIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack, PlayerTags.BACK) }
        Column(Modifier.align(Alignment.Center).widthIn(max = 560.dp).padding(FtSpacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(PlayerIcons.ErrorOutline, null, Modifier.size(52.dp), tint = FtColors.Error)
            Spacer(Modifier.height(FtSpacing.m))
            Text("The video player is missing", style = FtType.headline, textAlign = TextAlign.Center)
            Spacer(Modifier.height(FtSpacing.xs))
            Text(
                "ftbtv plays videos with libmpv, which couldn't be loaded on this PC. Reinstalling ftbtv (or installing the " +
                    "latest update) puts it back.",
                style = FtType.body, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(FtSpacing.m))
            Text(reason, style = FtType.caption.copy(color = FtColors.TextTertiary), textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(FtSpacing.xl))
            Button(onClick = onBack, colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent)) { Text("Back", color = FtColors.OnAccent) }
        }
    }
}
