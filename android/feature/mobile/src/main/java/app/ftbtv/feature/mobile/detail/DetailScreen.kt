package app.ftbtv.feature.mobile.detail

import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Episode
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.Person
import app.ftbtv.core.player.CastState
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ProgressLine
import app.ftbtv.core.ui.components.RatingBadges
import app.ftbtv.core.ui.components.RatingBadgesRow
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.DetailUiState
import app.ftbtv.feature.mobile.catalog.ChoiceChip
import app.ftbtv.feature.mobile.ui.CastButton
import app.ftbtv.feature.mobile.ui.ErrorState
import app.ftbtv.feature.mobile.ui.PosterCard
import app.ftbtv.feature.mobile.ui.PrimaryButton
import app.ftbtv.feature.mobile.ui.SectionHeader
import app.ftbtv.feature.mobile.ui.Skeleton
import app.ftbtv.feature.mobile.ui.Tag
import app.ftbtv.feature.mobile.ui.WatchedBadge
import app.ftbtv.feature.mobile.ui.metaLine
import app.ftbtv.core.data.downloads.DownloadEntry
import app.ftbtv.feature.mobile.downloads.icon
import app.ftbtv.feature.mobile.downloads.shortStatus
import app.ftbtv.feature.mobile.ui.visiblePercent

class DetailActions(
    val onBack: () -> Unit = {},
    /** Play [itemId] (on the Cast device when connected). [startPositionMs] null = resume. */
    val onPlay: (itemId: String, startPositionMs: Long?) -> Unit = { _, _ -> },
    val onVersions: () -> Unit = {},
    val onWatchlist: () -> Unit = {},
    val onFollow: () -> Unit = {},
    val onWatched: () -> Unit = {},
    /** Choose a version of one episode of a show. */
    val onEpisodeVersions: (id: String) -> Unit = {},
    val onEpisodeWatched: (id: String, watched: Boolean) -> Unit = { _, _ -> },
    val onSeason: (Int) -> Unit = {},
    val onRequest: () -> Unit = {},
    val onOpen: (Card) -> Unit = {},
    /** Open a cast member's page (bio + filmography). */
    val onPerson: (Person) -> Unit = {},
    val onCastButton: () -> Unit = {},
    /** Cast this title to the connected (or chosen) Cast device. */
    val onCastItem: () -> Unit = {},
    val onRetry: () -> Unit = {},
    /** Open review [index] (bottom sheet). */
    val onReview: (index: Int) -> Unit = {},
    /** Open the download sheet for a movie/episode id; null hides download buttons. */
    val onDownload: ((itemId: String) -> Unit)? = null,
)

@Composable
fun DetailContent(
    state: DetailUiState,
    castState: CastState,
    actions: DetailActions,
    bottomPadding: Dp = 0.dp,
    overviewExpanded: Boolean = false,
    downloads: Map<String, DownloadEntry> = emptyMap(),
) {
    val item = state.item
    val list = rememberLazyListState()
    Box(Modifier.fillMaxSize().background(FtColors.Background)) {
        when {
            item == null && state.error != null -> Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 96.dp)) { ErrorState(state.error!!, actions.onRetry) }
            item == null -> DetailSkeleton()
            else -> LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = bottomPadding + FtSpacing.xxl)) {
                item("header") {
                    BoxWithConstraints {
                        val h = if (maxWidth > 600.dp) 360.dp else maxWidth * 0.75f
                        Header(item, h, Modifier.graphicsLayer {
                            val offset = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else 0f
                            translationY = offset * 0.45f
                            alpha = 1f - (offset / (h.toPx())).coerceIn(0f, 0.9f)
                        })
                    }
                }
                item("info") { Info(state, item, castState, actions, overviewExpanded, downloads) }
                if (item.kind == ItemKind.Show && !item.seasons.isNullOrEmpty()) {
                    item("seasons") { SeasonTabs(item, state.selectedSeason, actions.onSeason) }
                    val season = state.currentSeason
                    when {
                        season == null || (season.loading && season.episodes.isEmpty()) -> items(3) { EpisodeSkeleton() }
                        season.error != null && season.episodes.isEmpty() -> item("seasonError") {
                            ErrorState(season.error!!, { state.selectedSeason?.let(actions.onSeason) })
                        }
                        else -> items(season.episodes, key = { it.id }) { ep -> EpisodeRow(ep, actions, downloads[ep.id]) }
                    }
                }
                if (item.cast.isNotEmpty()) item("cast") { CastRow(item.cast, actions.onPerson) }
                if (item.reviews.isNotEmpty() && item.kind != ItemKind.Episode) item("reviews") { ReviewsSection(item.reviews, actions.onReview, item.ratings) }
                if (item.similar.isNotEmpty()) item("similar") {
                    Column(Modifier.padding(top = FtSpacing.xl), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                        SectionHeader("More like this")
                        LazyRow(contentPadding = PaddingValues(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s + 2.dp)) {
                            items(item.similar, key = { it.id }) { PosterCard(it, { actions.onOpen(it) }) }
                        }
                    }
                }
            }
        }
        val solid by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
        DetailTopBar(if (solid) item?.title else null, castState, actions)
    }
}

