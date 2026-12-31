package app.ftbtv.feature.tv.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.player.TrackInfo
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.PlayerUiState
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.core.ui.vm.UpNextUi
import app.ftbtv.feature.tv.detail.SourcesPanel
import app.ftbtv.feature.tv.detail.jobStatusText
import app.ftbtv.feature.tv.focus.trapFocus
import app.ftbtv.feature.tv.focus.tryFocus
import app.ftbtv.feature.tv.ui.Backdrop
import app.ftbtv.feature.tv.ui.Bar
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.SidePanel
import app.ftbtv.feature.tv.ui.Spinner
import app.ftbtv.feature.tv.ui.Toast
import app.ftbtv.feature.tv.ui.TvButton
import app.ftbtv.feature.tv.ui.TvColors
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvIcons
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.inherit
import kotlinx.coroutines.delay
import app.ftbtv.core.ui.components.FtLogo

enum class PlayerPanel { Audio, Subtitles, OnlineSubtitles, Appearance, Sync, Versions }

class PlayerActions(
    val onTogglePlayPause: () -> Unit = {},
    val onSeekTo: (Long) -> Unit = {},
    val onSeekBy: (Long) -> Unit = {},
    val onSelectAudio: (String) -> Unit = {},
    val onSelectSubtitle: (String?) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onPlayNext: () -> Unit = {},
    val onDismissUpNext: () -> Unit = {},
    val onRequest: () -> Unit = {},
    /** Leave the player (the ViewModel saves progress when it's cleared). */
    val onExit: () -> Unit = {},
    /** The Versions panel opened (load sources). */
    val onOpenVersions: () -> Unit = {},
    val onPickSource: (app.ftbtv.core.model.SourceInfo) -> Unit = {},
    val onRetrySources: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
    /** Search OpenSubtitles (null = the current language). */
    val onSearchOnline: (String?) -> Unit = {},
    /** Download and attach a result; call the callback once it's attached (closes the panel). */
    val onPickOnline: (app.ftbtv.core.model.SubtitleResult, () -> Unit) -> Unit = { _, _ -> },
    val onSubtitleStyle: (app.ftbtv.core.data.settings.SubtitleStyle) -> Unit = {},
    val onSubtitleDelay: ((deltaMs: Long) -> Unit)? = null,
    val onResetSubtitleDelay: () -> Unit = {},
)

const val OVERLAY_TIMEOUT_MS = 4_000L

/**
 * Stateless TV player. [video] renders the surface (`VideoSurface(vm.player)`; an empty box in screenshots).
 * Keys: any key shows the overlay; Left/Right scrub ±10 s (accelerating while held); Select play/pause; Down reaches
 * the controls row (Audio, Subtitles, Versions, Next episode); media keys work at any time. Back closes a panel →
 * hides the overlay → exits.
 */
