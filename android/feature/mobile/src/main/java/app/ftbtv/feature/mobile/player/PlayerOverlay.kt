package app.ftbtv.feature.mobile.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenLockRotation
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.HorizontalDivider
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.model.SubtitleResult
import app.ftbtv.core.player.TrackLabels
import app.ftbtv.core.ui.vm.OnlineSubtitlesUi
import app.ftbtv.core.ui.components.SubtitleSync
import app.ftbtv.feature.mobile.catalog.ChoiceChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.player.CastState
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.player.TrackLists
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
import app.ftbtv.feature.mobile.ui.CastButton
import app.ftbtv.feature.mobile.ui.SeekSlider
import app.ftbtv.feature.mobile.ui.Tag

/** Phone-only chrome state (not in the shared ViewModel). */
data class PlayerChrome(
    val controlsVisible: Boolean = true,
    val rotationLocked: Boolean = false,
    /** Double-tap feedback: -1 = rewind side, +1 = forward side, 0 = none. */
    val seekFeedback: Int = 0,
    /** Accumulated seconds for repeated double taps. */
    val seekFeedbackSeconds: Int = 10,
)

class PlayerActions(
    val onBack: () -> Unit = {},
    val onTogglePlay: () -> Unit = {},
    val onSeekBy: (Long) -> Unit = {},
    val onSeekTo: (Long) -> Unit = {},
    val onTracks: () -> Unit = {},
    val onVersions: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onDismissUpNext: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRequest: () -> Unit = {},
    val onRotationLock: () -> Unit = {},
    val onCast: () -> Unit = {},
    val onStartOver: () -> Unit = {},
)

/**
 * Everything the player draws over the video: status screens (resolving / 202 waiting / error), and when playing the
 * controls (shown by [PlayerChrome.controlsVisible]), double-tap feedback and the Up next card. Gestures are attached by
 * the stateful [PlayerScreen]; this composable is stateless (apart from the slider drag) for screenshots.
 */
@Composable
fun PlayerOverlayContent(state: PlayerUiState, chrome: PlayerChrome, castState: CastState, actions: PlayerActions, backdrop: String? = null) {
    val p = state.playback
    val item = p.playback?.item
    Box(Modifier.fillMaxSize()) {
        when (p.phase) {
            PlaybackPhase.Idle, PlaybackPhase.Resolving, PlaybackPhase.Waiting, PlaybackPhase.Preparing ->
                if (p.phase == PlaybackPhase.Preparing && item != null) CenterSpinner() else WaitingScreen(state, backdrop, actions)
            PlaybackPhase.Error -> ErrorScreen(state, backdrop, actions)
            else -> {
                SeekFeedback(chrome)
                if (p.phase == PlaybackPhase.Buffering && !chrome.controlsVisible) CenterSpinner()
                AnimatedVisibility(chrome.controlsVisible, enter = fadeIn(), exit = fadeOut()) {
                    Controls(state, chrome, castState, actions)
                }
                state.upNext?.let { UpNextCard(it, actions, Modifier.align(Alignment.BottomEnd)) }
                state.message?.let { msg ->
                    Box(
                        Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 56.dp)
                            .clip(FtShapes.pill).background(Color(0xE6141419)).padding(horizontal = FtSpacing.l, vertical = FtSpacing.s),
                    ) { Text(msg, style = FtType.bodyStrong, maxLines = 2) }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.CenterSpinner() {
    CircularProgressIndicator(Modifier.align(Alignment.Center).size(48.dp), color = FtColors.Accent, strokeWidth = 3.dp)
}

@Composable
private fun Controls(state: PlayerUiState, chrome: PlayerChrome, castState: CastState, actions: PlayerActions) {
    val p = state.playback
    val playback = p.playback
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xB3000000), 0.25f to Color(0x33000000), 0.7f to Color(0x33000000), 1f to Color(0xCC000000)))) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = FtSpacing.s, vertical = FtSpacing.xs)) {
            // Top bar
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f).padding(horizontal = FtSpacing.xs)) {
                    Text(playback?.item?.title.orEmpty(), style = FtType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    playback?.item?.subtitle?.let { Text(it, style = FtType.caption.copy(color = Color(0xCCFFFFFF)), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                playback?.source?.label?.let { Tag(it, Modifier.widthIn(max = 220.dp), color = Color(0xCCFFFFFF)) }
                CastButton(castState, actions.onCast, tint = Color.White)
                IconButton(onClick = actions.onRotationLock) {
                    Icon(
                        if (chrome.rotationLocked) Icons.Rounded.ScreenLockRotation else Icons.Rounded.ScreenRotation,
                        if (chrome.rotationLocked) "Unlock rotation" else "Lock rotation",
                        tint = if (chrome.rotationLocked) FtColors.Accent else Color.White,
                    )
                }
            }
            // Center transport
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                RoundControl(Icons.Rounded.Replay10, "Back 10 seconds", 56.dp) { actions.onSeekBy(-10_000) }
                Spacer(Modifier.width(40.dp))
                Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                    if (p.phase == PlaybackPhase.Buffering) CircularProgressIndicator(Modifier.size(76.dp), color = FtColors.Accent, strokeWidth = 3.dp)
                    RoundControl(
                        when {
                            p.phase == PlaybackPhase.Ended -> Icons.Rounded.Replay
                            p.isPlaying -> Icons.Rounded.Pause
                            else -> Icons.Rounded.PlayArrow
                        },
                        if (p.isPlaying) "Pause" else "Play", 72.dp, filled = true,
                    ) { if (p.phase == PlaybackPhase.Ended) actions.onStartOver() else actions.onTogglePlay() }
                }
                Spacer(Modifier.width(40.dp))
                RoundControl(Icons.Rounded.Forward10, "Forward 10 seconds", 56.dp) { actions.onSeekBy(10_000) }
            }
            // Seek bar + secondary actions
            SeekBar(p.positionMs, p.durationMs, p.bufferedPositionMs, actions.onSeekTo)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ChromeTextButton(Icons.Rounded.Subtitles, "Audio & subtitles", actions.onTracks)
                ChromeTextButton(Icons.Rounded.Layers, "Versions", actions.onVersions)
                Spacer(Modifier.weight(1f))
                if (playback?.next != null) ChromeTextButton(Icons.Rounded.SkipNext, "Next episode", actions.onNext)
            }
        }
    }
}

