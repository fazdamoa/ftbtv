package app.ftbtv.feature.mobile.cast

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.mediarouter.app.MediaRouteChooserDialog
import androidx.mediarouter.app.MediaRouteControllerDialog
import app.ftbtv.core.player.CastState
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.components.portrait
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.model.JobStatus
import app.ftbtv.feature.mobile.R
import app.ftbtv.feature.mobile.ui.SeekSlider

/** Short status line for the controllers. */
fun CastPlaybackState.statusText(): String = when (phase) {
    CastPhase.Resolving -> "Getting a Cast-ready version…"
    CastPhase.Waiting -> when (job?.status) {
        JobStatus.Downloading -> "Adding to TorBox" + (job.progress?.let { " · ${(it * 100).toInt()}%" } ?: "…")
        JobStatus.Searching -> "Finding a release your TV can play…"
        else -> "Preparing…"
    }
    CastPhase.Loading -> "Loading on ${deviceName ?: "TV"}…"
    CastPhase.Buffering -> "Buffering on ${deviceName ?: "TV"}…"
    CastPhase.Playing, CastPhase.Paused -> "Casting to ${deviceName ?: "TV"}"
    CastPhase.Ended -> "Finished on ${deviceName ?: "TV"}"
    CastPhase.Error -> error?.userMessage ?: "Couldn't cast this"
    CastPhase.Idle -> "Connected to ${deviceName ?: "TV"}"
}

/** Mini controller shown above the bottom bar while casting. Tap opens the expanded controller. */
@Composable
fun MiniController(state: CastPlaybackState, onOpen: () -> Unit, onTogglePlay: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val item = state.item
    Column(
        modifier.fillMaxWidth().padding(horizontal = FtSpacing.s, vertical = FtSpacing.xs)
            .clip(FtShapes.cardLarge).background(FtColors.SurfaceHighlight).clickable(onClick = onOpen),
    ) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(start = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 32.dp, height = 46.dp).clip(FtShapes.chip)) {
                FtImage(item?.images?.portrait(), item?.title, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(FtSpacing.m))
            Column(Modifier.weight(1f)) {
                Text(item?.title ?: "Casting", style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CastConnected, null, Modifier.size(13.dp), tint = if (state.phase == CastPhase.Error) FtColors.Error else FtColors.Accent)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        state.statusText(), style = FtType.caption.copy(color = if (state.phase == CastPhase.Error) FtColors.Error else FtColors.TextSecondary),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when (state.phase) {
                CastPhase.Resolving, CastPhase.Waiting, CastPhase.Loading ->
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), color = FtColors.Accent, strokeWidth = 2.dp) }
                CastPhase.Error, CastPhase.Idle -> Unit
                else -> IconButton(onClick = onTogglePlay) {
                    Icon(
                        when (state.phase) { CastPhase.Ended -> Icons.Rounded.Replay; CastPhase.Playing, CastPhase.Buffering -> Icons.Rounded.Pause; else -> Icons.Rounded.PlayArrow },
                        if (state.isPlaying) "Pause" else "Play", Modifier.size(30.dp),
                    )
                }
            }
            IconButton(onClick = onStop) { Icon(Icons.Rounded.Close, "Stop casting", tint = FtColors.TextSecondary) }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(FtColors.Outline)) {
            Box(Modifier.fillMaxWidth(state.progress).height(2.dp).background(FtColors.Accent))
        }
    }
}

class CastControlActions(
    val onCollapse: () -> Unit = {},
    val onTogglePlay: () -> Unit = {},
    val onSeekBy: (Long) -> Unit = {},
    val onSeekTo: (Long) -> Unit = {},
    val onPlayOnPhone: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRequest: () -> Unit = {},
)

