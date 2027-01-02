package app.ftbtv.feature.mobile.home

import app.ftbtv.core.ui.vm.removeLabel
import app.ftbtv.core.ui.vm.canMarkWatched
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Row as HomeRow
import app.ftbtv.core.model.RowIds
import app.ftbtv.core.model.RowStyle
import app.ftbtv.core.player.CastState
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.feature.mobile.catalog.ChoiceChip
import app.ftbtv.feature.mobile.login.BrandMark
import app.ftbtv.feature.mobile.ui.CastButton
import app.ftbtv.feature.mobile.ui.ErrorState
import app.ftbtv.feature.mobile.ui.LandscapeCard
import app.ftbtv.feature.mobile.ui.PosterCard
import app.ftbtv.feature.mobile.ui.PrimaryButton
import app.ftbtv.feature.mobile.ui.SecondaryButton
import app.ftbtv.feature.mobile.ui.SectionHeader
import app.ftbtv.feature.mobile.ui.Skeleton
import app.ftbtv.feature.mobile.ui.SkeletonRow
import app.ftbtv.feature.mobile.ui.metaLine
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.ftbtv.core.ui.vm.hasCardActions

class HomeActions(
    val onOpen: (Card) -> Unit = {},
    val onPlay: (Card) -> Unit = {},
    val onSeeAll: (HomeRow) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onCast: () -> Unit = {},
    val onSearch: () -> Unit = {},
    /** Downloads (reachable offline, when Home can't load). */
    val onDownloads: (() -> Unit)? = null,
    /** Long-press on Continue watching / Next up. */
    val onMarkWatched: (Card) -> Unit = {},
    /** The movie or whole show leaves Continue watching / Next up until it's watched again. */
    val onStopWatching: (Card) -> Unit = {},
    /** "What do you feel like watching?": opens or closes one. */
    val onMood: (String) -> Unit = {},
    val onNewPicks: () -> Unit = {},
)

/** Rows whose cards start playback directly (instead of opening the detail page). */
private val PLAY_ROWS = setOf(RowIds.CONTINUE, RowIds.NEXT_UP)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeContent(
    state: HomeUiState, castState: CastState, actions: HomeActions, bottomPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** My list: a title in the top bar instead of the logo, no hero, and this empty state. */
    title: String? = null,
    empty: (@Composable () -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    Box(Modifier.fillMaxSize().background(FtColors.Background)) {
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = actions.onRefresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(bottom = bottomPadding + FtSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(FtSpacing.xl),
            ) {
                when {
                    state.loading && state.rows.isEmpty() -> {
                        if (title == null) item("heroSkeleton") { HeroSkeleton() }
                        else item("topSpace") { Spacer(Modifier.statusBarsPadding().height(56.dp)) }
                        items(4) { SkeletonRow(landscape = it == 0) }
                    }
                    state.error != null && state.rows.isEmpty() -> item("error") {
                        Column(Modifier.statusBarsPadding().padding(top = 96.dp)) { ErrorState(state.error!!, actions.onRetry) }
                    }
                    state.rows.isEmpty() && state.hero.isEmpty() && empty != null -> item("empty") {
                        Column(Modifier.statusBarsPadding().padding(top = 96.dp)) { empty() }
                    }
                    else -> {
                        if (state.hero.isNotEmpty()) item("hero") { HeroPager(state.hero, actions) }
                        else item("topSpace") { Spacer(Modifier.statusBarsPadding().height(56.dp)) }
                        items(state.rows, key = { it.id }) { row ->
                            if (row.id == RowIds.MOODS) MoodButtons(row.title, state, actions)
                            else HomeRowView(row, actions, newPicks = state.canRefreshPicks && row.id == state.firstPicksRow, choosing = state.choosingPicks)
                        }
                    }
                }
            }
        }
        HomeTopBar(listState, castState, actions, title)
    }
}

@Composable
private fun HomeTopBar(listState: LazyListState, castState: CastState, actions: HomeActions, title: String? = null) {
    val solid by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 300 } }
    val alpha by animateFloatAsState(if (solid) 0.96f else 0f, label = "topbar")
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.matchParentSize().graphicsLayer { this.alpha = alpha }.background(FtColors.Background))
        Box(Modifier.matchParentSize().graphicsLayer { this.alpha = 1f - alpha }.background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent))))
        Column {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            Row(Modifier.fillMaxWidth().height(56.dp).padding(start = FtSpacing.l, end = FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                if (title != null) Text(title, style = FtType.headline)
                else BrandMark(Modifier.graphicsLayer { scaleX = 0.72f; scaleY = 0.72f; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) })
                Spacer(Modifier.weight(1f))
                CastButton(castState, actions.onCast)
                actions.onDownloads?.let { IconButton(onClick = it) { Icon(Icons.Rounded.DownloadForOffline, "Downloads") } }
                IconButton(onClick = actions.onSearch) { Icon(Icons.Rounded.Search, "Search") }
            }
        }
    }
}