@Composable
fun PlayerContent(
    state: PlayerUiState,
    art: ArtHint?,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
    sources: SourcesUiState? = null,
    video: @Composable () -> Unit = {},
    initialOverlay: Boolean = false,
    initialPanel: PlayerPanel? = null,
) {
    val pb = state.playback
    val phase = pb.phase
    var overlay by remember { mutableStateOf(initialOverlay) }
    var panel by remember { mutableStateOf(initialPanel) }
    var interaction by remember { mutableIntStateOf(0) }
    val scrubber = remember { Scrubber() }
    var scrubTarget by remember { mutableStateOf<Long?>(null) }
    val root = remember { FocusRequester() }
    val seekBar = remember { FocusRequester() }
    val controls = remember { FocusRequester() }
    val upNextButton = remember { FocusRequester() }
    // Focus target to apply when the overlay next appears (set by show()).
    var pendingFocus by remember { mutableStateOf<FocusRequester?>(null) }
    val active = phase in setOf(PlaybackPhase.Preparing, PlaybackPhase.Buffering, PlaybackPhase.Playing, PlaybackPhase.Paused, PlaybackPhase.Ended)

    fun show(focus: FocusRequester? = seekBar) {
        interaction++
        if (!overlay) {
            overlay = true
            pendingFocus = focus
        }
    }

    fun scrub(direction: Int, repeat: Int) {
        val t = scrubber.step(direction, repeat, pb.positionMs, pb.durationMs)
        scrubTarget = t
        show()
    }

    // Commit a scrub once the user stops pressing.
    LaunchedEffect(scrubTarget) {
        if (scrubTarget != null) {
            delay(Scrubber.COMMIT_DELAY_MS)
            scrubber.commit()?.let(actions.onSeekTo)
            scrubTarget = null
        }
    }
    // Auto-hide while playing.
    LaunchedEffect(overlay, interaction, phase, panel, scrubTarget) {
        if (overlay && phase == PlaybackPhase.Playing && panel == null && scrubTarget == null) {
            delay(OVERLAY_TIMEOUT_MS)
            overlay = false
        }
    }
    // Paused → keep the overlay up.
    LaunchedEffect(phase) { if (phase == PlaybackPhase.Paused) overlay = true }
    LaunchedEffect(overlay, active, panel) {
        if (active && panel == null) {
            val target = when {
                !overlay && state.upNext != null -> upNextButton
                !overlay -> root
                else -> pendingFocus ?: seekBar
            }
            pendingFocus = null
            target.tryFocus()
        }
    }
    LaunchedEffect(state.upNext != null) { if (state.upNext != null && !overlay && panel == null) upNextButton.tryFocus() }

    BackHandler {
        when {
            panel == PlayerPanel.OnlineSubtitles || panel == PlayerPanel.Appearance || panel == PlayerPanel.Sync -> panel = PlayerPanel.Subtitles
            panel != null -> { panel = null; overlay = true }
            overlay && active && phase != PlaybackPhase.Paused -> overlay = false
            else -> actions.onExit()
        }
    }

    fun onKey(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        when (e.key) {
            Key.MediaPlayPause -> { actions.onTogglePlayPause(); show(null); return true }
            Key.MediaPlay -> { if (phase == PlaybackPhase.Paused) actions.onTogglePlayPause(); return true }
            Key.MediaPause -> { if (phase == PlaybackPhase.Playing) actions.onTogglePlayPause(); show(null); return true }
            Key.MediaFastForward -> { scrub(+1, e.nativeKeyEvent.repeatCount + 6); return true }
            Key.MediaRewind -> { scrub(-1, e.nativeKeyEvent.repeatCount + 6); return true }
            Key.MediaNext -> { if (pb.playback?.next != null) actions.onPlayNext(); return true }
            Key.MediaStop -> { actions.onExit(); return true }
        }
        if (!active || panel != null) return false
        if (!overlay && state.upNext != null) return false // the Up next card has focus
        if (!overlay) {
            return when (e.key) {
                Key.DirectionLeft -> { scrub(-1, e.nativeKeyEvent.repeatCount); true }
                Key.DirectionRight -> { scrub(+1, e.nativeKeyEvent.repeatCount); true }
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { actions.onTogglePlayPause(); show(); true }
                Key.DirectionDown -> { show(controls); true }
                Key.DirectionUp -> { show(); true }
                Key.Back -> false
                else -> { show(); false }
            }
        }
        interaction++
        return false
    }

    Box(
        modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent(::onKey)
            .focusRequester(root)
            .focusable(),
    ) {
        video()
        when {
            phase == PlaybackPhase.Error -> ErrorScreen(state, art, actions)
            !active -> LoadingScreen(state, art)
            else -> {
                if (phase == PlaybackPhase.Preparing || phase == PlaybackPhase.Buffering) {
                    Spinner(Modifier.align(Alignment.Center), size = 56.dp)
                }
                AnimatedVisibility(overlay, enter = fadeIn(), exit = fadeOut()) {
                    Overlay(
                        state = state,
                        scrubTarget = scrubTarget,
                        seekBar = seekBar,
                        controls = controls,
                        onSeekKey = { e ->
                            if (e.type != KeyEventType.KeyDown) false
                            else when (e.key) {
                                Key.DirectionLeft -> { scrub(-1, e.nativeKeyEvent.repeatCount); true }
                                Key.DirectionRight -> { scrub(+1, e.nativeKeyEvent.repeatCount); true }
                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                    val t = scrubber.commit()
                                    if (t != null) { scrubTarget = null; actions.onSeekTo(t) } else actions.onTogglePlayPause()
                                    true
                                }
                                else -> false
                            }
                        },
                        onPanel = { p -> panel = p; if (p == PlayerPanel.Versions) actions.onOpenVersions() },
                        actions = actions,
                    )
                }
                state.upNext?.let { UpNextCard(it, upNextButton, actions, Modifier.align(Alignment.BottomEnd).padding(end = TvDims.safeStart, bottom = if (overlay) 150.dp else 48.dp)) }
            }
        }
        when (panel) {
            PlayerPanel.Audio -> TrackPanel("Audio", state.tracks.audio, offLabel = null, onPick = { actions.onSelectAudio(it!!); panel = null })
            PlayerPanel.Subtitles -> SubtitlesPanel(
                state.tracks.subtitles, state.online, state.subtitleStyle,
                onPick = { actions.onSelectSubtitle(it); panel = null },
                onSearchOnline = { panel = PlayerPanel.OnlineSubtitles; if (!state.online.searched || state.online.error != null) actions.onSearchOnline(null) },
                onAppearance = { panel = PlayerPanel.Appearance },
                subtitleDelayMs = pb.subtitleDelayMs,
                onSync = actions.onSubtitleDelay?.let { { panel = PlayerPanel.Sync } },
            )
            PlayerPanel.Sync -> SyncPanel(pb.subtitleDelayMs, { actions.onSubtitleDelay?.invoke(it) }, actions.onResetSubtitleDelay)
            PlayerPanel.OnlineSubtitles -> OnlineSubtitlesPanel(
                state.online, pb.playback?.item?.title,
                onLanguage = { actions.onSearchOnline(it) },
                onPick = { r -> actions.onPickOnline(r) { panel = null } },
            )
            PlayerPanel.Appearance -> AppearancePanel(state.subtitleStyle, actions.onSubtitleStyle)
            PlayerPanel.Versions -> SourcesPanel(sources ?: SourcesUiState(), { panel = null; actions.onPickSource(it) }, actions.onRetrySources, subtitle = pb.playback?.source?.label?.let { "Now playing: $it" })
            null -> Unit
        }
        state.message?.let { msg ->
            Toast(msg, Modifier.align(Alignment.TopCenter).padding(top = FtSpacing.xxl))
            LaunchedEffect(msg) { delay(3_000); actions.onMessageShown() }
        }
    }
}

