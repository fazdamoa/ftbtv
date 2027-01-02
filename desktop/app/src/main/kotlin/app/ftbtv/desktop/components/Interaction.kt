package app.ftbtv.desktop.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType

/** Keys that activate the focused control (desktop convention: Enter and Space). */
private val ActivateKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar)

/**
 * The desktop click behaviour every interactive element uses: hand cursor, Tab-focusable, Enter/Space activate (on
 * key-up, consumed so nothing fires twice), optional right-click. No ripple: callers draw hover/focus states from
 * [interactionSource] (see [rememberHoverFocus]).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.ftClickable(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClickLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val click by rememberUpdatedState(onClick)
    val secondary by rememberUpdatedState(onSecondaryClick)
    return this
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .then(
            if (onSecondaryClick != null) {
                Modifier.onPointerEvent(PointerEventType.Press) { e -> if (e.button == PointerButton.Secondary) secondary?.invoke() }
            } else Modifier,
        )
        .onPreviewKeyEvent { e ->
            if (enabled && e.key in ActivateKeys && !e.isAltPressed && !e.isCtrlPressed) {
                if (e.type == KeyEventType.KeyUp) click()
                true
            } else false
        }
        .clickable(interactionSource = interactionSource, indication = null, enabled = enabled, role = role, onClickLabel = onClickLabel) { click() }
}

/** Hover and keyboard-focus state of a control. */
class HoverFocus(val hovered: Boolean, val focused: Boolean) {
    val active: Boolean get() = hovered || focused
}

@Composable
fun rememberHoverFocus(source: MutableInteractionSource): HoverFocus {
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    return HoverFocus(hovered, focused)
}

/** The coral keyboard-focus ring (Tab navigation). */
fun Modifier.focusRing(focused: Boolean, shape: Shape, width: androidx.compose.ui.unit.Dp = 2.dp): Modifier =
    if (focused) border(width, FtColors.Accent, shape) else this

/** A short text tooltip on hover (desktop convention for icon buttons). Null [text] = no tooltip. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FtTooltip(text: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (text == null) {
        Box(modifier) { content() }
        return
    }
    TooltipArea(
        tooltip = {
            Box(
                Modifier.widthIn(max = 320.dp).shadow(8.dp, FtShapes.chip).background(FtColors.SurfaceHighlight, FtShapes.chip)
                    .border(1.dp, FtColors.Outline, FtShapes.chip).padding(horizontal = FtSpacing.m, vertical = FtSpacing.s - 2.dp),
            ) { Text(text, style = FtType.label) }
        },
        modifier = modifier,
        delayMillis = 450,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 20.dp)),
        content = content,
    )
}

@Composable
fun rememberSource(): MutableInteractionSource = remember { MutableInteractionSource() }