@Composable
private fun DetailTopBar(title: String?, castState: CastState, actions: DetailActions) {
    Column(Modifier.fillMaxWidth().background(if (title != null) FtColors.Background else Color.Transparent)) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", actions.onBack, scrim = title == null)
            Text(title.orEmpty(), Modifier.weight(1f).padding(horizontal = FtSpacing.s), style = FtType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (castState != CastState.Unavailable && castState != CastState.NoDevices) {
                Box(Modifier.clip(CircleShape).background(if (title == null) Color(0x66000000) else Color.Transparent)) {
                    CastButton(castState, actions.onCastButton)
                }
            }
        }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, description: String, onClick: () -> Unit, scrim: Boolean) {
    IconButton(onClick = onClick, modifier = Modifier.clip(CircleShape).background(if (scrim) Color(0x66000000) else Color.Transparent)) {
        Icon(icon, description, tint = FtColors.TextPrimary)
    }
}

@Composable
private fun Header(item: ItemDetail, height: Dp, modifier: Modifier) {
    Box(modifier.fillMaxWidth().height(height)) {
        FtImage(TmdbSize.resize(item.images.backdrop ?: item.images.still ?: item.images.poster, TmdbSize.W1280), item.title, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x80000000), 0.25f to Color.Transparent, 0.6f to Color(0x400A0A0F), 1f to FtColors.Background)))
    }
}

@Composable
private fun Info(
    state: DetailUiState,
    item: ItemDetail,
    castState: CastState,
    actions: DetailActions,
    overviewExpandedInitially: Boolean,
    downloads: Map<String, DownloadEntry>,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l).padding(top = 0.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        if (item.images.logo != null) {
            AsyncImage(
                item.images.logo, item.title, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                modifier = Modifier.fillMaxWidth(0.66f).height(72.dp),
            )
        } else {
            Column {
                if (item.kind == ItemKind.Episode) item.subtitle?.let { Text(it, style = FtType.label.copy(color = FtColors.Accent)) }
                Text(item.title, style = FtType.display, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        MetaRow(item)
        RatingBadgesRow(RatingBadges.of(item.ratings, item.rating), height = 18.dp, textStyle = FtType.bodyStrong.copy(color = FtColors.TextPrimary))
        if (item.genres.isNotEmpty()) Text(item.genres.joinToString("  ·  "), style = FtType.caption)

        val play = state.playAction
        if (play != null) {
            val connected = castState is CastState.Connected
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PrimaryButton(
                    if (connected) "${play.label} on TV" else play.label,
                    if (connected) Icons.Rounded.Cast else Icons.Rounded.PlayArrow,
                    { actions.onPlay(play.itemId, null) }, Modifier.fillMaxWidth(),
                )
                if (play.progressPercent != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProgressLine(play.progressPercent!!, Modifier.weight(1f))
                        play.remaining?.let { Text(it, Modifier.padding(start = FtSpacing.s), style = FtType.caption) }
                    }
                }
                if (play.canStartOver) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { actions.onPlay(play.itemId, 0) }, modifier = Modifier.fillMaxWidth().height(44.dp),
                    ) {
                        Icon(Icons.Rounded.Replay, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Start over")
                    }
                }
            }
        }
        state.airs?.let { airs ->
            Row(
                Modifier.fillMaxWidth().clip(FtShapes.cardLarge).background(FtColors.SurfaceRaised).padding(FtSpacing.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Schedule, null, Modifier.size(20.dp), tint = FtColors.Accent)
                Spacer(Modifier.width(FtSpacing.s))
                Text("$airs. You can play it once it's out.", style = FtType.body.copy(color = FtColors.TextPrimary))
            }
        }
        RequestBanner(state, item, actions)
        ActionBar(item, state, castState, actions, downloads)
        item.pickReason?.let { Text(it, style = FtType.body.copy(color = FtColors.Accent)) }
        item.tagline?.takeIf { it.isNotBlank() }?.let { Text(it, style = FtType.bodyStrong.copy(color = FtColors.TextPrimary)) }
        item.overview?.takeIf { it.isNotBlank() }?.let { Overview(it, overviewExpandedInitially) }
    }
}