@Composable
private fun Overlay(
    state: PlayerUiState,
    scrubTarget: Long?,
    seekBar: FocusRequester,
    controls: FocusRequester,
    onSeekKey: (KeyEvent) -> Boolean,
    onPanel: (PlayerPanel) -> Unit,
    actions: PlayerActions,
) {
    val pb = state.playback
    val playback = pb.playback
    Box(Modifier.fillMaxSize()) {
        // Top: title + version info.
        Box(Modifier.fillMaxWidth().height(180.dp).background(TvColors.PlayerTop))
        Column(Modifier.align(Alignment.TopStart).padding(start = TvDims.safeStart, top = 36.dp, end = 360.dp)) {
            val item = playback?.item
            item?.subtitle?.let { Text(it, style = TvType.label.copy(color = FtColors.Accent), maxLines = 1) }
            Text(item?.title ?: "", style = TvType.headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        playback?.source?.label?.let { label ->
            Box(
                Modifier.align(Alignment.TopEnd).padding(end = TvDims.safeStart, top = 40.dp)
                    .clip(FtShapes.chip).background(Color(0x66000000)).border(1.dp, Color(0x33FFFFFF), FtShapes.chip)
                    .padding(horizontal = FtSpacing.m, vertical = FtSpacing.xs),
            ) { Text(label, style = TvType.label, maxLines = 1) }
        }
        // Bottom: progress + controls.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(230.dp).background(TvColors.PlayerBottom))
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = TvDims.safeStart, end = TvDims.safeStart, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(FtSpacing.l),
        ) {
            SeekBar(pb.positionMs, pb.durationMs, pb.bufferedPositionMs, scrubTarget, Modifier.focusRequester(seekBar).focusProperties { down = controls }, onSeekKey)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
                val playing = pb.phase == PlaybackPhase.Playing || pb.phase == PlaybackPhase.Buffering
                TvButton(if (playing) "Pause" else "Play", actions.onTogglePlayPause, Modifier.focusRequester(controls).focusProperties { up = seekBar }, icon = if (playing) TvIcons.Pause else Icons.Default.PlayArrow, compact = true)
                TvButton("", { actions.onSeekBy(-10_000) }, Modifier.focusProperties { up = seekBar }, icon = TvIcons.Rewind10, compact = true)
                TvButton("", { actions.onSeekBy(30_000) }, Modifier.focusProperties { up = seekBar }, icon = TvIcons.Forward10, compact = true)
                Spacer(Modifier.weight(1f))
                val audio = state.tracks.audio.firstOrNull { it.selected }
                TvButton(audio?.language?.uppercase() ?: "Audio", { onPanel(PlayerPanel.Audio) }, Modifier.focusProperties { up = seekBar }, icon = TvIcons.Audio, compact = true, enabled = state.tracks.audio.isNotEmpty())
                val sub = state.tracks.subtitles.firstOrNull { it.selected }
                TvButton(sub?.language?.uppercase() ?: "Subtitles", { onPanel(PlayerPanel.Subtitles) }, Modifier.focusProperties { up = seekBar }, icon = TvIcons.Subtitles, compact = true)
                TvButton("Versions", { onPanel(PlayerPanel.Versions) }, Modifier.focusProperties { up = seekBar }, icon = TvIcons.Layers, compact = true)
                if (playback?.next != null) {
                    TvButton("Next episode", actions.onPlayNext, Modifier.focusProperties { up = seekBar }, icon = TvIcons.SkipNext, compact = true)
                }
            }
        }
    }
}