@Composable
private fun RoundControl(icon: ImageVector, description: String, size: androidx.compose.ui.unit.Dp, filled: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(if (filled) Color(0x40FFFFFF) else Color.Transparent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, Modifier.size(size * 0.6f), tint = Color.White) }
}

@Composable
private fun ChromeTextButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
        Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(label, style = FtType.label.copy(color = Color.White))
    }
}

@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, bufferedMs: Long, onSeekTo: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = durationMs.coerceAtLeast(1)
    val fraction = dragging ?: (positionMs.toFloat() / duration).coerceIn(0f, 1f)
    val shownPos = (fraction * duration).toLong()
    Row(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
        Text(Format.clock(shownPos), style = FtType.label.copy(color = Color.White), modifier = Modifier.widthIn(min = 52.dp))
        Box(Modifier.weight(1f).padding(horizontal = FtSpacing.s), contentAlignment = Alignment.Center) {
            SeekSlider(
                value = fraction, onValueChange = { dragging = it },
                onValueChangeFinished = { dragging?.let { onSeekTo((it * duration).toLong()) }; dragging = null },
                buffered = bufferedMs.toFloat() / duration, enabled = durationMs > 0,
            )
        }
        Text("-" + Format.clock((durationMs - shownPos).coerceAtLeast(0)), style = FtType.label.copy(color = Color(0xCCFFFFFF)), modifier = Modifier.widthIn(min = 56.dp), textAlign = TextAlign.End)
    }
}

/** Ripple-style half-disc with "10 seconds" on the side that was double-tapped. */
@Composable
private fun BoxScope.SeekFeedback(chrome: PlayerChrome) {
    if (chrome.seekFeedback == 0) return
    val forward = chrome.seekFeedback > 0
    Box(
        Modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.38f)
            .clip(if (forward) RoundedCornerShape(topStartPercent = 100, bottomStartPercent = 100) else RoundedCornerShape(topEndPercent = 100, bottomEndPercent = 100))
            .background(Color(0x33FFFFFF)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (forward) Icons.Rounded.FastForward else Icons.Rounded.FastRewind, null, Modifier.size(36.dp), tint = Color.White)
            Text("${chrome.seekFeedbackSeconds} seconds", style = FtType.label.copy(color = Color.White))
        }
    }
}