@Composable
private fun MetaRow(item: ItemDetail) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        val year = item.releaseDate?.take(4) ?: item.year?.toString()
        Text(
            metaLine(year, Format.runtime(item.runtimeMin), item.seasons?.count { it.number > 0 }?.takeIf { it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" }),
            style = FtType.label.copy(color = FtColors.TextSecondary),
        )
        item.contentRating?.let { Tag(it) }
        if (item.inLibrary) Tag("IN LIBRARY", color = FtColors.Teal, filled = true)
    }
}

@Composable
private fun RequestBanner(state: DetailUiState, item: ItemDetail, actions: DetailActions) {
    val job = state.requestJob
    if (job != null) {
        val text = when (job.status) {
            JobStatus.Queued -> "Requested: queued"
            JobStatus.Searching -> "Requested: searching for a release…"
            JobStatus.Downloading -> "Requested: downloading" + (job.progress?.let { " ${(it * 100).toInt()}%" } ?: "")
            JobStatus.Ready -> "Ready to play"
            JobStatus.Failed -> job.message ?: "Request failed"
            JobStatus.Unknown -> "Requested"
        }
        Row(
            Modifier.fillMaxWidth().clip(FtShapes.cardLarge).background(FtColors.Teal.copy(alpha = 0.12f)).padding(FtSpacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.CloudDownload, null, Modifier.size(20.dp), tint = FtColors.Teal)
            Spacer(Modifier.width(FtSpacing.s))
            Text(text, style = FtType.body.copy(color = FtColors.TextPrimary))
        }
    } else if (state.playAction == null && state.airs == null && item.kind != ItemKind.Show) {
        PrimaryButton("Request", Icons.Rounded.CloudDownload, actions.onRequest, Modifier.fillMaxWidth())
    }
}

@Composable
private fun ActionBar(item: ItemDetail, state: DetailUiState, castState: CastState, actions: DetailActions, downloads: Map<String, DownloadEntry>) {
    Row(Modifier.fillMaxWidth().padding(vertical = FtSpacing.xs), horizontalArrangement = Arrangement.SpaceEvenly) {
        ActionIcon(if (item.onWatchlist) Icons.Rounded.Check else Icons.Rounded.Add, "My list", item.onWatchlist, onClick = actions.onWatchlist)
        if (item.kind == ItemKind.Show) {
            ActionIcon(if (item.followed == true) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone, if (item.followed == true) "Following" else "Follow", item.followed == true, onClick = actions.onFollow)
        }
        val watched = item.progress?.watched == true
        ActionIcon(if (watched) Icons.Rounded.CheckCircle else Icons.Rounded.CheckCircleOutline, if (watched) "Watched" else "Mark watched", watched, if (watched) "Mark as unwatched" else null, actions.onWatched)
        if (state.playAction != null) ActionIcon(Icons.Rounded.Layers, "Versions", false, onClick = actions.onVersions)
        val onDownload = actions.onDownload
        val playId = state.playAction?.itemId
        if (onDownload != null && playId != null) {
            val entry = downloads[playId]
            ActionIcon(entry.icon(), entry?.shortStatus() ?: "Download", entry != null) { onDownload(playId) }
        }
        if (castState != CastState.Unavailable && castState != CastState.NoDevices && state.playAction != null) {
            ActionIcon(Icons.Rounded.Cast, "Cast", castState is CastState.Connected, onClick = actions.onCastItem)
        }
        if (!item.inLibrary && state.requestJob == null && state.playAction != null) ActionIcon(Icons.Rounded.CloudDownload, "Request", false, onClick = actions.onRequest)
    }
}

