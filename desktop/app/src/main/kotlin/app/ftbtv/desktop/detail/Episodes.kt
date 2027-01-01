package app.ftbtv.desktop.detail

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.Episode
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.SeasonSummary
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ProgressLine
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtDimens
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.DetailUiState
import app.ftbtv.desktop.components.runtimeLabel
import app.ftbtv.desktop.components.Badge
import app.ftbtv.desktop.components.ContentWidth
import app.ftbtv.desktop.components.FtButton
import app.ftbtv.desktop.components.FtButtonStyle
import app.ftbtv.desktop.components.FtChip
import app.ftbtv.desktop.components.FtIconButton
import app.ftbtv.desktop.components.FtIcons
import app.ftbtv.desktop.components.Gutter
import app.ftbtv.desktop.components.MessageState
import app.ftbtv.desktop.components.PlayCircle
import app.ftbtv.desktop.components.SectionHeader
import app.ftbtv.desktop.components.Skeleton
import app.ftbtv.desktop.components.WatchedMark
import app.ftbtv.desktop.components.focusRing
import app.ftbtv.desktop.components.ftClickable
import app.ftbtv.desktop.components.rememberHoverFocus
import app.ftbtv.desktop.components.rememberSource

/** Episode list rows never get wider than this (long overviews stay readable on wide windows). */
private val EpisodeListMax = 1320.dp

fun seasonLabel(number: Int) = if (number == 0) "Specials" else "Season $number"

