package app.ftbtv.feature.tv.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.aspectRatio
import androidx.tv.material3.Text
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing

/** Text styles carry the token color; inside focus-aware surfaces we want the surface's content color instead. */
fun TextStyle.inherit(): TextStyle = copy(color = Color.Unspecified)

private val ButtonShape = RoundedCornerShape(8.dp)

/**
 * Things with text on them don't grow when focused: enlarged letters look soft on a TV, and the fill already shows it.
 *
 * The one button style of the TV UI: translucent "glass" at rest, solid coral with dark text when focused (the focus
 * position must be obvious from across the room). [primary] gives a brighter resting state.
 */
@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(ButtonShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) FtColors.TextPrimary.copy(alpha = 0.92f) else TvColors.Glass,
            contentColor = if (primary) FtColors.Background else FtColors.TextPrimary,
            focusedContainerColor = TvColors.FocusFill,
            focusedContentColor = TvColors.OnFocus,
            pressedContainerColor = FtColors.AccentDim,
            pressedContentColor = TvColors.OnFocus,
            disabledContainerColor = TvColors.Glass.copy(alpha = 0.08f),
            disabledContentColor = FtColors.TextTertiary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            Modifier.padding(
                horizontal = if (compact) 10.dp else 14.dp,
                vertical = if (compact) 4.dp else 7.dp,
            ).heightIn(min = if (compact) 16.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 15.dp else 17.dp))
            if (text.isNotEmpty()) Text(text, style = (if (compact) TvType.label else TvType.bodyStrong).inherit(), maxLines = 1)
        }
    }
}

/** Round icon-only button with an accessible label (player controls, small actions). */
@Composable
fun TvIconButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 34.dp) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = TvColors.Glass,
            contentColor = FtColors.TextPrimary,
            focusedContainerColor = TvColors.FocusFill,
            focusedContentColor = TvColors.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.align(Alignment.Center).size(size * 0.5f))
    }
}

/** Filter/sort chip. Selected: light fill; focused: solid coral. */
@Composable
fun TvChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(FtShapes.pill),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) TvColors.GlassStrong else Color.Transparent,
            contentColor = if (selected) FtColors.TextPrimary else FtColors.TextSecondary,
            focusedContainerColor = TvColors.FocusFill,
            focusedContentColor = TvColors.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Text(text, Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.xs + FtSpacing.xxs), style = TvType.label.inherit(), maxLines = 1)
    }
}

/** Small rounded label, e.g. "4K", "DV", "PG-13". */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, color: Color = FtColors.TextPrimary, outlined: Boolean = true) {
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (outlined) Color.Transparent else color.copy(alpha = 0.18f))
            .then(if (outlined) Modifier.borderStroke(color.copy(alpha = 0.6f)) else Modifier)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    ) { Text(text, style = TvType.badge.copy(color = color), maxLines = 1) }
}

private fun Modifier.borderStroke(color: Color) = border(1.dp, color, RoundedCornerShape(4.dp))

/** Loading indicator. Static ring in screenshot tests (infinite animations never settle there). */
@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 36.dp, color: Color = FtColors.Accent) {
    if (LocalInspectionMode.current) {
        CircularProgressIndicator(progress = { 0.3f }, modifier = modifier.size(size), color = color, strokeWidth = 3.dp, trackColor = color.copy(alpha = 0.2f))
    } else {
        CircularProgressIndicator(modifier = modifier.size(size), color = color, strokeWidth = 3.dp, trackColor = color.copy(alpha = 0.2f))
    }
}

