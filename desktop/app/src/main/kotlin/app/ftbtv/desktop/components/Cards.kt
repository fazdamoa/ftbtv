package app.ftbtv.desktop.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemKind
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

enum class CardStyle { Poster, Landscape }

/** An entry in a card's right-click / "⋮" menu. */
@Immutable
data class CardMenuItem(val label: String, val onClick: () -> Unit)

/** Card widths for the current content width: about 7 posters / 4 landscape cards across, clamped. */
@Immutable
data class CardSizes(val poster: Dp, val landscape: Dp) {
    fun of(style: CardStyle) = if (style == CardStyle.Poster) poster else landscape

    companion object {
        fun forWidth(width: Dp) = CardSizes(
            poster = (width / 7.2f).coerceIn(140.dp, 220.dp),
            landscape = (width / 4.3f).coerceIn(240.dp, 400.dp),
        )
    }
}

/** Title / second line for a card. Episodes read better as "Severance" / "S3 · E4 · Who Is Alive?". */
fun cardTexts(card: Card): Pair<String, String?> {
    val sub = card.subtitle
    if (card.kind == ItemKind.Episode && sub != null && " · " in sub) {
        val show = sub.substringAfterLast(" · ")
        val code = sub.substringBeforeLast(" · ")
        if (show.isNotBlank() && !show.startsWith("E")) return show to "$code · ${card.title}"
    }
    return card.title to (sub ?: card.year?.toString())
}

/**
 * Poster (2:3) or landscape (16:9) card. Hover/focus: lifts, scales and gets the coral outline; [playOverlay] adds a
 * play button on hover. [menu] items appear on right-click and behind a "⋮" button on hover. The caller sets the
 * width through [modifier] (rows: `width(sizes.poster)`, grids: `fillMaxWidth()`).
 */
@Composable
fun MediaCard(
    card: Card,
    style: CardStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    playOverlay: Boolean = false,
    menu: List<CardMenuItem> = emptyList(),
    showText: Boolean = true,
) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    var menuOpen by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (hf.active) 1.04f else 1f, tween(160))
    val elevation by animateDpAsState(if (hf.active) 18.dp else 3.dp, tween(160))
    val landscape = style == CardStyle.Landscape
    val (title, second) = cardTexts(card)
    val p = card.progress?.takeIf { !it.watched && it.percent > 0 }

    Column(
        modifier.testTag("card:${card.id}")
            .ftClickable(source, onClickLabel = card.title, onSecondaryClick = if (menu.isNotEmpty()) ({ menuOpen = true }) else null, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.s),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(if (landscape) FtDimens.LANDSCAPE_ASPECT else FtDimens.POSTER_ASPECT)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .shadow(elevation, FtShapes.card)
                .clip(FtShapes.card)
                .background(FtColors.SurfaceRaised),
        ) {
            val url = if (landscape) TmdbSize.resize(card.images.landscape(), TmdbSize.W780) else TmdbSize.resize(card.images.portrait(), TmdbSize.W500)
            if (url == null) {
                Text(card.title, Modifier.align(Alignment.Center).padding(FtSpacing.m), style = FtType.label.copy(color = FtColors.TextSecondary), maxLines = 3)
            }
            FtImage(url, card.title, Modifier.fillMaxSize(), alignment = if (landscape) Alignment.Center else Alignment.TopCenter)
            if (p != null) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(36.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))))
                ProgressLine(p.percent, Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 9.dp))
            }
            if (hf.active) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = if (playOverlay) 0.35f else 0.12f)))
            CardFlag(card, Modifier.align(Alignment.TopStart).padding(FtSpacing.s))
            if (card.progress?.watched == true && !hf.active) WatchedMark(Modifier.align(Alignment.TopEnd).padding(FtSpacing.s), size = 22.dp)
            if (playOverlay && hf.active) PlayCircle(Modifier.align(Alignment.Center))
            if (menu.isNotEmpty() && hf.active) {
                FtIconButton(
                    Icons.Default.MoreVert, "More options", { menuOpen = true },
                    Modifier.align(Alignment.TopEnd).padding(6.dp), size = 32.dp, background = Color.Black.copy(alpha = 0.55f),
                )
            }
            if (hf.active) Box(Modifier.matchParentSize().border(2.dp, FtColors.Accent, FtShapes.card))
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = FtColors.SurfaceHighlight) {
                menu.forEach { m ->
                    DropdownMenuItem(text = { Text(m.label, style = FtType.bodyStrong) }, onClick = { menuOpen = false; m.onClick() })
                }
            }
        }
        if (showText) {
            Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = FtType.bodyStrong.copy(fontSize = 14.sp, color = if (hf.active) FtColors.Accent else FtColors.TextPrimary),
                )
                val line = if (landscape && p != null) listOfNotNull(second, Format.remaining(p.positionMs, p.durationMs)).joinToString("  ·  ") else second
                if (line != null) Text(line, style = FtType.caption.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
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
    Box(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).background(bg).padding(horizontal = 7.dp, vertical = 2.dp)) {
        Text(text.uppercase(), style = FtType.caption.copy(color = fg, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 0.6.sp), maxLines = 1)
    }
}

/** The coral round play button used on hover overlays and the hero. */
@Composable
fun PlayCircle(modifier: Modifier = Modifier, size: Dp = 52.dp) {
    Box(modifier.size(size).shadow(10.dp, CircleShape).clip(CircleShape).background(FtColors.Accent), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.PlayArrow, "Play", Modifier.size(size * 0.58f), tint = FtColors.OnAccent)
    }
}

@Composable
fun CardSkeleton(style: CardStyle, modifier: Modifier = Modifier, showText: Boolean = true) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        Skeleton(Modifier.fillMaxWidth().aspectRatio(if (style == CardStyle.Landscape) FtDimens.LANDSCAPE_ASPECT else FtDimens.POSTER_ASPECT))
        if (showText) {
            Skeleton(Modifier.fillMaxWidth(0.8f).height(12.dp))
            Skeleton(Modifier.fillMaxWidth(0.45f).height(10.dp))
        }
    }
}
