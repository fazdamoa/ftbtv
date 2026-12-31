package app.ftbtv.desktop.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import kotlinx.coroutines.delay

/** Pulsing placeholder block for loading states. */
@Composable
fun Skeleton(modifier: Modifier, shape: Shape = FtShapes.card) {
    val t = rememberInfiniteTransition()
    val a by t.animateFloat(0.55f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse))
    Box(modifier.clip(shape).background(FtColors.SurfaceRaised.copy(alpha = a)))
}

@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 36.dp) {
    CircularProgressIndicator(modifier.size(size), color = FtColors.Accent, strokeWidth = 3.dp, trackColor = Color.Transparent)
}

/** Centered empty/error state: icon, title, message and an optional action. */
@Composable
fun MessageState(
    title: String,
    message: String?,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector? = null,
    isError: Boolean = false,
) {
    Column(
        modifier.widthIn(max = 480.dp).padding(FtSpacing.xl).testTag(if (isError) "state.error" else "state.message"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
    ) {
        val i = icon ?: if (isError) FtIcons.ErrorOutline else null
        if (i != null) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(FtColors.SurfaceRaised), contentAlignment = Alignment.Center) {
                Icon(i, null, Modifier.size(32.dp), tint = if (isError) FtColors.Error else FtColors.TextSecondary)
            }
        }
        Text(title, style = FtType.headline, textAlign = TextAlign.Center)
        if (message != null) Text(message, style = FtType.body.copy(fontSize = 15.sp, lineHeight = 22.sp), textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(FtSpacing.xs))
            FtButton(actionLabel, onAction, style = FtButtonStyle.Primary, icon = if (isError) androidx.compose.material.icons.Icons.Default.Refresh else null)
        }
    }
}

/** Small uppercase badge ("IN LIBRARY", "4K", "UP NEXT"). [filled] = solid colour with dark text. */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, color: Color = FtColors.TextSecondary, filled: Boolean = false) {
    Box(
        modifier.clip(FtShapes.chip)
            .then(if (filled) Modifier.background(color) else Modifier.border(1.dp, color.copy(alpha = 0.7f), FtShapes.chip).background(Color.Black.copy(alpha = 0.25f)))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, style = FtType.badge.copy(color = if (filled) FtColors.OnAccent else color, fontSize = 10.5.sp))
    }
}

/** The "watched" tick shown on posters/stills. */
@Composable
fun WatchedMark(modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Box(modifier.size(size).shadow(4.dp, CircleShape).clip(CircleShape).background(FtColors.Accent), contentAlignment = Alignment.Center) {
        Icon(androidx.compose.material.icons.Icons.Default.Check, "Watched", Modifier.size(size * 0.7f), tint = FtColors.OnAccent)
    }
}

/** Bottom-center toast; calls [onShown] after 3 s. Put it in a Box with `Modifier.align(BottomCenter)`. */
@Composable
fun Toast(message: String, onShown: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(message) { delay(3_000); onShown() }
    Row(
        modifier.padding(bottom = FtSpacing.xxl).shadow(12.dp, CircleShape).clip(CircleShape).background(FtColors.SurfaceHighlight)
            .border(1.dp, FtColors.Outline, CircleShape).padding(horizontal = FtSpacing.xl, vertical = FtSpacing.m).testTag("toast"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, style = FtType.bodyStrong.copy(fontWeight = FontWeight.Medium))
    }
}
