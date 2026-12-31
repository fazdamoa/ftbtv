package app.ftbtv.desktop.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import app.ftbtv.core.model.Ratings
import app.ftbtv.core.ui.components.RatingBadges
import app.ftbtv.core.ui.components.RatingBadgesRow
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.desktop.shell.BackHandler

/** Page gutter (left/right padding of screen content). */
val Gutter: Dp = 40.dp

/** Content stops growing past this width on huge/maximised 4K windows and is centred. */
val MaxContentWidth: Dp = 2400.dp

/** Centres [content] and caps its width at [MaxContentWidth]. */
@Composable
fun ContentWidth(modifier: Modifier = Modifier, max: Dp = MaxContentWidth, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = max).fillMaxWidth(), content = content)
    }
}

/** Screen title row: big title, optional subtitle, trailing actions. */
@Composable
fun ScreenHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null, actions: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
            Text(title, style = FtType.display.copy(fontSize = 30.sp, fontWeight = FontWeight.Black), maxLines = 1, modifier = Modifier.testTag("screen.title"))
            if (subtitle != null) Text(subtitle, style = FtType.body.copy(fontSize = 14.sp), maxLines = 2)
        }
        actions()
    }
}

/** Darkens the left and bottom of a backdrop so text reads on top of it. */
private val LeftScrim = Brush.horizontalGradient(
    0f to FtColors.Background.copy(alpha = 0.96f),
    0.32f to FtColors.Background.copy(alpha = 0.78f),
    0.62f to FtColors.Background.copy(alpha = 0.18f),
    1f to Color.Transparent,
)
private val BottomScrim = Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 0.82f to FtColors.Background.copy(alpha = 0.7f), 1f to FtColors.Background)
private val TopScrim = Brush.verticalGradient(0f to FtColors.Background.copy(alpha = 0.5f), 0.18f to Color.Transparent)

/** Full-bleed backdrop image with left/bottom scrims. */
@Composable
fun Backdrop(url: String?, modifier: Modifier = Modifier, topScrim: Boolean = false) {
    Box(modifier.background(FtColors.Background)) {
        if (url != null) {
            AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        }
        Box(Modifier.matchParentSize().background(LeftScrim))
        Box(Modifier.matchParentSize().background(BottomScrim))
        if (topScrim) Box(Modifier.matchParentSize().background(TopScrim))
    }
}

/** The desktop ratings row (RT critics/audience, IMDb, Metacritic; TMDB as a fallback). */
@Composable
fun RatingsRow(ratings: Ratings?, fallbackTmdb: Double?, modifier: Modifier = Modifier, height: Dp = 20.dp) {
    RatingBadgesRow(
        RatingBadges.of(ratings, fallbackTmdb), modifier.testTag("ratings"),
        height = height,
        textStyle = FtType.bodyStrong.copy(fontSize = (height.value * 0.72f).sp, fontWeight = FontWeight.SemiBold),
        spacing = FtSpacing.l,
    )
}

/**
 * Right-hand side panel over a dimmed screen (Sources, reviews, genre picker…). Clicking the scrim, the close button,
 * Esc/Backspace or the mouse back button closes it.
 */
@Composable
fun SidePanel(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    width: Dp = 480.dp,
    tag: String = "panel",
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onClose)
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    Box(modifier.fillMaxSize()) {
        AnimatedVisibility(shown, enter = fadeIn(tween(180)), exit = fadeOut(tween(120))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).pointerInput(Unit) { detectTapGestures { onClose() } })
        }
        AnimatedVisibility(
            shown, Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(tween(220)) { it / 3 } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(150)) { it / 3 } + fadeOut(tween(150)),
        ) {
            Column(
                Modifier.width(width).fillMaxHeight().shadow(24.dp).background(FtColors.Surface)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .testTag(tag)
                    .padding(start = FtSpacing.xl, end = FtSpacing.l, top = FtSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(FtSpacing.l),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f).padding(end = FtSpacing.m), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
                        Text(title, style = FtType.headline)
                        if (subtitle != null) Text(subtitle, style = FtType.body)
                    }
                    FtIconButton(Icons.Default.Close, "Close", onClose, size = 38.dp, tooltip = "Close (Esc)")
                }
                content()
            }
        }
    }
}
