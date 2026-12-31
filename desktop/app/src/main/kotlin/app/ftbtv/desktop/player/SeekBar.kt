package app.ftbtv.desktop.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtType
import kotlin.math.roundToInt

/**
 * Seek bar: played (accent) and buffered (light) ranges on a translucent track, a knob while hovered/dragged, and a
 * time tooltip following the mouse. Click or drag seeks on release ([onSeek]); while dragging the knob follows the
 * pointer without seeking. [hoverPreview] pins the tooltip (screenshots).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    hoverPreview: Float? = null,
) {
    var width by remember { mutableStateOf(0) }
    var hoverX by remember { mutableStateOf<Float?>(null) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val currentDuration by rememberUpdatedState(durationMs)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val density = LocalDensity.current

    fun fractionAt(x: Float) = if (width <= 0) 0f else (x / width).coerceIn(0f, 1f)
    fun msAt(f: Float) = (f * currentDuration).toLong()

    val played = dragFraction ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val buffered = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val hoverFraction = dragFraction ?: hoverX?.let(::fractionAt) ?: hoverPreview
    val active = hoverX != null || dragFraction != null || hoverPreview != null

    Box(
        modifier
            .fillMaxWidth()
            .height(28.dp)
            .onSizeChanged { width = it.width }
            .pointerHoverIcon(PointerIcon.Hand)
            .onPointerEvent(PointerEventType.Move) { hoverX = it.changes.first().position.x }
            .onPointerEvent(PointerEventType.Exit) { hoverX = null }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { o -> if (currentDuration > 0) currentOnSeek(msAt(fractionAt(o.x))) })
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o -> dragFraction = fractionAt(o.x) },
                    onDrag = { change, _ -> dragFraction = fractionAt(change.position.x); hoverX = change.position.x },
                    onDragEnd = { dragFraction?.let { if (currentDuration > 0) currentOnSeek(msAt(it)) }; dragFraction = null },
                    onDragCancel = { dragFraction = null },
                )
            }
            .testTag(PlayerTags.SEEK_BAR)
            .semantics {
                contentDescription = "Seek"
                progressBarRangeInfo = ProgressBarRangeInfo(played, 0f..1f)
                setProgress { f -> if (currentDuration > 0) currentOnSeek(msAt(f.coerceIn(0f, 1f))); true }
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val h = if (active) 6.dp.toPx() else 4.dp.toPx()
            val y = (size.height - h) / 2
            val r = CornerRadius(h / 2, h / 2)
            drawRoundRect(Color(0x40FFFFFF), Offset(0f, y), Size(size.width, h), r)
            drawRoundRect(Color(0x80FFFFFF), Offset(0f, y), Size(size.width * maxOf(buffered, played), h), r)
            drawRoundRect(FtColors.Accent, Offset(0f, y), Size(size.width * played, h), r)
            if (active) drawCircle(FtColors.Accent, radius = 7.dp.toPx(), center = Offset(size.width * played, size.height / 2))
        }
        if (hoverFraction != null && durationMs > 0 && width > 0) {
            val label = Format.clock(msAt(hoverFraction))
            val tooltipWidthPx = with(density) { 64.dp.toPx() }
            val x = (hoverFraction * width - tooltipWidthPx / 2).coerceIn(0f, (width - tooltipWidthPx).coerceAtLeast(0f))
            Box(
                Modifier
                    .offset { IntOffset(x.roundToInt(), with(density) { (-30).dp.roundToPx() }) }
                    .width(64.dp)
                    .background(Color(0xE6000000), FtShapes.chip)
                    .padding(vertical = 3.dp)
                    .testTag(PlayerTags.SEEK_TOOLTIP),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = FtType.label.copy(color = Color.White)) }
        }
    }
}

/** A slim horizontal slider (volume): white fill on a translucent track, knob on hover/drag; click or drag. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun VolumeSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    var width by remember { mutableStateOf(0) }
    var hovered by remember { mutableStateOf(false) }
    val currentOnChange by rememberUpdatedState(onChange)
    fun at(x: Float) = if (width <= 0) 0f else (x / width).coerceIn(0f, 1f)
    Box(
        modifier
            .height(28.dp)
            .onSizeChanged { width = it.width }
            .pointerHoverIcon(PointerIcon.Hand)
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            .pointerInput(Unit) { detectTapGestures(onTap = { o -> currentOnChange(at(o.x)) }) }
            .pointerInput(Unit) { detectDragGestures { change, _ -> currentOnChange(at(change.position.x)) } }
            .semantics {
                contentDescription = "Volume"
                progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                setProgress { v -> currentOnChange(v.coerceIn(0f, 1f)); true }
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val h = 4.dp.toPx()
            val y = (size.height - h) / 2
            val r = CornerRadius(h / 2, h / 2)
            val v = value.coerceIn(0f, 1f)
            drawRoundRect(Color(0x55FFFFFF), Offset(0f, y), Size(size.width, h), r)
            drawRoundRect(Color.White, Offset(0f, y), Size(size.width * v, h), r)
            drawCircle(Color.White, radius = (if (hovered) 7.dp else 6.dp).toPx(), center = Offset((size.width * v).coerceIn(6.dp.toPx(), size.width - 6.dp.toPx()), size.height / 2))
        }
    }
}
