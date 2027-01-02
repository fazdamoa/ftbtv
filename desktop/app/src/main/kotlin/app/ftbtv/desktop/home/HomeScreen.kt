package app.ftbtv.desktop.home

import app.ftbtv.core.ui.vm.removeLabel
import app.ftbtv.core.ui.vm.canMarkWatched
import app.ftbtv.core.ui.theme.FtType
import androidx.compose.material3.Text
import app.ftbtv.core.ui.di.myListViewModel
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Row
import app.ftbtv.core.model.RowIds
import app.ftbtv.core.model.RowStyle
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.homeViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.core.ui.vm.hasCardActions
import app.ftbtv.desktop.components.CardMenuItem
import app.ftbtv.desktop.components.CardSizes
import app.ftbtv.desktop.components.CardStyle
import app.ftbtv.desktop.components.ContentWidth
import app.ftbtv.desktop.components.FtChip
import app.ftbtv.desktop.components.FtIconButton
import app.ftbtv.desktop.components.FtTextLink
import app.ftbtv.desktop.components.ScrollRow
import app.ftbtv.desktop.components.SectionHeader
import app.ftbtv.desktop.components.FtScrollbarStyle
import app.ftbtv.desktop.components.Gutter
import app.ftbtv.desktop.components.MaxContentWidth
import app.ftbtv.desktop.components.MediaRow
import app.ftbtv.desktop.components.MediaRowSkeleton
import app.ftbtv.desktop.components.MessageState
import app.ftbtv.desktop.components.Skeleton
import app.ftbtv.desktop.components.Spinner
import app.ftbtv.desktop.components.Toast

/** Rows whose cards start playback directly instead of opening Detail (as on TV). */
fun playsDirectly(rowId: String) = rowId == RowIds.CONTINUE || rowId == RowIds.NEXT_UP

/** Right-click actions on Continue watching / Next up cards. */
@Immutable
class HomeCardActions(
    val onMarkWatched: (Card) -> Unit = {},
    /** The movie or whole show leaves Continue watching / Next up until it's watched again. */
    val onStopWatching: (Card) -> Unit = {},
    val onMessageShown: () -> Unit = {},
    /** "What do you feel like watching?": opens or closes one. */
    val onMood: (String) -> Unit = {},
    val onNewPicks: () -> Unit = {},
)

@Composable
fun HomeScreen(onOpen: (Card) -> Unit, onPlay: (Card) -> Unit = {}, onSeeAll: (Row) -> Unit = {}, myList: Boolean = false) {
    val vm = if (myList) ftViewModel(key = "mylist") { myListViewModel() } else ftViewModel { homeViewModel() }
    val state by vm.state.collectAsStateWithLifecycle()
    val details by vm.details.collectAsStateWithLifecycle()
    HomeContent(
        state,
        onOpen = onOpen,
        onRetry = vm::retry,
        onPlay = onPlay,
        onSeeAll = onSeeAll,
        onRefresh = vm::refresh,
        details = details,
        onNeedDetail = vm::loadDetail,
        cardActions = HomeCardActions(vm::markWatched, vm::stopWatching, vm::messageShown, vm::toggleMood, vm::newPicks),
        title = if (myList) "My list" else null,
        emptyTitle = if (myList) "Your list is empty" else "Nothing here yet",
        emptyMessage = if (myList) "Add titles to your watchlist or follow a show. What you watch shows up here too."
        else "Search for something to watch, or add titles to your watchlist.",
    )
}

/**
 * Stateless Home: a rotating featured banner, then the contract's rows (landscape Continue watching / Next up with
 * progress, poster rows with "See all"). [details] (full item details by id) fill in the hero's runtime, genres and
 * ratings; [onNeedDetail] asks for them.
 */
@Composable
fun HomeContent(
    state: HomeUiState,
    onOpen: (Card) -> Unit = {},
    onRetry: () -> Unit = {},
    onPlay: (Card) -> Unit = {},
    onSeeAll: (Row) -> Unit = {},
    onRefresh: () -> Unit = {},
    details: Map<String, ItemDetail> = emptyMap(),
    onNeedDetail: (String) -> Unit = {},
    cardActions: HomeCardActions = HomeCardActions(),
    initialHeroIndex: Int = 0,
    modifier: Modifier = Modifier,
    /** My list: a page title above the rows (it has no hero). */
    title: String? = null,
    emptyTitle: String = "Nothing here yet",
    emptyMessage: String = "Search for something to watch, or add titles to your watchlist.",
) {
    BoxWithConstraints(modifier.fillMaxSize().background(FtColors.Background)) {
        val sizes = CardSizes.forWidth(minOf(maxWidth, MaxContentWidth) - Gutter * 2)
        val heroHeight = (maxHeight * 0.68f).coerceIn(420.dp, 760.dp)
        val empty = state.rows.isEmpty() && state.hero.isEmpty()
        when {
            empty && state.error != null -> MessageState(
                "Couldn't load Home", state.error, Modifier.align(Alignment.Center), actionLabel = "Try again", onAction = onRetry, isError = true,
            )
            empty && state.loading -> HomeSkeleton(sizes, heroHeight)
            empty -> MessageState(emptyTitle, emptyMessage, Modifier.align(Alignment.Center))
            else -> {
                val listState = rememberLazyListState()
                LazyColumn(
                    Modifier.fillMaxSize().testTag("home.rows"),
                    state = listState,
                    contentPadding = PaddingValues(bottom = 64.dp),
                    verticalArrangement = Arrangement.spacedBy(FtSpacing.xl),
                ) {
                    if (state.hero.isNotEmpty()) {
                        item("hero") {
                            HomeHero(state.hero, heroHeight, details, onNeedDetail, onPlay, onOpen, initialHeroIndex)
                        }
                    } else if (title != null) {
                        item("title") {
                            ContentWidth {
                                Text(title, Modifier.padding(start = Gutter, top = FtSpacing.xl).testTag("mylist.title"), style = FtType.display, maxLines = 1)
                            }
                        }
                    } else {
                        item("top") { Spacer(Modifier.height(FtSpacing.l)) }
                    }
                    items(state.rows, key = { it.id }) { row ->
                        ContentWidth {
                            if (row.id == RowIds.MOODS) MoodButtons(row.title, state, cardActions.onMood)
                            else HomeRow(
                                row, sizes, onOpen, onPlay, onSeeAll, cardActions,
                                newPicks = state.canRefreshPicks && row.id == state.firstPicksRow, choosing = state.choosingPicks,
                            )
                        }
                    }
                }
                VerticalScrollbar(
                    rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(4.dp), style = FtScrollbarStyle,
                )
                Box(Modifier.align(Alignment.TopEnd).padding(top = FtSpacing.l, end = FtSpacing.xl)) {
                    if (state.refreshing) {
                        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Spinner(size = 24.dp) }
                    } else {
                        FtIconButton(Icons.Default.Refresh, "Refresh", onRefresh, size = 40.dp, background = FtColors.Background.copy(alpha = 0.5f), tooltip = "Refresh")
                    }
                }
            }
        }
        state.message?.let { Toast(it, cardActions.onMessageShown, Modifier.align(Alignment.BottomCenter)) }
    }
}