@Composable
private fun HeroPager(hero: List<Card>, actions: HomeActions) {
    val pager = rememberPagerState { hero.size }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth > 600.dp
        val height = if (wide) (maxWidth * 9 / 16).coerceAtMost(520.dp) else (maxWidth * 1.3f).coerceAtMost(600.dp)
        Box(Modifier.fillMaxWidth().height(height)) {
            HorizontalPager(pager, Modifier.fillMaxSize(), key = { hero[it].id }) { page ->
                HeroPage(hero[page], actions, wide)
            }
            if (hero.size > 1) {
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(hero.size) { i ->
                        val selected = i == pager.currentPage
                        Box(Modifier.height(6.dp).width(if (selected) 18.dp else 6.dp).clip(CircleShape).background(if (selected) FtColors.Accent else Color(0x66FFFFFF)))
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroPage(card: Card, actions: HomeActions, wide: Boolean) {
    Box(Modifier.fillMaxSize().clickable { actions.onOpen(card) }) {
        FtImage(
            TmdbSize.resize(card.images.backdrop ?: card.images.poster, TmdbSize.W1280), card.title, Modifier.fillMaxSize(),
            alignment = if (wide) Alignment.TopCenter else Alignment.Center,
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color(0x330A0A0F), 0.78f to Color(0xD90A0A0F), 1f to FtColors.Background)))
        Column(
            Modifier.align(if (wide) Alignment.BottomStart else Alignment.BottomCenter).padding(start = FtSpacing.xl, end = FtSpacing.xl, bottom = 28.dp)
                .then(if (wide) Modifier.width(420.dp) else Modifier.fillMaxWidth()),
            horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            if (card.images.logo != null) {
                AsyncImage(
                    model = card.images.logo, contentDescription = card.title, contentScale = ContentScale.Fit,
                    alignment = if (wide) Alignment.BottomStart else Alignment.BottomCenter,
                    modifier = Modifier.fillMaxWidth(if (wide) 1f else 0.72f).heightIn(max = 96.dp).height(96.dp),
                )
            } else {
                Text(card.title, style = FtType.display, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = if (wide) TextAlign.Start else TextAlign.Center)
            }
            Spacer(Modifier.height(FtSpacing.s))
            Text(
                metaLine(kindLabel(card.kind), card.year?.toString(), Format.rating(card.rating)?.let { "★ $it" }),
                style = FtType.label.copy(color = FtColors.TextSecondary),
            )
            Spacer(Modifier.height(FtSpacing.l))
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                val resume = card.progress?.let { !it.watched && it.positionMs > 0 } == true
                PrimaryButton(if (resume) "Resume" else "Play", Icons.Rounded.PlayArrow, { actions.onPlay(card) }, Modifier.width(140.dp))
                SecondaryButton("More info", Icons.Rounded.Info, { actions.onOpen(card) }, Modifier.width(140.dp))
            }
        }
    }
}

private fun kindLabel(kind: ItemKind) = when (kind) {
    ItemKind.Movie -> "Movie"
    ItemKind.Show -> "Series"
    ItemKind.Episode -> "Episode"
    ItemKind.Unknown -> null
}

@Composable
private fun MoodButtons(title: String, state: HomeUiState, actions: HomeActions) {
    Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
        SectionHeader(title)
        LazyRow(contentPadding = PaddingValues(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            items(state.moods, key = { it.id }) { m -> ChoiceChip(m.name, m.id == state.openMood, { actions.onMood(m.id) }) }
        }
    }
}

@Composable
private fun HomeRowView(row: HomeRow, actions: HomeActions, newPicks: Boolean = false, choosing: Boolean = false) {
    val landscape = row.style == RowStyle.Landscape
    val plays = row.id in PLAY_ROWS
    Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        when {
            !newPicks -> SectionHeader(row.title, onSeeAll = row.browse?.let { { actions.onSeeAll(row) } })
            choosing -> SectionHeader(row.title, action = "Choosing…")
            else -> SectionHeader(row.title, action = "New picks", icon = Icons.Rounded.Refresh, onSeeAll = actions.onNewPicks)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s + 2.dp)) {
            items(row.items, key = { it.id }) { card ->
                if (landscape) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        LandscapeCard(
                            card, onClick = { if (plays) actions.onPlay(card) else actions.onOpen(card) }, playOverlay = plays,
                            onLongClick = if (row.hasCardActions()) { { menu = true } } else null,
                        )
                        CardMenu(row, card, menu, { menu = false }, actions)
                    }
                } else PosterCard(card, onClick = { actions.onOpen(card) })
            }
        }
    }
}

/** Long-press menu on a Continue watching, Next up or Coming soon card. */
@Composable
private fun CardMenu(row: HomeRow, card: Card, expanded: Boolean, onDismiss: () -> Unit, actions: HomeActions) {
    val episode = card.kind == ItemKind.Episode
    DropdownMenu(expanded, onDismiss, containerColor = FtColors.SurfaceRaised) {
        if (row.canMarkWatched()) DropdownMenuItem(
            text = { Text("Mark as watched") },
            leadingIcon = { Icon(Icons.Rounded.CheckCircle, null) },
            onClick = { onDismiss(); actions.onMarkWatched(card) },
        )
        DropdownMenuItem(
            text = { Text(row.removeLabel(card)) },
            leadingIcon = { Icon(Icons.Rounded.VisibilityOff, null) },
            onClick = { onDismiss(); actions.onStopWatching(card) },
        )
        DropdownMenuItem(
            text = { Text(if (episode) "Go to the show" else "More info") },
            leadingIcon = { Icon(Icons.Rounded.Info, null) },
            onClick = { onDismiss(); actions.onOpen(card) },
        )
    }
}

@Composable
private fun HeroSkeleton() {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val h = if (maxWidth > 600.dp) 420.dp else (maxWidth * 1.3f).coerceAtMost(600.dp)
        Box(Modifier.fillMaxWidth().height(h)) {
            Skeleton(Modifier.fillMaxSize(), androidx.compose.ui.graphics.RectangleShape)
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(220.dp, 36.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).background(FtColors.SurfaceHighlight))
                Spacer(Modifier.height(FtSpacing.l))
                Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                    repeat(2) { Box(Modifier.size(140.dp, 48.dp).clip(CircleShape).background(FtColors.SurfaceHighlight)) }
                }
            }
        }
    }
}