@Composable
private fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    scrubTarget: Long?,
    modifier: Modifier,
    onKey: (KeyEvent) -> Boolean,
) {
    var focused by remember { mutableStateOf(false) }
    val shown = scrubTarget ?: positionMs
    val frac = if (durationMs > 0) shown.toFloat() / durationMs else 0f
    Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        BoxWithConstraints(
            modifier.fillMaxWidth().height(28.dp).onFocusChanged { focused = it.isFocused }.onKeyEvent(onKey).focusable(),
            contentAlignment = Alignment.CenterStart,
        ) {
            val h = if (focused) 6.dp else 4.dp
            Box(Modifier.fillMaxWidth().height(h).clip(RoundedCornerShape(50)).background(FtColors.ProgressTrack)) {
                if (durationMs > 0) Box(Modifier.fillMaxWidth((bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)).height(h).background(Color(0x55FFFFFF)))
                Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).height(h).background(FtColors.Accent))
            }
            val thumb = if (focused) 18.dp else 12.dp
            Box(
                Modifier.offset(x = (maxWidth - thumb) * frac.coerceIn(0f, 1f)).size(thumb).clip(CircleShape)
                    .background(if (focused) FtColors.Accent else FtColors.TextPrimary),
            )
            if (scrubTarget != null) {
                val bubbleW = 88.dp
                Box(
                    Modifier.offset(x = ((maxWidth - bubbleW) * frac.coerceIn(0f, 1f)), y = (-30).dp).width(bubbleW)
                        .clip(FtShapes.chip).background(FtColors.Accent).padding(vertical = FtSpacing.xxs),
                    contentAlignment = Alignment.Center,
                ) { Text(Format.clock(scrubTarget), style = TvType.bodyStrong.copy(color = FtColors.OnAccent)) }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(Format.clock(shown), style = TvType.label)
            Spacer(Modifier.weight(1f))
            if (durationMs > 0) Text("-" + Format.clock(durationMs - shown), style = TvType.label.copy(color = FtColors.TextSecondary))
        }
    }
}

@Composable
private fun UpNextCard(up: UpNextUi, playButton: FocusRequester, actions: PlayerActions, modifier: Modifier) {
    Row(
        modifier.width(500.dp).clip(FtShapes.cardLarge).background(TvColors.Panel).padding(FtSpacing.m),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FtImage(TmdbSize.resize(up.next.images.still ?: up.next.images.backdrop, TmdbSize.W300), up.next.title, Modifier.width(176.dp).height(99.dp).clip(FtShapes.card))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
            Text(up.secondsLeft?.let { "UP NEXT IN ${it}s" } ?: "UP NEXT", style = TvType.badge.copy(color = FtColors.Accent))
            up.next.subtitle?.let { Text(it.substringBefore(" · ", it) + (it.substringAfter(" · ", "").substringBefore(" · ").let { e -> if (e.isNotEmpty()) " · $e" else "" }), style = TvType.caption, maxLines = 1) }
            Text(up.next.title, style = TvType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), modifier = Modifier.padding(top = FtSpacing.xs)) {
                TvButton("Play now", actions.onPlayNext, Modifier.focusRequester(playButton), icon = Icons.Default.PlayArrow, compact = true)
                TvButton("Hide", actions.onDismissUpNext, compact = true)
            }
        }
    }
}