@Composable
private fun MoodButtons(title: String, state: HomeUiState, onMood: (String) -> Unit) {
    Column(Modifier.testTag("row:moods"), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        SectionHeader(title, Modifier.padding(horizontal = Gutter))
        ScrollRow(horizontalPadding = Gutter, spacing = FtSpacing.s) {
            items(state.moods, key = { it.id }) { m -> FtChip(m.name, m.id == state.openMood, { onMood(m.id) }) }
        }
    }
}

@Composable
private fun HomeRow(
    row: Row, sizes: CardSizes, onOpen: (Card) -> Unit, onPlay: (Card) -> Unit, onSeeAll: (Row) -> Unit, actions: HomeCardActions,
    newPicks: Boolean, choosing: Boolean,
) {
    val direct = playsDirectly(row.id)
    MediaRow(
        title = row.title,
        cards = row.items,
        style = if (row.style == RowStyle.Landscape) CardStyle.Landscape else CardStyle.Poster,
        sizes = sizes,
        onClick = { if (direct) onPlay(it) else onOpen(it) },
        horizontalPadding = Gutter,
        onSeeAll = row.browse?.let { { onSeeAll(row) } },
        playOverlay = direct,
        menuFor = { card -> cardMenu(row, card, onOpen, onPlay, actions) },
        tag = "row:${row.id}",
        trailing = {
            if (newPicks && choosing) Text("Choosing…", style = FtType.label.copy(color = FtColors.TextSecondary))
            else if (newPicks) FtTextLink("New picks", actions.onNewPicks)
        },
    )
}

/** Right-click menu: Continue watching, Next up and Coming soon can be tidied up; other rows Play + More info. */
internal fun cardMenu(row: Row, card: Card, onOpen: (Card) -> Unit, onPlay: (Card) -> Unit, actions: HomeCardActions): List<CardMenuItem> {
    val episode = ItemIds.kindOf(card.id) == ItemKind.Episode
    val showId = ItemIds.showIdOf(card.id)
    val info = if (episode && showId != null) {
        CardMenuItem("Go to the show") { onOpen(card.copy(id = showId, kind = ItemKind.Show)) }
    } else {
        CardMenuItem("More info") { onOpen(card) }
    }
    val remove = CardMenuItem(row.removeLabel(card)) { actions.onStopWatching(card) }
    return if (row.hasCardActions() && !row.canMarkWatched()) {
        listOf(info, remove)
    } else if (row.hasCardActions()) {
        listOf(
            CardMenuItem(if ((card.progress?.positionMs ?: 0) > 0) "Resume" else "Play") { onPlay(card) },
            info,
            CardMenuItem("Mark as watched") { actions.onMarkWatched(card) },
            remove,
        )
    } else {
        listOf(CardMenuItem("Play") { onPlay(card) }, info)
    }
}

@Composable
private fun HomeSkeleton(sizes: CardSizes, heroHeight: androidx.compose.ui.unit.Dp) {
    Column(Modifier.fillMaxSize().testTag("home.loading"), verticalArrangement = Arrangement.spacedBy(FtSpacing.xl)) {
        Box(Modifier.fillMaxWidth().height(heroHeight)) {
            Column(Modifier.align(Alignment.BottomStart).padding(start = Gutter, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                Skeleton(Modifier.size(width = 380.dp, height = 72.dp))
                Skeleton(Modifier.size(width = 260.dp, height = 18.dp))
                Skeleton(Modifier.size(width = 520.dp, height = 60.dp))
                Skeleton(Modifier.size(width = 260.dp, height = 44.dp))
            }
        }
        MediaRowSkeleton(CardStyle.Landscape, sizes, Gutter, count = 6)
        MediaRowSkeleton(CardStyle.Poster, sizes, Gutter)
    }
}