/** Seasons tabs + the selected season's episode list (one LazyColumn item: spacing stays tight). */
internal fun LazyListScope.episodesSection(state: DetailUiState, item: ItemDetail, actions: DetailActions) {
    val seasons = item.seasons.orEmpty().sortedWith(compareBy { if (it.number == 0) Int.MAX_VALUE else it.number })
    item("episodes") {
        ContentWidth {
            Column(Modifier.padding(horizontal = Gutter).testTag("detail.episodes"), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                SeasonBar(seasons, state.selectedSeason, item.id, actions)
                val season = state.currentSeason
                // Rows pad themselves (hover background); pull them left so the stills line up with the gutter.
                Column(Modifier.offset(x = -FtSpacing.m).widthIn(max = EpisodeListMax + FtSpacing.m * 2), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
                    when {
                        season == null || (season.loading && season.episodes.isEmpty()) -> repeat(3) { EpisodeSkeleton() }
                        season.error != null && season.episodes.isEmpty() -> MessageState(
                            "Couldn't load episodes", season.error, actionLabel = "Try again",
                            onAction = { state.selectedSeason?.let(actions.onSelectSeason) }, isError = true,
                        )
                        season.episodes.isEmpty() -> Text("No episodes yet.", style = FtType.body, modifier = Modifier.padding(FtSpacing.m))
                        else -> season.episodes.forEach { ep ->
                            EpisodeRow(
                                ep,
                                isNext = state.playAction?.itemId == ep.id,
                                onPlay = { actions.onPlay(ep.id, null) },
                                onVersions = { actions.onEpisodeSources(ep.id) },
                                onToggleWatched = { actions.onSetWatched(ep.id, ep.progress?.watched != true) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeasonBar(seasons: List<SeasonSummary>, selected: Int?, showId: String, actions: DetailActions) {
    Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        val rating = seasons.firstOrNull { it.number == selected }?.let { s -> Format.tmdbRating(s.rating)?.let { "${seasonLabel(s.number)}  ·  $it" } }
        SectionHeader("Episodes", Modifier.widthIn(max = EpisodeListMax)) {
            val current = seasons.firstOrNull { it.number == selected }
            if (current != null && current.episodeCount > 0) {
                val all = current.watchedCount >= current.episodeCount
                FtButton(
                    if (all) "Mark ${seasonLabel(current.number).lowercase()} unwatched" else "Mark ${seasonLabel(current.number).lowercase()} watched",
                    { actions.onSetWatched(ItemIds.season(showId, current.number), !all) },
                    Modifier.testTag("season.watched"),
                    icon = if (all) Icons.Default.CheckCircle else FtIcons.CheckCircleOutline,
                    style = FtButtonStyle.Ghost, compact = true,
                )
            }
        }
        if (rating != null) Text(rating, Modifier.testTag("season.rating"), style = FtType.caption.copy(fontSize = 13.sp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            seasons.forEach { s ->
                val watchedAll = s.episodeCount > 0 && s.watchedCount >= s.episodeCount
                FtChip(
                    seasonLabel(s.number), s.number == selected, { actions.onSelectSeason(s.number) },
                    Modifier.testTag("season:${s.number}"), leadingIcon = if (watchedAll) Icons.Default.Check else null,
                )
            }
        }
    }
}

@Composable
private fun EpisodeRow(ep: Episode, isNext: Boolean, onPlay: () -> Unit, onVersions: () -> Unit, onToggleWatched: () -> Unit) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val shape = RoundedCornerShape(12.dp)
    val bg by animateColorAsState(if (hf.active) FtColors.SurfaceRaised else Color.Transparent)
    val watched = ep.progress?.watched == true
    val p = ep.progress?.takeIf { !it.watched && it.percent > 0 }
    Row(
        Modifier.fillMaxWidth().testTag("episode:${ep.id}").clip(shape).background(bg).focusRing(hf.focused, shape)
            .ftClickable(source, enabled = ep.aired, onClickLabel = "Play episode ${ep.number}", onClick = onPlay)
            .padding(FtSpacing.m),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.l + 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(232.dp).aspectRatio(FtDimens.LANDSCAPE_ASPECT).clip(FtShapes.card).background(FtColors.SurfaceRaised).alpha(if (ep.aired) 1f else 0.5f)) {
            FtImage(TmdbSize.resize(ep.images.still, TmdbSize.W500), ep.title, Modifier.fillMaxSize())
            if (p != null) ProgressLine(p.percent, Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 8.dp))
            if (watched) WatchedMark(Modifier.align(Alignment.TopEnd).padding(FtSpacing.s), size = 22.dp)
            if (hf.active && ep.aired) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.35f)))
                PlayCircle(Modifier.align(Alignment.Center), size = 44.dp)
            }
            if (isNext && ep.aired) Badge("UP NEXT", Modifier.align(Alignment.TopStart).padding(FtSpacing.s), color = FtColors.Accent, filled = true)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs + 1.dp)) {
            Text(
                "${ep.number}. ${ep.title}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = FtType.bodyStrong.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (hf.active && ep.aired) FtColors.Accent else FtColors.TextPrimary),
            )
            val meta = listOfNotNull(
                runtimeLabel(ep.runtimeMin),
                Format.date(ep.airDate)?.let { if (ep.aired) it else "Airs $it" } ?: if (!ep.aired) "Upcoming" else null,
                p?.let { Format.remaining(it.positionMs, it.durationMs) },
                Format.tmdbRating(ep.rating),
            ).joinToString("  ·  ")
            if (meta.isNotEmpty()) Text(meta, style = FtType.caption.copy(fontSize = 12.5.sp, color = if (ep.aired) FtColors.TextSecondary else FtColors.Warning))
            ep.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = FtType.body.copy(fontSize = 14.sp, lineHeight = 20.sp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (ep.aired) {
            FtIconButton(
                FtIcons.Layers, "Versions", onVersions, Modifier.testTag("episode.versions:${ep.id}"), size = 40.dp, background = Color.Transparent,
            )
            FtIconButton(
                if (watched) Icons.Default.CheckCircle else FtIcons.CheckCircleOutline,
                if (watched) "Mark as unwatched" else "Mark as watched",
                onToggleWatched, Modifier.testTag("episode.watched:${ep.id}"), active = watched, size = 40.dp,
                background = Color.Transparent,
            )
        } else {
            Spacer(Modifier.width(40.dp))
        }
    }
}

@Composable
private fun EpisodeSkeleton() {
    Row(Modifier.fillMaxWidth().padding(FtSpacing.m), horizontalArrangement = Arrangement.spacedBy(FtSpacing.l + 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Skeleton(Modifier.width(232.dp).aspectRatio(FtDimens.LANDSCAPE_ASPECT))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            Skeleton(Modifier.fillMaxWidth(0.4f).height(16.dp))
            Skeleton(Modifier.fillMaxWidth(0.2f).height(12.dp))
            Skeleton(Modifier.fillMaxWidth(0.85f).height(40.dp))
        }
    }
}