@Composable
private fun TrackPanel(title: String, tracks: List<TrackInfo>, offLabel: String?, onPick: (String?) -> Unit) {
    val first = remember { FocusRequester() }
    val selectedIndex = (if (offLabel != null) listOf<TrackInfo?>(null) + tracks else tracks).indexOfFirst { it?.selected ?: tracks.none { t -> t.selected } }.coerceAtLeast(0)
    SidePanel(title) {
        LazyColumn(Modifier.fillMaxSize().trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
            val rows: List<TrackInfo?> = if (offLabel != null) listOf<TrackInfo?>(null) + tracks else tracks
            items(rows.size, key = { rows[it]?.id ?: "off" }) { i ->
                val t = rows[i]
                val selected = t?.selected ?: tracks.none { it.selected }
                PanelRow(onClick = { onPick(t?.id) }, modifier = if (i == selectedIndex) Modifier.focusRequester(first) else Modifier, enabled = t?.supported ?: true) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                        Box(Modifier.size(20.dp)) { if (selected) Icon(Icons.Default.Check, null, Modifier.size(20.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(t?.label ?: offLabel.orEmpty(), style = TvType.bodyStrong.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (t != null && !t.supported) Text("Not supported on this TV", style = TvType.caption.inherit())
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { first.tryFocus() }
}

@Composable
private fun LoadingScreen(state: PlayerUiState, art: ArtHint?) {
    val pb = state.playback
    Box(Modifier.fillMaxSize()) {
        Backdrop(TmdbSize.resize(art?.backdrop, TmdbSize.W1280), Modifier.fillMaxSize(), dim = 0.35f)
        Column(Modifier.align(Alignment.CenterStart).padding(start = TvDims.safeStart + FtSpacing.xl).width(560.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            FtLogo(18.dp)
            art?.subtitle?.let { Text(it, style = TvType.label.copy(color = FtColors.TextSecondary), maxLines = 1) }
            Text(art?.title ?: "Getting ready…", style = TvType.display, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(FtSpacing.s))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
                Spinner(size = 28.dp)
                val job = pb.job
                Text(
                    if (pb.phase == PlaybackPhase.Waiting && job != null) jobStatusText(job.status, job.progress, job.message)
                    else "Finding the best version for this TV…",
                    style = TvType.bodyStrong,
                )
            }
            val progress = pb.job?.progress
            if (pb.phase == PlaybackPhase.Waiting && progress != null) Bar(progress, Modifier.width(360.dp))
            if (pb.phase == PlaybackPhase.Waiting) {
                Text("This title isn't cached yet. It usually takes under a minute; you can leave and come back.", style = TvType.caption)
            }
        }
    }
}

@Composable
private fun ErrorScreen(state: PlayerUiState, art: ArtHint?, actions: PlayerActions) {
    val pb = state.playback
    val retry = remember { FocusRequester() }
    Box(Modifier.fillMaxSize()) {
        Backdrop(TmdbSize.resize(art?.backdrop ?: pb.playback?.item?.images?.backdrop, TmdbSize.W1280), Modifier.fillMaxSize(), dim = 0.55f)
        Column(Modifier.align(Alignment.CenterStart).padding(start = TvDims.safeStart + FtSpacing.xl).width(600.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            Text(art?.title ?: pb.playback?.item?.title ?: "", style = TvType.label.copy(color = FtColors.TextSecondary), maxLines = 1)
            Text(if (pb.canRequest) "Not available to stream yet" else "Playback stopped", style = TvType.display)
            Text(pb.error?.userMessage ?: "Something went wrong.", style = TvType.body)
            state.requestJob?.let { Text("Requested · " + jobStatusText(it.status, it.progress, it.message), style = TvType.bodyStrong.copy(color = FtColors.Teal)) }
            Spacer(Modifier.height(FtSpacing.s))
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                if (pb.canRequest && state.requestJob == null) {
                    TvButton("Request it", actions.onRequest, Modifier.focusRequester(retry), icon = TvIcons.Download, primary = true)
                    TvButton("Try again", actions.onRetry, icon = Icons.Default.Refresh)
                } else {
                    TvButton("Try again", actions.onRetry, Modifier.focusRequester(retry), icon = Icons.Default.Refresh, primary = true)
                }
                TvButton("Back", actions.onExit)
            }
        }
    }
    LaunchedEffect(pb.canRequest, state.requestJob == null) { retry.tryFocus() }
}
