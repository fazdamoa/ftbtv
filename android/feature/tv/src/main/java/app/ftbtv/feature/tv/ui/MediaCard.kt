package app.ftbtv.feature.tv.ui

import app.ftbtv.core.ui.components.Format
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.ftbtv.core.model.Card
import app.ftbtv.feature.tv.home.showName
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.ProgressLine
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.components.landscape
import app.ftbtv.core.ui.components.portrait
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtDimens
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing

enum class CardStyle { Poster, Landscape }

/** Card focus treatment shared by every card: slight scale-up + pink border. */
@Composable
fun FocusCard(onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(FtShapes.card),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = FtColors.SurfaceRaised,
            focusedContainerColor = FtColors.SurfaceRaised,
            pressedContainerColor = FtColors.SurfaceRaised,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(FtDimens.focusBorder + 1.dp, TvColors.FocusFill), inset = 0.dp, shape = FtShapes.card),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
    ) { content() }
}

/**
 * Poster (2:3) or landscape (16:9) media card. Images are requested at a TMDB size that matches the card
 * (w300 posters / w500 landscape) so a 2 GB Chromecast doesn't decode 1280-px bitmaps for thumbnails.
 * [showTitle] prints the title under a poster (grids); landscape cards always carry their text on the image.
 */
@Composable
fun MediaCard(
    card: Card,
    style: CardStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = if (style == CardStyle.Poster) FtDimens.tvPosterWidth else FtDimens.tvLandscapeWidth,
    showTitle: Boolean = false,
    /** Applied to the focusable surface itself (focusRequester, onFocusChanged, restorableFocus). */
    focusModifier: Modifier = Modifier,
    /** Hold OK: card options (Home's Continue watching / Next up). */
    onLongClick: (() -> Unit)? = null,
    /** Line under a grid poster's title. */
    caption: String? = card.year?.toString(),
) {
    Column(modifier.width(width), verticalArrangement = Arrangement.spacedBy(FtSpacing.s + FtSpacing.xxs)) {
        FocusCard(onClick, onLongClick = onLongClick, modifier = focusModifier.fillMaxWidth().aspectRatio(if (style == CardStyle.Poster) FtDimens.POSTER_ASPECT else FtDimens.LANDSCAPE_ASPECT)) {
            Box(Modifier.fillMaxSize()) {
                val url = if (style == CardStyle.Poster) TmdbSize.resize(card.images.portrait(), TmdbSize.W300)
                else TmdbSize.resize(card.images.landscape(), TmdbSize.W500)
                FtImage(url, card.title, Modifier.fillMaxSize())
                val progress = card.progress
                if (url == null) {
                    Box(Modifier.fillMaxSize().background(FtColors.ScrimBottom))
                    Column(Modifier.align(Alignment.BottomStart).padding(start = FtSpacing.m, end = FtSpacing.m, bottom = if (progress != null && !progress.watched && progress.percent > 0) FtSpacing.l + FtSpacing.xs else FtSpacing.m)) {
                        Text(card.title, style = TvType.bodyStrong, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        card.subtitle?.let { Text(it, style = TvType.caption.copy(color = TvColors.TextBody), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
                CardFlag(card, Modifier.align(Alignment.TopStart).padding(FtSpacing.s))
                if (progress != null && progress.watched) {
                    WatchedMark(Modifier.align(Alignment.TopEnd).padding(FtSpacing.s))
                } else if (progress != null && progress.percent > 0) {
                    ProgressLine(progress.percent, Modifier.align(Alignment.BottomCenter).padding(horizontal = FtSpacing.m, vertical = FtSpacing.s + FtSpacing.xxs))
                }
            }
        }
        if (style == CardStyle.Landscape) {
            // Show first ("Severance", then "S2 · E4 · Woe's Hollow"): that's what people look for.
            val name = showName(card)
            val line = if (name == card.title) card.subtitle else listOfNotNull(card.subtitle?.removeSuffix(" · $name"), card.title).joinToString(" · ")
            Column(Modifier.padding(horizontal = FtSpacing.xxs)) {
                Text(name, style = TvType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(line.orEmpty(), style = TvType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (showTitle && style == CardStyle.Poster) {
            Column(Modifier.padding(horizontal = FtSpacing.xxs)) {
                Text(card.title, style = TvType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                caption?.let { Text(it, style = TvType.caption.copy(color = FtColors.TextTertiary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

/**
 * Corner flag on a card: "NEW" (Next up: aired this week, not watched yet) in the accent colour, or the air day of a
 * Coming soon episode ("TOMORROW", "FRIDAY", "SAT 10 JAN").
 */
@Composable
fun CardFlag(card: Card, modifier: Modifier = Modifier) {
    val upcoming = card.airDate?.takeIf { it > java.time.LocalDate.now().toString() }
    val (text, bg, fg) = when {
        upcoming != null -> Triple(Format.airDay(upcoming) ?: return, Color(0xD90A0A0F), FtColors.TextPrimary)
        card.isNew && card.progress?.watched != true -> Triple("New", FtColors.Accent, FtColors.OnAccent)
        else -> return
    }
    Box(modifier.clip(RoundedCornerShape(4.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text.uppercase(), style = TvType.badge.copy(color = fg), maxLines = 1)
    }
}

/** Pink check in a dark circle: "watched". */
@Composable
fun WatchedMark(modifier: Modifier = Modifier) {
    Box(modifier.size(22.dp).clip(CircleShape).background(Color(0xCC0A0A0F)), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Check, contentDescription = "Watched", tint = FtColors.Accent, modifier = Modifier.size(15.dp))
    }
}

/** Placeholder with the card's footprint. */
@Composable
fun CardSkeleton(style: CardStyle, modifier: Modifier = Modifier, width: Dp = if (style == CardStyle.Poster) FtDimens.tvPosterWidth else FtDimens.tvLandscapeWidth) {
    Skeleton(modifier.width(width).aspectRatio(if (style == CardStyle.Poster) FtDimens.POSTER_ASPECT else FtDimens.LANDSCAPE_ASPECT))
}
