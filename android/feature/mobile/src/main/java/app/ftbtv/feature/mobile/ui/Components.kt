package app.ftbtv.feature.mobile.ui

import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Progress
import app.ftbtv.core.player.CastState
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ProgressLine
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.components.landscape
import app.ftbtv.core.ui.components.portrait
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtDimens
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import androidx.compose.foundation.combinedClickable

/** Progress worth drawing on a card (started, not finished). */
fun Progress?.visiblePercent(): Float? = this?.takeIf { !it.watched && it.percent > 0.5f }?.percent

/** "2019 · ★ 8.4" style metadata joined with dots. */
fun metaLine(vararg parts: String?): String = parts.filterNotNull().filter { it.isNotBlank() }.joinToString("  ·  ")

/** Poster (2:3) card with title below. */
@Composable
fun PosterCard(
    card: Card,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = FtDimens.phonePosterWidth,
    showTitle: Boolean = true,
    caption: String? = card.year?.toString() ?: card.subtitle,
) {
    Column(
        (if (width != null) modifier.width(width) else modifier.fillMaxWidth())
            .clip(FtShapes.card)
            .clickable(onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(FtDimens.POSTER_ASPECT).clip(FtShapes.card)) {
            FtImage(card.images.portrait(), card.title, Modifier.fillMaxSize())
            if (card.images.portrait() == null) TitleFallback(card.title)
            card.progress.visiblePercent()?.let { ProgressLine(it, Modifier.align(Alignment.BottomCenter).padding(6.dp)) }
            if (card.progress?.watched == true) WatchedBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        if (showTitle) {
            Text(card.title, Modifier.padding(top = 6.dp), style = FtType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            caption?.let { Text(it, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Landscape (16:9) card: still/backdrop with progress, title and subtitle below. Continue/Next Up cards. */
@Composable
fun LandscapeCard(
    card: Card, onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp? = FtDimens.phoneLandscapeWidth, playOverlay: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    Column((if (width != null) modifier.width(width) else modifier.fillMaxWidth()).clip(FtShapes.card).combinedClickable(onLongClick = onLongClick, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(FtDimens.LANDSCAPE_ASPECT).clip(FtShapes.card)) {
            FtImage(TmdbSize.resize(card.images.landscape(), TmdbSize.W780), card.title, Modifier.fillMaxSize())
            if (playOverlay) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xB3000000))))
                Box(
                    Modifier.align(Alignment.Center).size(40.dp).clip(CircleShape).background(Color(0x99000000))
                        .border(1.5.dp, Color(0xCCFFFFFF), CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.PlayArrow, null, tint = Color.White) }
            }
            card.progress.visiblePercent()?.let { ProgressLine(it, Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 7.dp)) }
            CardFlag(card, Modifier.align(Alignment.TopStart).padding(8.dp))
        }
        val (title, sub) = landscapeTexts(card)
        Text(title, Modifier.padding(top = 6.dp), style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
        sub?.let { Text(it, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** Episodes: show title on top, "S1 · E3 · Episode name" below; movies: title + remaining time. */
fun landscapeTexts(card: Card): Pair<String, String?> {
    if (card.kind == ItemKind.Episode) {
        val parts = card.subtitle?.split(" · ").orEmpty()
        val show = parts.lastOrNull()?.takeIf { parts.size >= 3 }
        val code = parts.take(2).joinToString(" · ").takeIf { parts.size >= 3 }
        if (show != null) return show to metaLine(code, card.title)
    }
    val left = card.progress?.takeIf { !it.watched && it.positionMs > 0 }?.let { Format.remaining(it.positionMs, it.durationMs) }
    return card.title to (left ?: card.subtitle ?: card.year?.toString())
}

@Composable
private fun TitleFallback(title: String) {
    Box(Modifier.fillMaxSize().padding(FtSpacing.s), contentAlignment = Alignment.Center) {
        Text(title, style = FtType.label.copy(color = FtColors.TextSecondary), textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
}

/** "NEW" (Next up, aired this week) in the accent colour, or a Coming soon episode's air day ("TOMORROW", "FRIDAY"). */
@Composable
fun CardFlag(card: Card, modifier: Modifier = Modifier) {
    val upcoming = card.airDate?.takeIf { it > java.time.LocalDate.now().toString() }
    val (text, bg, fg) = when {
        upcoming != null -> Triple(Format.airDay(upcoming) ?: return, Color(0xD90A0A0F), FtColors.TextPrimary)
        card.isNew && card.progress?.watched != true -> Triple("New", FtColors.Accent, FtColors.OnAccent)
        else -> return
    }
    Box(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text.uppercase(), style = FtType.caption.copy(color = fg, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 0.6.sp), maxLines = 1)
    }
}

@Composable
fun WatchedBadge(modifier: Modifier = Modifier) {
    Box(modifier.size(20.dp).clip(CircleShape).background(Color(0xCC0A0A0F)), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.CheckCircle, "Watched", Modifier.size(18.dp), tint = FtColors.Accent)
    }
}

@Composable
fun RatingText(rating: Double?, modifier: Modifier = Modifier) {
    val r = Format.rating(rating) ?: return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Star, null, Modifier.size(14.dp), tint = FtColors.Accent)
        Spacer(Modifier.width(3.dp))
        Text(r, style = FtType.label)
    }
}

/** Small pill label, e.g. "4K", "In library", "Cached". */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = FtColors.TextSecondary, filled: Boolean = false) {
    Box(
        modifier.clip(FtShapes.chip)
            .then(if (filled) Modifier.background(color.copy(alpha = 0.16f)) else Modifier.border(1.dp, color.copy(alpha = 0.5f), FtShapes.chip))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) { Text(text, style = FtType.badge.copy(color = color)) }
}

/** Row header with an optional "See all". */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    /** What the link on the right says; without [onSeeAll] it's only a note. */
    action: String? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector = Icons.AutoMirrored.Rounded.ArrowForward,
    onSeeAll: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().padding(horizontal = FtSpacing.l), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = FtType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onSeeAll != null) {
            Row(Modifier.clip(FtShapes.pill).clickable(onClick = onSeeAll).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(action ?: "See all", style = FtType.label.copy(color = FtColors.TextSecondary))
                Icon(icon, null, Modifier.padding(start = 2.dp).size(14.dp), tint = FtColors.TextSecondary)
            }
        } else if (action != null) {
            Text(action, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = FtType.label.copy(color = FtColors.TextSecondary))
        }
    }
}