/** Placeholder block with a cheap alpha pulse (no shimmer gradients: they're expensive on low-end TV GPUs). */
@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: Shape = FtShapes.card) {
    val alpha = if (LocalInspectionMode.current) 0.7f else {
        val t = rememberInfiniteTransition(label = "skeleton")
        val a by t.animateFloat(0.45f, 0.85f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha")
        a
    }
    Box(modifier.graphicsLayer { this.alpha = alpha }.clip(shape).background(FtColors.SurfaceHighlight))
}

/** Centered message with an optional retry button (which takes focus so Select retries straight away). */
@Composable
fun MessageState(
    title: String,
    message: String? = null,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionModifier: Modifier = Modifier,
    isError: Boolean = false,
) {
    Column(modifier.padding(FtSpacing.xxl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        Text(title, style = TvType.title.copy(color = if (isError) FtColors.Error else FtColors.TextPrimary), textAlign = TextAlign.Center)
        if (message != null) Text(message, Modifier.widthIn(max = 520.dp), style = TvType.body, textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(FtSpacing.s))
            TvButton(actionLabel, onAction, actionModifier)
        }
    }
}

/** Backdrop art in the top right corner, fading into the background on the left and at the bottom. */
@Composable
fun Backdrop(url: String?, modifier: Modifier = Modifier, dim: Float = 0f) {
    Box(modifier) {
        // The art keeps its own shape in the top right corner and only fades where text sits on it.
        val art = Modifier.align(Alignment.TopEnd).fillMaxWidth(0.8f).aspectRatio(16f / 9f)
        Box(art) {
            FtImage(url, null, Modifier.fillMaxSize(), alignment = Alignment.TopEnd)
            Box(Modifier.fillMaxSize().background(ArtFadeStart))
            Box(Modifier.fillMaxSize().background(ArtFadeBottom))
        }
        if (dim > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
    }
}

private val Bg = FtColors.Background
private val ArtFadeStart = Brush.horizontalGradient(0f to Bg, 0.2f to Bg.copy(alpha = 0.9f), 0.45f to Bg.copy(alpha = 0.5f), 0.72f to Bg.copy(alpha = 0f))
private val ArtFadeBottom = Brush.verticalGradient(0.4f to Bg.copy(alpha = 0f), 0.75f to Bg.copy(alpha = 0.6f), 1f to Bg)

/** Thin progress bar with arbitrary colors/height (seek bar, job progress). */
@Composable
fun Bar(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp, color: Color = FtColors.Accent, track: Color = FtColors.ProgressTrack) {
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).clip(RoundedCornerShape(50)).background(color))
    }
}

/** Right-hand side panel over a dark scrim (Versions, Audio, Subtitles, Genres). */
@Composable
fun SidePanel(title: String, modifier: Modifier = Modifier, subtitle: String? = null, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize().background(TvColors.PanelScrim)) {
        Surface(
            modifier = Modifier.align(Alignment.CenterEnd).width(TvDims.sidePanelWidth).fillMaxSize(),
            colors = SurfaceDefaults.colors(containerColor = TvColors.Panel),
            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
        ) {
            Column(Modifier.fillMaxSize().padding(start = FtSpacing.xl, end = FtSpacing.xxl, top = FtSpacing.xxl)) {
                Text(title, style = TvType.headline)
                if (subtitle != null) Text(subtitle, Modifier.padding(top = FtSpacing.xs), style = TvType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(FtSpacing.l))
                Box(Modifier.fillMaxWidth().weight(1f), content = content)
            }
        }
    }
}

/** A focusable row in side panels and settings. Focus = coral fill. */
@Composable
fun PanelRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = FtSpacing.l, vertical = FtSpacing.m),
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = true,
        shape = ClickableSurfaceDefaults.shape(FtShapes.cardLarge),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (enabled) FtColors.TextPrimary else FtColors.TextTertiary,
            focusedContainerColor = if (enabled) TvColors.FocusFill else FtColors.SurfaceHighlight,
            focusedContentColor = if (enabled) TvColors.OnFocus else FtColors.TextSecondary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) { Box(Modifier.padding(contentPadding), content = content) }
}

/** Bottom-center toast for one-shot messages. */
@Composable
fun Toast(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(FtShapes.pill)
            .background(FtColors.SurfaceHighlight.copy(alpha = 0.96f))
            .padding(horizontal = FtSpacing.xl, vertical = FtSpacing.m),
    ) { Text(text, style = TvType.bodyStrong, maxLines = 2) }
}

/** Current content color for custom drawings inside focus-aware surfaces. */
@Composable
fun contentColor(): Color = LocalContentColor.current
