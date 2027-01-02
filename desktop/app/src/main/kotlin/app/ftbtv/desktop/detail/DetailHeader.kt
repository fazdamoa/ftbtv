package app.ftbtv.desktop.detail

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ProgressLine
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.DetailUiState
import app.ftbtv.desktop.components.runtimeLabel
import app.ftbtv.desktop.components.Badge
import app.ftbtv.desktop.components.FtButton
import app.ftbtv.desktop.components.FtButtonStyle
import app.ftbtv.desktop.components.FtIconButton
import app.ftbtv.desktop.components.FtIcons
import app.ftbtv.desktop.components.RatingsRow
import app.ftbtv.desktop.components.ftClickable
import app.ftbtv.desktop.components.jobStatusText

/** Whether Detail offers "Request" (download it to the library): not in the library, nothing requested yet, not a show. */
fun canRequest(state: DetailUiState): Boolean {
    val item = state.item ?: return false
    return !item.inLibrary && state.requestJob == null && item.kind != ItemKind.Show && state.airs == null
}

/** Title block over the backdrop: logo/title, meta, ratings, genres, overview, request status, progress, actions. */
@Composable
internal fun DetailHeader(state: DetailUiState, item: ItemDetail, actions: DetailActions, best: SourceInfo?, modifier: Modifier, minHeight: Dp) {
    Column(
        modifier.heightIn(min = minHeight).padding(top = 80.dp),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.m, Alignment.Bottom),
    ) {
        if (item.kind == ItemKind.Episode) {
            val code = Format.episodeCode(item.seasonNumber, item.episodeNumber)
            val show = item.subtitle?.substringAfterLast(" · ")?.takeIf { code == null || !it.startsWith("S") }
            Text(listOfNotNull(code, show).joinToString("  ·  "), style = FtType.label.copy(fontSize = 14.sp, color = FtColors.Accent, fontWeight = FontWeight.Bold))
        }
        val logo = item.images.logo
        if (logo != null && item.kind != ItemKind.Episode) {
            AsyncImage(
                TmdbSize.resize(logo, TmdbSize.W500), item.title, contentScale = ContentScale.Fit, alignment = Alignment.BottomStart,
                modifier = Modifier.size(width = 480.dp, height = 140.dp).testTag("detail.logo"),
            )
        } else {
            Text(item.title, style = FtType.heroTitle.copy(fontSize = 46.sp, lineHeight = 52.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 900.dp))
        }
        DetailMeta(item, best)
        RatingsRow(item.ratings, item.rating, height = 21.dp)
        if (item.genres.isNotEmpty()) {
            Text(item.genres.joinToString("  ·  "), style = FtType.label.copy(fontSize = 13.sp, color = FtColors.TextSecondary))
        }
        item.pickReason?.let {
            Text(it, style = FtType.body.copy(fontSize = 15.sp, lineHeight = 23.sp, color = FtColors.Accent), modifier = Modifier.widthIn(max = 760.dp).testTag("detail.pickReason"))
        }
        item.tagline?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = FtType.bodyStrong.copy(fontSize = 16.sp, fontStyle = FontStyle.Italic, color = FtColors.TextPrimary.copy(alpha = 0.9f)))
        }
        item.overview?.takeIf { it.isNotBlank() }?.let { Overview(it) }
        state.requestJob?.let { job ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), modifier = Modifier.testTag("detail.requestStatus")) {
                Badge("REQUESTED", color = FtColors.Teal)
                Text(jobStatusText(job.status, job.progress, job.message), style = FtType.label.copy(fontSize = 13.sp, color = FtColors.Teal))
            }
        }
        val pa = state.playAction
        if (pa?.progressPercent != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                ProgressLine(pa.progressPercent!!, Modifier.width(240.dp))
                pa.remaining?.let { Text(it, style = FtType.label.copy(fontSize = 13.sp, color = FtColors.TextSecondary)) }
            }
        }
        Spacer(Modifier.height(FtSpacing.xxs))
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
            if (pa != null) {
                FtButton(pa.label, { actions.onPlay(pa.itemId, null) }, Modifier.testTag("detail.play"), icon = Icons.Default.PlayArrow, style = FtButtonStyle.Primary)
                if (pa.canStartOver) {
                    FtButton("Start over", { actions.onPlay(pa.itemId, 0L) }, Modifier.testTag("detail.startOver"), icon = FtIcons.Replay)
                }
            }
            state.airs?.let { Badge(it.uppercase(), color = FtColors.Accent, filled = true) }
            if (item.kind != ItemKind.Show && state.airs == null) {
                FtButton("Sources", actions.onSources, Modifier.testTag("detail.sources"), icon = FtIcons.Layers, tooltip = "Choose a version: resolution, HDR, audio")
            }
            if (canRequest(state)) {
                FtButton("Request", actions.onRequest, Modifier.testTag("detail.request"), icon = FtIcons.Download, tooltip = "Download it to your library in the background")
            }
            FtIconButton(
                if (item.onWatchlist) FtIcons.Bookmark else FtIcons.BookmarkBorder,
                if (item.onWatchlist) "Remove from watchlist" else "Add to watchlist",
                actions.onToggleWatchlist, Modifier.testTag("detail.watchlist"), active = item.onWatchlist,
            )
            if (item.kind == ItemKind.Show) {
                val following = item.followed == true
                FtIconButton(
                    if (following) FtIcons.NotificationsActive else FtIcons.NotificationsNone,
                    if (following) "Following · new episodes are fetched automatically" else "Follow · fetch new episodes automatically",
                    actions.onToggleFollow, Modifier.testTag("detail.follow"), active = following,
                )
            }
            val watched = item.progress?.watched == true
            FtIconButton(
                if (watched) Icons.Default.CheckCircle else FtIcons.CheckCircleOutline,
                if (watched) "Mark as unwatched" else "Mark as watched",
                actions.onToggleWatched, Modifier.testTag("detail.watched"), active = watched,
            )
            if (item.kind == ItemKind.Episode && item.showId != null) {
                FtIconButton(FtIcons.Tv, "Go to show", { actions.onOpenShow(item.showId!!) }, Modifier.testTag("detail.show"))
            }
        }
    }
}