@Composable
private fun ActionIcon(icon: ImageVector, label: String, active: Boolean, clickLabel: String? = null, onClick: () -> Unit) {
    Column(
        Modifier.clip(FtShapes.cardLarge).clickable(onClickLabel = clickLabel, onClick = onClick).widthIn(min = 64.dp).padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = if (active) FtColors.Accent else FtColors.TextPrimary)
        Spacer(Modifier.height(4.dp))
        Text(label, style = FtType.caption.copy(color = if (active) FtColors.Accent else FtColors.TextSecondary), maxLines = 1)
    }
}

@Composable
private fun Overview(text: String, expandedInitially: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(expandedInitially) }
    Column(Modifier.animateContentSize().clickable { expanded = !expanded }) {
        Text(text, style = FtType.body, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
        if (text.length > 140) Text(if (expanded) "Less" else "More", style = FtType.label.copy(color = FtColors.Accent), modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SeasonTabs(item: ItemDetail, selected: Int?, onSeason: (Int) -> Unit) {
    val seasons = item.seasons.orEmpty()
    Column(Modifier.padding(top = FtSpacing.xl, bottom = FtSpacing.s)) {
        Row(Modifier.padding(horizontal = FtSpacing.l), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            Text("Episodes", style = FtType.rowTitle)
            seasons.firstOrNull { it.number == selected }?.let { s ->
                Format.tmdbRating(s.rating)?.let { Text("${if (s.number == 0) "Specials" else "Season ${s.number}"}  ·  $it", Modifier.padding(bottom = 2.dp), style = FtType.caption) }
            }
        }
        Spacer(Modifier.height(FtSpacing.s))
        LazyRow(contentPadding = PaddingValues(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            items(seasons, key = { it.id }) { s ->
                val label = if (s.number == 0) "Specials" else "Season ${s.number}"
                val done = s.episodeCount > 0 && s.watchedCount >= s.episodeCount
                ChoiceChip(label, s.number == selected, { onSeason(s.number) }, if (done) Icons.Rounded.Check else null)
            }
        }
    }
}

@Composable
private fun EpisodeRow(ep: Episode, actions: DetailActions, download: DownloadEntry? = null) {
    val watched = ep.progress?.watched == true
    Column(
        Modifier.fillMaxWidth().clickable(enabled = ep.aired) { actions.onPlay(ep.id, null) }.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(136.dp).aspectRatio(16f / 9f).clip(FtShapes.card)) {
                FtImage(ep.images.still ?: ep.images.backdrop, ep.title, Modifier.fillMaxSize())
                if (ep.aired) {
                    Box(Modifier.align(Alignment.Center).size(32.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.PlayArrow, "Play", Modifier.size(20.dp), tint = Color.White)
                    }
                }
                ep.progress.visiblePercent()?.let { ProgressLine(it, Modifier.align(Alignment.BottomCenter).padding(horizontal = 6.dp, vertical = 5.dp)) }
                if (watched) WatchedBadge(Modifier.align(Alignment.TopEnd).padding(4.dp))
                if (!ep.aired) Box(Modifier.fillMaxSize().background(Color(0x990A0A0F)))
            }
            Spacer(Modifier.width(FtSpacing.m))
            Column(Modifier.weight(1f)) {
                Text("${ep.number}. ${ep.title}", style = FtType.bodyStrong.copy(color = if (ep.aired) FtColors.TextPrimary else FtColors.TextSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                val left = ep.progress?.takeIf { !it.watched && it.positionMs > 0 }?.let { Format.remaining(it.positionMs, it.durationMs) }
                Text(
                    if (!ep.aired) "Airs ${ep.airDate ?: "soon"}" else metaLine(Format.runtime(ep.runtimeMin), left, Format.tmdbRating(ep.rating)),
                    style = FtType.caption.copy(color = if (!ep.aired) FtColors.Warning else FtColors.TextSecondary),
                )
            }
            val onDownload = actions.onDownload
            if (ep.aired && onDownload != null) {
                IconButton(onClick = { onDownload(ep.id) }) {
                    Icon(download.icon(), download?.shortStatus() ?: "Download", tint = if (download != null) FtColors.Accent else FtColors.TextTertiary)
                }
            }
            if (ep.aired) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More for episode ${ep.number}", tint = FtColors.TextSecondary) }
                    EpisodeMenu(ep, menu, { menu = false }, actions)
                }
            } else {
                Icon(Icons.Rounded.Schedule, "Not aired yet", Modifier.padding(12.dp), tint = FtColors.TextTertiary)
            }
        }
        ep.overview?.takeIf { it.isNotBlank() }?.let {
            Text(it, Modifier.padding(top = 6.dp), style = FtType.caption.copy(lineHeight = androidx.compose.ui.unit.TextUnit(16f, androidx.compose.ui.unit.TextUnitType.Sp)), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EpisodeMenu(ep: Episode, expanded: Boolean, onDismiss: () -> Unit, actions: DetailActions) {
    val watched = ep.progress?.watched == true
    DropdownMenu(expanded, onDismiss, containerColor = FtColors.SurfaceRaised) {
        DropdownMenuItem(
            text = { Text("Versions") }, leadingIcon = { Icon(Icons.Rounded.Layers, null) },
            onClick = { onDismiss(); actions.onEpisodeVersions(ep.id) },
        )
        if (ep.progress?.let { !it.watched && it.positionMs > 0 } == true) DropdownMenuItem(
            text = { Text("Start over") }, leadingIcon = { Icon(Icons.Rounded.Replay, null) },
            onClick = { onDismiss(); actions.onPlay(ep.id, 0) },
        )
        DropdownMenuItem(
            text = { Text(if (watched) "Mark as unwatched" else "Mark as watched") },
            leadingIcon = { Icon(if (watched) Icons.Rounded.CheckCircle else Icons.Rounded.CheckCircleOutline, null) },
            onClick = { onDismiss(); actions.onEpisodeWatched(ep.id, !watched) },
        )
    }
}

@Composable
private fun CastRow(cast: List<Person>, onPerson: (Person) -> Unit) {
    Column(Modifier.padding(top = FtSpacing.xl), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        SectionHeader("Cast")
        LazyRow(contentPadding = PaddingValues(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            items(cast, key = { it.name + it.character }) { p ->
                val open = Modifier.clip(FtShapes.card).clickable(enabled = p.id != null) { onPerson(p) }
                Column(open.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(72.dp).clip(CircleShape).background(FtColors.SurfaceRaised), contentAlignment = Alignment.Center) {
                        if (p.image != null) FtImage(p.image, p.name, Modifier.fillMaxSize())
                        else Icon(Icons.Rounded.Person, null, Modifier.size(36.dp), tint = FtColors.TextTertiary)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(p.name, style = FtType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    p.character?.let { Text(it, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

@Composable
private fun EpisodeSkeleton() {
    Row(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
        Skeleton(Modifier.width(136.dp).aspectRatio(16f / 9f))
        Spacer(Modifier.width(FtSpacing.m))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Skeleton(Modifier.fillMaxWidth(0.8f).height(14.dp), RoundedCornerShape(3.dp))
            Skeleton(Modifier.fillMaxWidth(0.4f).height(10.dp), RoundedCornerShape(3.dp))
        }
    }
}

@Composable
private fun DetailSkeleton() {
    Column(Modifier.fillMaxSize()) {
        Skeleton(Modifier.fillMaxWidth().aspectRatio(4f / 3f), androidx.compose.ui.graphics.RectangleShape)
        Column(Modifier.padding(FtSpacing.l), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            Skeleton(Modifier.fillMaxWidth(0.7f).height(32.dp), RoundedCornerShape(4.dp))
            Skeleton(Modifier.fillMaxWidth(0.5f).height(14.dp), RoundedCornerShape(4.dp))
            Skeleton(Modifier.fillMaxWidth().height(48.dp), CircleShape)
            repeat(3) { Skeleton(Modifier.fillMaxWidth().height(12.dp), RoundedCornerShape(3.dp)) }
        }
    }
}