@Composable
private fun UpNextCard(up: UpNextUi, actions: PlayerActions, modifier: Modifier) {
    Row(
        modifier.safeDrawingPadding().padding(FtSpacing.l).widthIn(max = 380.dp).clip(FtShapes.cardLarge).background(Color(0xE6141419)).padding(FtSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(120.dp).aspectRatio(16f / 9f).clip(FtShapes.card)) {
            FtImage(up.next.images.landscape(), up.next.title, Modifier.fillMaxSize())
            if (up.secondsLeft != null) {
                Box(Modifier.fillMaxSize().background(Color(0x80000000)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { up.secondsLeft!! / 10f }, modifier = Modifier.size(40.dp), color = FtColors.Accent,
                        trackColor = Color(0x40FFFFFF), strokeWidth = 3.dp,
                    )
                    Text("${up.secondsLeft}", style = FtType.title.copy(color = Color.White))
                }
            }
        }
        Spacer(Modifier.width(FtSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(if (up.secondsLeft != null) "Next episode in ${up.secondsLeft}" else "Up next", style = FtType.caption.copy(color = FtColors.Accent))
            Text(up.next.title, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            up.next.subtitle?.let { Text(it, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
                Button(
                    onClick = actions.onNext, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.height(34.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent),
                ) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Text("Play now", style = FtType.label.copy(color = FtColors.OnAccent)) }
                TextButton(onClick = actions.onDismissUpNext, modifier = Modifier.height(34.dp)) { Text(if (up.secondsLeft != null) "Cancel" else "Dismiss", style = FtType.label) }
            }
        }
    }
}

// ------------------------------------------------------------------ Status screens

@Composable
private fun StatusBackground(backdrop: String?, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (backdrop != null) {
            FtImage(TmdbSize.resize(backdrop, TmdbSize.W780), null, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Color(0xD90A0A0F)))
        }
        content()
    }
}