/** Overview, clipped to 4 lines; click to expand. */
@Composable
private fun Overview(text: String) {
    var expanded by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    Text(
        text,
        Modifier.widthIn(max = 760.dp).ftClickable(source, role = null, onClickLabel = if (expanded) "Show less" else "Show more") { expanded = !expanded },
        style = FtType.body.copy(fontSize = 15.sp, lineHeight = 23.sp, color = FtColors.TextPrimary.copy(alpha = 0.84f)),
        maxLines = if (expanded) Int.MAX_VALUE else 4,
        overflow = TextOverflow.Ellipsis,
    )
}

/** "Movie · 1999 · [R] · 2h 16m · [4K] [DOLBY VISION] · [IN LIBRARY]" (ratings are the badges row below it). */
@Composable
private fun DetailMeta(item: ItemDetail, best: SourceInfo?) {
    Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s + 2.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("detail.meta")) {
        val style = FtType.bodyStrong.copy(fontSize = 15.sp, color = FtColors.TextPrimary.copy(alpha = 0.92f))
        val text = listOfNotNull(
            when (item.kind) { ItemKind.Show -> "Series"; ItemKind.Movie -> "Movie"; ItemKind.Episode -> Format.date(item.releaseDate); else -> null },
            item.year?.toString()?.takeIf { item.kind != ItemKind.Episode },
        ).joinToString("  ·  ")
        if (text.isNotEmpty()) Text(text, style = style)
        item.contentRating?.takeIf { it.isNotBlank() }?.let { Badge(it, color = FtColors.TextPrimary) }
        runtimeLabel(item.runtimeMin)?.let { Text(it, style = style) }
        item.seasons?.count { it.number > 0 }?.takeIf { it > 0 }?.let { Text(if (it == 1) "1 season" else "$it seasons", style = style) }
        best?.let { b ->
            resolutionLabel(b.resolution)?.let { Badge(it, color = FtColors.TextPrimary) }
            b.hdr.take(1).forEach { Badge(hdrLabel(it), color = FtColors.TextPrimary) }
            b.audio.firstOrNull()?.let { Badge(it.uppercase(), color = FtColors.TextPrimary) }
        }
        if (item.inLibrary) Badge("IN LIBRARY", color = FtColors.Teal)
    }
}