/** Expanded controller (Compose, styled with our tokens instead of the Cast SDK's ExpandedControllerActivity). */
@Composable
fun CastControlContent(state: CastPlaybackState, actions: CastControlActions) {
    val item = state.item
    Box(Modifier.fillMaxSize().background(FtColors.Background)) {
        FtImage(TmdbSize.resize(item?.images?.backdrop ?: item?.images?.still ?: item?.images?.poster, TmdbSize.W780), null, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xE60A0A0F), 0.5f to Color(0xF20A0A0F), 1f to FtColors.Background)))
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = actions.onCollapse) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", Modifier.size(30.dp)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("CASTING TO", style = FtType.badge.copy(color = FtColors.TextSecondary))
                    Text(state.deviceName ?: "Cast device", style = FtType.bodyStrong.copy(color = FtColors.Accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(48.dp))
            }
            Spacer(Modifier.height(FtSpacing.xl))
            Box(Modifier.widthIn(max = 260.dp).fillMaxWidth(0.62f).aspectRatio(2f / 3f).clip(FtShapes.cardLarge)) {
                FtImage(TmdbSize.resize(item?.images?.portrait(), TmdbSize.W500), item?.title, Modifier.fillMaxSize())
                if (state.phase in setOf(CastPhase.Resolving, CastPhase.Waiting, CastPhase.Loading)) {
                    Box(Modifier.fillMaxSize().background(Color(0xB30A0A0F)), contentAlignment = Alignment.Center) {
                        val p = state.job?.progress
                        if (p != null && state.job.status == JobStatus.Downloading) {
                            CircularProgressIndicator(progress = { p }, modifier = Modifier.size(52.dp), color = FtColors.Accent, trackColor = Color(0x33FFFFFF), strokeWidth = 4.dp)
                        } else CircularProgressIndicator(Modifier.size(52.dp), color = FtColors.Accent, strokeWidth = 4.dp)
                    }
                }
            }
            Spacer(Modifier.height(FtSpacing.xl))
            Column(Modifier.padding(horizontal = FtSpacing.xl).widthIn(max = 520.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(item?.title ?: "", style = FtType.headline, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                item?.subtitle?.let { Text(it, style = FtType.body, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Spacer(Modifier.height(FtSpacing.xs))
                Text(state.statusText(), style = FtType.caption.copy(color = if (state.phase == CastPhase.Error) FtColors.Error else FtColors.TextSecondary), textAlign = TextAlign.Center)
                state.playback?.source?.label?.let { Text(it, Modifier.padding(top = 2.dp), style = FtType.caption.copy(color = FtColors.TextTertiary), textAlign = TextAlign.Center) }

                if (state.phase == CastPhase.Error) {
                    Spacer(Modifier.height(FtSpacing.l))
                    Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(32.dp), tint = FtColors.Error)
                    Spacer(Modifier.height(FtSpacing.m))
                    Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                        if (state.canRequest && state.requestJob == null) {
                            Button(onClick = actions.onRequest, colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent)) {
                                Icon(Icons.Rounded.CloudDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Request it")
                            }
                        }
                        OutlinedButton(onClick = actions.onRetry) { Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Try again") }
                    }
                    state.message?.let { Text(it, Modifier.padding(top = FtSpacing.s), style = FtType.body.copy(color = FtColors.Success), textAlign = TextAlign.Center) }
                } else {
                    Spacer(Modifier.height(FtSpacing.l))
                    CastSeekBar(state, actions.onSeekTo)
                    Row(Modifier.padding(top = FtSpacing.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.xl)) {
                        IconButton(onClick = { actions.onSeekBy(-10_000) }, Modifier.size(56.dp)) { Icon(Icons.Rounded.Replay10, "Back 10 seconds", Modifier.size(34.dp)) }
                        Box(
                            Modifier.size(72.dp).clip(CircleShape).background(FtColors.Accent).clickable(onClick = actions.onTogglePlay),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                when (state.phase) { CastPhase.Ended -> Icons.Rounded.Replay; CastPhase.Playing, CastPhase.Buffering -> Icons.Rounded.Pause; else -> Icons.Rounded.PlayArrow },
                                if (state.isPlaying) "Pause" else "Play", Modifier.size(40.dp), tint = FtColors.OnAccent,
                            )
                        }
                        IconButton(onClick = { actions.onSeekBy(10_000) }, Modifier.size(56.dp)) { Icon(Icons.Rounded.Forward10, "Forward 10 seconds", Modifier.size(34.dp)) }
                    }
                }
                Spacer(Modifier.height(FtSpacing.xl))
                Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                    OutlinedButton(onClick = actions.onPlayOnPhone, enabled = state.itemId != null) {
                        Icon(Icons.Rounded.PhoneAndroid, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Play on this phone")
                    }
                    OutlinedButton(onClick = actions.onStop) {
                        Icon(Icons.Rounded.StopCircle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop casting")
                    }
                }
                Spacer(Modifier.height(FtSpacing.xl))
            }
        }
    }
}

@Composable
private fun CastSeekBar(state: CastPlaybackState, onSeekTo: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.coerceAtLeast(1)
    val fraction = dragging ?: state.progress
    val shown = (fraction * duration).toLong()
    Column(Modifier.fillMaxWidth()) {
        SeekSlider(
            value = fraction, onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { onSeekTo((it * duration).toLong()) }; dragging = null },
            enabled = state.durationMs > 0 && state.phase in setOf(CastPhase.Playing, CastPhase.Paused, CastPhase.Buffering),
            trackColor = FtColors.Outline,
        )
        Row(Modifier.fillMaxWidth()) {
            Text(Format.clock(shown), style = FtType.label.copy(color = FtColors.TextSecondary))
            Spacer(Modifier.weight(1f))
            Text("-" + Format.clock((state.durationMs - shown).coerceAtLeast(0)), style = FtType.label.copy(color = FtColors.TextSecondary))
        }
    }
}

/** Route chooser / controller dialogs (the MediaRouter UI, themed). Returns false when Cast isn't available. */
object CastDialogs {
    fun show(context: Context, state: CastState): Boolean {
        val remote = MobileCast.remoteRef ?: return false
        val selector = remote.routeSelector ?: return false
        return runCatching {
            if (state is CastState.Connected || state is CastState.Connecting) {
                MediaRouteControllerDialog(context, R.style.Theme_Ftbtv_MediaRouter).show()
            } else {
                MediaRouteChooserDialog(context, R.style.Theme_Ftbtv_MediaRouter).apply { routeSelector = selector }.show()
            }
            true
        }.getOrDefault(false)
    }
}