/** Resolving / 202 waiting (job status + download progress). */
@Composable
private fun WaitingScreen(state: PlayerUiState, backdrop: String?, actions: PlayerActions) {
    val job = state.playback.job
    StatusBackground(backdrop) {
        IconButton(onClick = actions.onBack, modifier = Modifier.safeDrawingPadding().padding(FtSpacing.xs)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
        Column(Modifier.align(Alignment.Center).widthIn(max = 420.dp).padding(FtSpacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
            if (job?.progress != null && job.status == JobStatus.Downloading) {
                CircularProgressIndicator(progress = { job.progress!! }, modifier = Modifier.size(56.dp), color = FtColors.Accent, trackColor = Color(0x33FFFFFF), strokeWidth = 4.dp)
            } else {
                CircularProgressIndicator(Modifier.size(56.dp), color = FtColors.Accent, strokeWidth = 4.dp)
            }
            Spacer(Modifier.height(FtSpacing.l))
            Text(waitingTitle(state), style = FtType.title, textAlign = TextAlign.Center)
            Spacer(Modifier.height(FtSpacing.xs))
            Text(
                when (job?.status) {
                    null -> "Getting the stream ready…"
                    JobStatus.Searching -> "Looking for a release that plays directly on this device."
                    JobStatus.Downloading -> "It's cached on TorBox, so this only takes a few seconds."
                    JobStatus.Ready -> "Starting the stream…"
                    else -> job.message ?: "This usually takes a few seconds."
                },
                style = FtType.body, textAlign = TextAlign.Center,
            )
            if (job?.progress != null && job.status == JobStatus.Downloading) {
                Spacer(Modifier.height(FtSpacing.s))
                Text("${(job.progress!! * 100).toInt()}%", style = FtType.label.copy(color = FtColors.Accent))
            }
        }
    }
}

private fun waitingTitle(state: PlayerUiState): String = when (state.playback.job?.status) {
    JobStatus.Queued -> "Queued…"
    JobStatus.Searching -> "Finding the best release…"
    JobStatus.Downloading -> "Adding to TorBox…"
    JobStatus.Ready -> "Almost ready…"
    else -> "Starting playback…"
}

@Composable
private fun ErrorScreen(state: PlayerUiState, backdrop: String?, actions: PlayerActions) {
    val p = state.playback
    StatusBackground(backdrop) {
        IconButton(onClick = actions.onBack, modifier = Modifier.safeDrawingPadding().padding(FtSpacing.xs)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
        Column(Modifier.align(Alignment.Center).widthIn(max = 460.dp).padding(FtSpacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (p.canRequest) Icons.Rounded.CloudDownload else Icons.Rounded.ErrorOutline, null, Modifier.size(48.dp), tint = if (p.canRequest) FtColors.Accent else FtColors.Error)
            Spacer(Modifier.height(FtSpacing.m))
            Text(if (p.canRequest) "Not available to stream yet" else "Playback failed", style = FtType.headline, textAlign = TextAlign.Center)
            Spacer(Modifier.height(FtSpacing.xs))
            Text(p.error?.userMessage ?: "Something went wrong.", style = FtType.body, textAlign = TextAlign.Center)
            val requested = state.requestJob != null
            if (requested) {
                Spacer(Modifier.height(FtSpacing.m))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = FtColors.Success)
                    Spacer(Modifier.width(6.dp))
                    Text(state.message ?: "Requested. We'll fetch it in the background.", style = FtType.body.copy(color = FtColors.Success))
                }
            }
            Spacer(Modifier.height(FtSpacing.l))
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                if (p.canRequest && !requested) {
                    Button(onClick = actions.onRequest, colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent)) {
                        Icon(Icons.Rounded.CloudDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Request it")
                    }
                }
                OutlinedButton(onClick = actions.onRetry) { Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Try again") }
                if (!p.canRequest) OutlinedButton(onClick = actions.onVersions) { Text("Other versions") }
            }
        }
    }
}

// ------------------------------------------------------------------ Tracks sheet

/**
 * Audio and subtitle choices (bottom sheet body). Below the subtitle tracks: "Search online…" (when the server has
 * OpenSubtitles) and "Subtitle appearance…".
 */
@Composable
fun TrackSheetContent(
    tracks: TrackLists,
    onAudio: (String) -> Unit,
    onSubtitle: (String?) -> Unit,
    online: OnlineSubtitlesUi = OnlineSubtitlesUi(),
    style: SubtitleStyle = SubtitleStyle(),
    onSearchOnline: () -> Unit = {},
    onAppearance: () -> Unit = {},
    subtitleDelayMs: Long = 0,
    /** Opens the floating sync bar (the sheet would cover the subtitles); null hides the row. */
    onSubtitleSync: (() -> Unit)? = null,
) {
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = FtSpacing.xl)) {
        item { SheetHeader("Audio") }
        if (tracks.audio.isEmpty()) item { Text("No audio tracks", Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), style = FtType.body) }
        items(tracks.audio, key = { "a" + it.id }) { t -> TrackRow(t.label, t.selected, t.supported, { onAudio(t.id) }, unsupportedNote = "Not supported on this device") }
        item { SheetHeader("Subtitles") }
        item { TrackRow("Off", tracks.subtitlesOff, true, { onSubtitle(null) }) }
        items(tracks.subtitles, key = { "s" + it.id }) { t ->
            TrackRow(t.label, t.selected, t.supported, { onSubtitle(t.id) }, note = if (t.externalId != null) "Downloaded for this playback" else null)
        }
        item { HorizontalDivider(Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.xs), color = FtColors.Outline.copy(alpha = 0.6f)) }
        if (onSubtitleSync != null && !tracks.subtitlesOff) item { ActionRow(Icons.Rounded.Subtitles, "Subtitle sync…", SubtitleSync.summary(subtitleDelayMs), onSubtitleSync) }
        if (online.available) item {
            ActionRow(Icons.Rounded.Search, "Search online…", listOfNotNull("OpenSubtitles", online.downloadsRemaining?.let { "$it downloads left today" }).joinToString(" · "), onSearchOnline)
        }
        item { ActionRow(Icons.Rounded.TextFields, "Subtitle appearance…", style.summary, onAppearance) }
    }
}

/**
 * Floating "Subtitle sync" bar over the top of the video (so the subtitles stay visible while adjusting):
 * −1 s / −0.1 s / +0.1 s / +1 s apply instantly.
 */
