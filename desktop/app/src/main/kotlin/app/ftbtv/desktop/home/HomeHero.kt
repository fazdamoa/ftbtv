package app.ftbtv.desktop.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ProgressLine
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.desktop.components.runtimeLabel
import app.ftbtv.desktop.components.Backdrop
import app.ftbtv.desktop.components.Badge
import app.ftbtv.desktop.components.ContentWidth
import app.ftbtv.desktop.components.FtButton
import app.ftbtv.desktop.components.FtButtonStyle
import app.ftbtv.desktop.components.Gutter
import app.ftbtv.desktop.components.RatingsRow
import app.ftbtv.desktop.components.ftClickable
import app.ftbtv.desktop.components.rememberSource
import kotlinx.coroutines.delay

/** How long each featured title stays up (rotation pauses while the pointer is over the banner). */
const val HERO_ROTATE_MS = 9_000L

/** "Resume" when the title has a resume point, else "Play". */
fun heroPlayLabel(card: Card): String {
    val p = card.progress
    return if (p != null && !p.watched && p.positionMs > 0) "Resume" else "Play"
}

/** The featured banner: backdrop, logo (or title), meta, ratings, overview, Play/Resume + More info, page dots. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeHero(
    hero: List<Card>,
    height: Dp,
    details: Map<String, ItemDetail>,
    onNeedDetail: (String) -> Unit,
    onPlay: (Card) -> Unit,
    onOpen: (Card) -> Unit,
    initialIndex: Int = 0,
) {
    var index by rememberSaveable(hero.size) { mutableIntStateOf(initialIndex.coerceIn(0, (hero.size - 1).coerceAtLeast(0))) }
    var paused by remember { mutableStateOf(false) }
    val card = hero[index.coerceIn(0, hero.lastIndex)]
    LaunchedEffect(card.id) { onNeedDetail(card.id) }
    LaunchedEffect(index, paused, hero.size) {
        if (!paused && hero.size > 1) {
            delay(HERO_ROTATE_MS)
            index = (index + 1) % hero.size
        }
    }
    Box(
        Modifier.fillMaxWidth().height(height).testTag("home.hero")
            .onPointerEvent(PointerEventType.Enter) { paused = true }
            .onPointerEvent(PointerEventType.Exit) { paused = false },
    ) {
        Crossfade(card, animationSpec = tween(500)) { c ->
            Backdrop(TmdbSize.resize(c.images.backdrop ?: c.images.still ?: c.images.poster, TmdbSize.W1280), Modifier.fillMaxSize(), topScrim = true)
        }
        ContentWidth(Modifier.align(Alignment.BottomStart)) {
            HeroInfo(card, details[card.id], onPlay = { onPlay(card) }, onInfo = { onOpen(card) }, Modifier.padding(start = Gutter, end = Gutter, bottom = 44.dp))
            if (hero.size > 1) {
                Row(
                    Modifier.align(Alignment.BottomEnd).padding(end = Gutter, bottom = 52.dp),
                    horizontalArrangement = Arrangement.spacedBy(FtSpacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    hero.indices.forEach { i -> HeroDot(i == index) { index = i } }
                }
            }
        }
    }
}

@Composable
private fun HeroInfo(card: Card, detail: ItemDetail?, onPlay: () -> Unit, onInfo: () -> Unit, modifier: Modifier) {
    Column(modifier.widthIn(max = 640.dp).animateContentSize(tween(200)), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        val logo = card.images.logo ?: detail?.images?.logo
        if (logo != null) {
            AsyncImage(
                TmdbSize.resize(logo, TmdbSize.W500), card.title,
                contentScale = ContentScale.Fit, alignment = Alignment.BottomStart,
                modifier = Modifier.size(width = 440.dp, height = 132.dp),
            )
        } else {
            Text(card.title, style = FtType.heroTitle.copy(fontSize = 48.sp, lineHeight = 52.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
            val meta = listOfNotNull(
                when (card.kind) { ItemKind.Movie -> "Movie"; ItemKind.Show -> "Series"; ItemKind.Episode -> "Episode"; else -> null },
                card.year?.toString(),
                runtimeLabel(detail?.runtimeMin),
                detail?.seasons?.count { it.number > 0 }?.takeIf { it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" },
            ).joinToString("  ·  ")
            Text(meta, style = FtType.bodyStrong.copy(fontSize = 15.sp, color = FtColors.TextPrimary.copy(alpha = 0.9f)))
            detail?.contentRating?.takeIf { it.isNotBlank() }?.let { Badge(it, color = FtColors.TextPrimary) }
            if (card.inLibrary) Badge("IN LIBRARY", color = FtColors.Teal)
        }
        RatingsRow(detail?.ratings, detail?.rating ?: card.rating)
        detail?.genres?.takeIf { it.isNotEmpty() }?.let {
            Text(it.take(4).joinToString("  ·  "), style = FtType.label.copy(fontSize = 13.sp, color = FtColors.TextSecondary))
        }
        card.overview?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = FtType.body.copy(fontSize = 15.sp, lineHeight = 22.sp, color = FtColors.TextPrimary.copy(alpha = 0.82f)), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        val p = card.progress?.takeIf { !it.watched && it.positionMs > 0 }
        if (p != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                ProgressLine(p.percent, Modifier.width(200.dp))
                Format.remaining(p.positionMs, p.durationMs)?.let { Text(it, style = FtType.label.copy(color = FtColors.TextSecondary)) }
            }
        }
        Spacer(Modifier.height(FtSpacing.xxs))
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            FtButton(heroPlayLabel(card), onPlay, Modifier.testTag("hero.play"), icon = Icons.Default.PlayArrow, style = FtButtonStyle.Primary)
            FtButton("More info", onInfo, Modifier.testTag("hero.info"), icon = Icons.Default.Info)
        }
    }
}

@Composable
private fun HeroDot(selected: Boolean, onClick: () -> Unit) {
    val source = rememberSource()
    Box(
        Modifier.padding(vertical = 6.dp).ftClickable(source, onClickLabel = "Show featured title", onClick = onClick)
            .width(if (selected) 26.dp else 8.dp).height(8.dp).clip(CircleShape)
            .background(if (selected) FtColors.Accent else FtColors.TextPrimary.copy(alpha = 0.35f)),
    )
}
