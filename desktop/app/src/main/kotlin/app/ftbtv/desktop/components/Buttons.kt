package app.ftbtv.desktop.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType

enum class FtButtonStyle { Primary, Secondary, Ghost }

private val ButtonShape = RoundedCornerShape(8.dp)
private val AccentHover = Color(0xFFFF8D7A)

/** Text button with an optional leading icon. Primary = coral (one per screen area), Secondary = translucent. */
@Composable
fun FtButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    style: FtButtonStyle = FtButtonStyle.Secondary,
    enabled: Boolean = true,
    compact: Boolean = false,
    tooltip: String? = null,
) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val bg by animateColorAsState(
        when (style) {
            FtButtonStyle.Primary -> if (hf.active) AccentHover else FtColors.Accent
            FtButtonStyle.Secondary -> Color.White.copy(alpha = if (hf.active) 0.22f else 0.12f)
            FtButtonStyle.Ghost -> Color.White.copy(alpha = if (hf.active) 0.10f else 0f)
        },
        tween(120),
    )
    val fg = if (style == FtButtonStyle.Primary) FtColors.OnAccent else FtColors.TextPrimary
    val scale by animateFloatAsState(if (hf.hovered && enabled && style == FtButtonStyle.Primary) 1.03f else 1f, tween(120))
    // Caller modifiers (align, testTag…) go on the outer wrapper; it's its own semantics node so a tag survives
    // inside clickable (merging) parents.
    FtTooltip(tooltip, modifier.semantics(mergeDescendants = true) {}) {
        Row(
            Modifier
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .height(if (compact) 36.dp else 44.dp)
                .clip(ButtonShape)
                .background(bg)
                .then(if (hf.focused) Modifier.border(2.dp, if (style == FtButtonStyle.Primary) Color.White else FtColors.Accent, ButtonShape) else Modifier)
                .ftClickable(source, enabled = enabled, onClick = onClick)
                .alpha(if (enabled) 1f else 0.45f)
                .padding(PaddingValues(start = if (icon != null) FtSpacing.m + 2.dp else FtSpacing.l + 4.dp, end = FtSpacing.l + 4.dp)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FtSpacing.s),
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(if (compact) 18.dp else 22.dp), tint = fg)
            Text(text, style = FtType.bodyStrong.copy(color = fg, fontWeight = FontWeight.SemiBold, fontSize = if (compact) 13.sp else 15.sp), maxLines = 1)
        }
    }
}

/** Round icon button with a hover tooltip ([label] is also the accessibility name). [active] tints it coral. */
@Composable
fun FtIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    size: Dp = 44.dp,
    enabled: Boolean = true,
    tooltip: String? = label,
    background: Color = Color.White.copy(alpha = 0.12f),
) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val bg by animateColorAsState(if (hf.active) Color.White.copy(alpha = 0.24f) else background, tween(120))
    // Caller modifiers (align, testTag…) go on the outer wrapper; it's its own semantics node so a tag survives
    // inside clickable (merging) parents.
    FtTooltip(tooltip, modifier.semantics(mergeDescendants = true) {}) {
        Box(
            Modifier.size(size).clip(CircleShape).background(bg)
                .focusRing(hf.focused, CircleShape)
                .semantics { contentDescription = label }
                .ftClickable(source, enabled = enabled, onClick = onClick)
                .alpha(if (enabled) 1f else 0.45f),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(size * 0.5f), tint = if (active) FtColors.Accent else FtColors.TextPrimary)
        }
    }
}

/** Filter/sort/tab chip. */
@Composable
fun FtChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = null,
    leadingIcon: ImageVector? = null,
) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val bg by animateColorAsState(
        when {
            selected -> FtColors.Accent
            hf.active -> FtColors.SurfaceHighlight
            else -> FtColors.SurfaceRaised
        },
        tween(120),
    )
    val fg = if (selected) FtColors.OnAccent else FtColors.TextPrimary
    Row(
        modifier.height(34.dp).clip(CircleShape).background(bg)
            .then(
                when {
                    hf.focused -> Modifier.border(2.dp, if (selected) Color.White else FtColors.Accent, CircleShape)
                    !selected -> Modifier.border(1.dp, FtColors.Outline, CircleShape)
                    else -> Modifier
                },
            )
            .ftClickable(source, role = androidx.compose.ui.semantics.Role.Tab, onClick = onClick)
            .padding(horizontal = FtSpacing.l),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.xs + 2.dp),
    ) {
        if (leadingIcon != null) Icon(leadingIcon, null, Modifier.size(16.dp), tint = fg)
        Text(text, style = FtType.label.copy(color = fg, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium), maxLines = 1)
        if (trailingIcon != null) Icon(trailingIcon, null, Modifier.size(18.dp), tint = fg)
    }
}

/** Inline text link ("See all"): secondary text, coral on hover/focus. */
@Composable
fun FtTextLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, trailingIcon: ImageVector? = FtIcons.ChevronRight) {
    val source: MutableInteractionSource = rememberSource()
    val hf = rememberHoverFocus(source)
    val color by animateColorAsState(if (hf.active) FtColors.Accent else FtColors.TextSecondary, tween(120))
    Row(
        modifier.clip(RoundedCornerShape(6.dp)).focusRing(hf.focused, RoundedCornerShape(6.dp))
            .ftClickable(source, onClick = onClick).padding(horizontal = FtSpacing.s, vertical = FtSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = FtType.label.copy(color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
        if (trailingIcon != null) Icon(trailingIcon, null, Modifier.size(18.dp), tint = color)
    }
}