// ------------------------------------------------------------------ Loading / error / empty

/** Shimmering placeholder block (static in previews/screenshots). */
@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = FtShapes.card) {
    val static = LocalInspectionMode.current
    val alpha = if (static) 1f else {
        val t = rememberInfiniteTransition(label = "skeleton")
        val a by t.animateFloat(0.55f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "alpha")
        a
    }
    Box(modifier.clip(shape).alpha(alpha).background(FtColors.SurfaceRaised))
}

@Composable
fun SkeletonRow(landscape: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        Skeleton(Modifier.padding(horizontal = FtSpacing.l).width(140.dp).height(18.dp), RoundedCornerShape(4.dp))
        Row(Modifier.padding(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            repeat(if (landscape) 2 else 4) {
                Skeleton(
                    Modifier.width(if (landscape) FtDimens.phoneLandscapeWidth else FtDimens.phonePosterWidth)
                        .aspectRatio(if (landscape) FtDimens.LANDSCAPE_ASPECT else FtDimens.POSTER_ASPECT),
                )
            }
        }
    }
}

@Composable
fun MessageState(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = FtSpacing.xxl, vertical = FtSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(FtColors.SurfaceRaised), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = FtColors.TextSecondary)
        }
        Spacer(Modifier.height(FtSpacing.l))
        Text(title, style = FtType.title, textAlign = TextAlign.Center)
        body?.let {
            Spacer(Modifier.height(FtSpacing.xs))
            Text(it, Modifier.widthIn(max = 360.dp), style = FtType.body, textAlign = TextAlign.Center)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(FtSpacing.l))
            Button(onClick = onAction) { Text(actionLabel) }
        }
        if (secondaryLabel != null && onSecondary != null) {
            Spacer(Modifier.height(FtSpacing.xs))
            OutlinedButton(onClick = onSecondary) { Text(secondaryLabel) }
        }
    }
}

@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) =
    MessageState(Icons.Rounded.CloudOff, "Couldn't load this", modifier, body = message, actionLabel = "Try again", onAction = onRetry)

// ------------------------------------------------------------------ Cast button

/** Cast icon for top bars. Hidden while Cast is unavailable or there are no devices (Cast design guidelines). */
@Composable
fun CastButton(state: CastState, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = FtColors.TextPrimary) {
    if (state == CastState.Unavailable || state == CastState.NoDevices) return
    val connecting = state is CastState.Connecting
    val alpha = if (connecting && !LocalInspectionMode.current) {
        val t = rememberInfiniteTransition(label = "cast")
        val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "castAlpha")
        a
    } else 1f
    IconButton(onClick = onClick, modifier = modifier) {
        val connected = state is CastState.Connected
        Icon(
            if (connected) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
            contentDescription = if (connected) "Casting to ${(state as CastState.Connected).deviceName ?: "device"}" else "Cast",
            modifier = Modifier.alpha(alpha),
            tint = if (connected) FtColors.Accent else tint,
        )
    }
}

/** Primary coral pill button with icon. */
@Composable
fun PrimaryButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick, modifier = modifier.height(48.dp), enabled = enabled,
        contentPadding = PaddingValues(horizontal = 20.dp),
        colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, style = FtType.bodyStrong.copy(color = if (enabled) FtColors.OnAccent else FtColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Secondary translucent pill button. */
@Composable
fun SecondaryButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick, modifier = modifier.height(48.dp),
        contentPadding = PaddingValues(horizontal = 18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0x33FFFFFF), contentColor = FtColors.TextPrimary),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)) }
        Text(text, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Thin seek bar: 4 dp track with buffered + played segments and a small round thumb (video-player style). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SeekSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    buffered: Float = 0f,
    enabled: Boolean = true,
    trackColor: Color = Color(0x33FFFFFF),
    bufferedColor: Color = Color(0x66FFFFFF),
) {
    androidx.compose.material3.Slider(
        value = value, onValueChange = onValueChange, onValueChangeFinished = onValueChangeFinished, enabled = enabled, modifier = modifier,
        thumb = { Box(Modifier.size(16.dp).clip(CircleShape).background(FtColors.Accent)) },
        track = { s ->
            val fraction = ((s.value - s.valueRange.start) / (s.valueRange.endInclusive - s.valueRange.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(trackColor)) {
                Box(Modifier.fillMaxWidth(buffered.coerceIn(0f, 1f)).height(4.dp).background(bufferedColor))
                Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(FtColors.Accent))
            }
        },
    )
}