@Composable
fun SubtitleSyncBar(delayMs: Long, onDelta: (Long) -> Unit, onReset: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = FtSpacing.m)
            .clip(FtShapes.cardLarge).background(Color(0xE6101018)).padding(horizontal = FtSpacing.m, vertical = FtSpacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Subtitle sync", style = FtType.bodyStrong.copy(color = Color.White))
                Text(SubtitleSync.summary(delayMs), style = FtType.caption)
            }
            if (delayMs != 0L) androidx.compose.material3.TextButton(onClick = onReset) { Text("Reset") }
            androidx.compose.material3.TextButton(onClick = onDone) { Text("Done") }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            SubtitleSync.STEPS_MS.forEach { step ->
                androidx.compose.material3.OutlinedButton(
                    onClick = { onDelta(step) }, modifier = Modifier.weight(1f).height(36.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text(SubtitleSync.stepLabel(step), style = FtType.label.copy(color = Color.White), maxLines = 1) }
            }
        }
    }
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = FtSpacing.l, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), tint = FtColors.TextSecondary)
        Spacer(Modifier.width(FtSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(title, style = FtType.bodyStrong)
            subtitle?.let { Text(it, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = FtColors.TextTertiary)
    }
}

/** OpenSubtitles results with a language switcher (sheet body). Picking a result downloads and attaches it. */
@Composable
fun OnlineSubtitlesSheetContent(
    online: OnlineSubtitlesUi,
    onLanguage: (String) -> Unit,
    onPick: (SubtitleResult) -> Unit,
    onBack: () -> Unit,
) {
    val langName = TrackLabels.languageName(online.language) ?: online.language
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(end = FtSpacing.l), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text("Search online", style = FtType.title)
                Text("OpenSubtitles · $langName", style = FtType.caption)
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = FtSpacing.l, vertical = FtSpacing.xs), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            items(online.languages, key = { it }) { code ->
                ChoiceChip(TrackLabels.languageName(code) ?: code, code == online.language, { if (code != online.language) onLanguage(code) })
            }
        }
        when {
            online.loading -> Column(Modifier.fillMaxWidth().padding(vertical = FtSpacing.xxl), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(32.dp), color = FtColors.Accent, strokeWidth = 3.dp)
                Spacer(Modifier.height(FtSpacing.m))
                Text("Searching OpenSubtitles…", style = FtType.body)
            }
            online.error != null && online.results.isEmpty() -> InlineMessage("Couldn't search subtitles", online.error!!, error = true)
            online.searched && online.results.isEmpty() -> InlineMessage("No $langName subtitles found", "Try another language.")
            else -> LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = FtSpacing.xl)) {
                online.error?.let { e -> item("error") { Text(e, Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), style = FtType.bodyStrong.copy(color = FtColors.Error)) } }
                items(online.results, key = { it.subtitleId }) { r ->
                    OnlineResultRow(r, online.fetchingId == r.subtitleId, r.subtitleId in online.attachedIds) { if (online.fetchingId == null) onPick(r) }
                }
            }
        }
    }
}

@Composable
private fun InlineMessage(title: String, body: String, error: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.xl, vertical = FtSpacing.xxl), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = FtType.title.copy(color = if (error) FtColors.Error else FtColors.TextPrimary), textAlign = TextAlign.Center)
        Spacer(Modifier.height(FtSpacing.xs))
        Text(body, style = FtType.body, textAlign = TextAlign.Center)
    }
}

@Composable
private fun OnlineResultRow(r: SubtitleResult, fetching: Boolean, attached: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = FtSpacing.l, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(TrackLabels.languageName(r.language) ?: r.language, style = FtType.bodyStrong)
                if (r.hashMatch) Tag("EXACT MATCH", color = FtColors.Teal, filled = true)
                if (r.hearingImpaired) Tag("SDH")
                if (r.forced) Tag("FORCED", color = FtColors.Warning)
            }
            Text(r.release ?: "Release not specified", style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Format.downloads(r.downloads), style = FtType.caption.copy(color = FtColors.TextTertiary))
        }
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            when {
                fetching -> if (LocalInspectionMode.current) {
                    CircularProgressIndicator(progress = { 0.3f }, modifier = Modifier.size(22.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                } else {
                    CircularProgressIndicator(Modifier.size(22.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                }
                attached -> Icon(Icons.Rounded.Check, "Added", tint = FtColors.Accent)
                else -> Icon(Icons.Rounded.CloudDownload, "Download", tint = FtColors.TextSecondary)
            }
        }
    }
}

@Composable
private fun SheetHeader(text: String) {
    Text(text, Modifier.padding(start = FtSpacing.l, end = FtSpacing.l, top = FtSpacing.l, bottom = FtSpacing.xs), style = FtType.label.copy(color = FtColors.Accent))
}

@Composable
private fun TrackRow(label: String, selected: Boolean, supported: Boolean, onClick: () -> Unit, unsupportedNote: String? = null, note: String? = null) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = supported, onClick = onClick).padding(horizontal = FtSpacing.l, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (selected) Icon(Icons.Rounded.Check, "Selected", tint = FtColors.Accent)
        }
        Spacer(Modifier.width(FtSpacing.m))
        Column {
            Text(label, style = FtType.bodyStrong.copy(color = if (supported) FtColors.TextPrimary else FtColors.TextTertiary))
            if (!supported && unsupportedNote != null) Text(unsupportedNote, style = FtType.caption)
            else note?.let { Text(it, style = FtType.caption) }
        }
    }
}
