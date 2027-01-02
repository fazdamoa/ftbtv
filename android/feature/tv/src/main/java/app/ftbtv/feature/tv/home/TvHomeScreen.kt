package app.ftbtv.feature.tv.home

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.tv.material3.Icon
import androidx.compose.material.icons.filled.Edit
import app.ftbtv.core.ui.vm.removeLabel
import app.ftbtv.core.ui.vm.canMarkWatched
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import app.ftbtv.core.ui.components.RatingBadgesRow
import app.ftbtv.core.ui.components.RatingBadges
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.CardFields
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Row as RowDto
import app.ftbtv.core.model.RowIds
import app.ftbtv.core.model.RowStyle
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtDimens
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.focus.tryFocus
import app.ftbtv.feature.tv.ui.Backdrop
import app.ftbtv.feature.tv.ui.Badge
import app.ftbtv.feature.tv.ui.CardSkeleton
import app.ftbtv.feature.tv.ui.CardStyle
import app.ftbtv.feature.tv.ui.FocusCard
import app.ftbtv.feature.tv.ui.MediaCard
import app.ftbtv.feature.tv.ui.MessageState
import app.ftbtv.feature.tv.ui.PivotScroll
import app.ftbtv.feature.tv.ui.Skeleton
import app.ftbtv.feature.tv.ui.TvButton
import app.ftbtv.feature.tv.ui.TvChip
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvType
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.ui.vm.hasCardActions
import app.ftbtv.feature.tv.focus.ignoreHeldOkRelease
import app.ftbtv.feature.tv.focus.trapFocus
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.SidePanel
import app.ftbtv.feature.tv.ui.Toast
import app.ftbtv.feature.tv.ui.inherit

private val HeroHeight = 256.dp
/**
 * While browsing rows the top area previews the focused card: logo or title, episode name, details and
 * two lines of overview. Tall enough that an episode keeps its overview.
 */
private val CompactHeroHeight = 204.dp

/** The focused row's cards sit this far below the top of the rows area, leaving room for its heading only. */
private val RowPivot = 44.dp

/** Only a half-watched movie resumes straight away. Episodes open their show's page on that episode, like Next up. */
fun playsDirectly(rowId: String, card: Card) = rowId == RowIds.CONTINUE && card.kind == ItemKind.Movie

/** Hold OK (or Menu) on a Continue watching, Next up or Coming soon card, and the Edit card at the end of those rows. */
class HomeCardActions(
    val onMarkWatched: (Card) -> Unit = {},
    /** The movie or whole show leaves Continue watching / Next up until it's watched again. */
    val onStopWatching: (Card) -> Unit = {},
    val onMessageShown: () -> Unit = {},
    /** "What do you feel like watching?": opens or closes one. */
    val onMood: (String) -> Unit = {},
    val onNewPicks: () -> Unit = {},
)

/**
 * Stateless Home: cinematic hero (rotates every 8 s while it's on screen) over rows of cards. Focusing a card
 * switches the hero area to that card (debounced) and moves the backdrop with it.
 *
 * @param initialFocusKey tests/previews: focus this [FocusKeys] element instead of the default (hero Play button).
 */
@Composable
fun HomeContent(
    state: HomeUiState,
    onOpen: (Card) -> Unit,
    onPlay: (Card) -> Unit,
    onSeeAll: (RowDto) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    restorer: FocusRestorer = rememberFocusRestorer(),
    initialFocusKey: String? = null,
    /** Full details of shown titles (runtime, genres, age rating, cast, ratings); [onNeedDetail] asks for more. */
    details: Map<String, ItemDetail> = emptyMap(),
    onNeedDetail: (String) -> Unit = {},
    cardActions: HomeCardActions = HomeCardActions(),
    /** Tests/previews: open the options panel for this card id. */
    initialOptions: String? = null,
    /** Tests/previews: open the Edit panel of this row. */
    initialEdit: String? = null,
    emptyTitle: String = "Nothing here yet",
    emptyMessage: String = "Search for something to watch, or add titles to your watchlist.",
) {
    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        when {
            state.rows.isEmpty() && state.hero.isEmpty() && state.error != null ->
                ErrorBox(state.error!!, onRetry)
            state.rows.isEmpty() && state.hero.isEmpty() && state.loading -> HomeSkeleton()
            state.rows.isEmpty() && state.hero.isEmpty() ->
                MessageState(emptyTitle, emptyMessage, Modifier.align(Alignment.Center))
            else -> HomeLoaded(state, onOpen, onPlay, onSeeAll, restorer, initialFocusKey, details, onNeedDetail, cardActions, initialOptions, initialEdit)
        }
        state.message?.let { msg ->
            Toast(msg, Modifier.align(Alignment.BottomCenter).padding(bottom = FtSpacing.xxl))
            LaunchedEffect(msg) { delay(3_000); cardActions.onMessageShown() }
        }
    }
}

@Composable
private fun BoxScope.ErrorBox(error: String, onRetry: () -> Unit) {
    val retry = remember { FocusRequester() }
    MessageState("Couldn't load Home", error, Modifier.align(Alignment.Center), "Try again", onRetry, Modifier.focusRequester(retry), isError = true)
    LaunchedEffect(Unit) { retry.tryFocus() }
}

@Composable
private fun HomeLoaded(
    state: HomeUiState,
    onOpen: (Card) -> Unit,
    onPlay: (Card) -> Unit,
    onSeeAll: (RowDto) -> Unit,
    restorer: FocusRestorer,
    initialFocusKey: String?,
    details: Map<String, ItemDetail>,
    onNeedDetail: (String) -> Unit,
    cardActions: HomeCardActions,
    initialOptions: String?,
    initialEdit: String?,
) {
    // Card options panel (hold OK) and where focus goes when it closes: (row id, card id).
    var options by remember {
        mutableStateOf(initialOptions?.let { id -> state.rows.firstNotNullOfOrNull { r -> r.items.firstOrNull { it.id == id }?.let { r to it } } })
    }
    var editing by remember { mutableStateOf(initialEdit) } // row id whose Edit panel is open
    var refocus by remember { mutableStateOf<Pair<String, String>?>(null) }
    val rotation = remember(state.hero.size) { HeroRotation(state.hero.size) }
    var heroIndex by rememberSaveable { mutableIntStateOf(0) }
    var focusInRows by rememberSaveable { mutableStateOf(state.hero.isEmpty()) }
    var focusedCard by remember { mutableStateOf<Card?>(null) }
    var shownCard by remember { mutableStateOf<Card?>(null) }
    var focusedRow by remember { mutableIntStateOf(-1) }
    var inputTick by remember { mutableIntStateOf(0) }
    var pendingHeroFocus by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val hasHero = state.hero.isNotEmpty()

    // Debounce: fast D-pad scrolling shouldn't reload the backdrop for every card passed.
    LaunchedEffect(focusedCard) {
        if (shownCard != null) delay(HeroRotation.FOCUS_DEBOUNCE_MS)
        shownCard = focusedCard
    }
    // Rotation: restarts whenever the index changes or the user presses a key on the hero.
    LaunchedEffect(heroIndex, inputTick, focusInRows, rotation) {
        if (!focusInRows && rotation.size > 1) {
            delay(rotation.intervalMs)
            heroIndex = rotation.next(heroIndex)
        }
    }
    // Initial focus / focus restoration (back from Detail or the Player lands on the card you left).
    LaunchedEffect(Unit) {
        initialFocusKey?.let { restorer.memory.onFocused(it) }
        // Make sure the remembered card's row is composed before focusing it.
        val rowIndex = state.rows.indexOfFirst { it.id == FocusKeys.rowOf(restorer.memory.lastKey) }
        if (rowIndex >= 0 && !restorer.isAttached(restorer.memory.lastKey!!)) listState.scrollToItem(rowIndex)
        val firstCard = state.rows.firstOrNull()?.let { state.firstKey(it) }
        restorer.restore(fallback = if (hasHero) FocusKeys.button("play") else firstCard)
    }
    LaunchedEffect(focusInRows) {
        if (!focusInRows) {
            listState.animateScrollToItem(0)
            if (pendingHeroFocus) {
                pendingHeroFocus = false
                restorer.focus(FocusKeys.button("play"))
            }
        }
    }

    val display = HeroRotation.displayed(state.hero, heroIndex, shownCard, focusInRows, state.rows.firstNotNullOfOrNull { it.items.firstOrNull() })
    val heroHeight by animateDpAsState(if (focusInRows) CompactHeroHeight else HeroHeight, tween(250), label = "hero")
    LaunchedEffect(display?.id) { display?.id?.let(onNeedDetail) }

    Box(Modifier.fillMaxSize()) {
        Crossfade(
            targetState = display?.let { TmdbSize.resize(it.images.backdrop ?: it.images.still ?: it.images.poster, TmdbSize.W1280) },
            animationSpec = tween(450),
            label = "backdrop",
        ) { url ->
            Backdrop(url, Modifier.fillMaxSize())
        }
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxWidth().height(heroHeight)
                    .onPreviewKeyEvent { inputTick++; false },
            ) {
                if (display != null) {
                    HeroInfo(
                        card = display,
                        detail = details[display.id],
                        compact = focusInRows,
                        showButtons = !focusInRows && hasHero,
                        heroCount = if (focusInRows) 0 else state.hero.size,
                        heroIndex = heroIndex,
                        restorer = restorer,
                        downTarget = state.rows.firstOrNull()?.let { state.firstKey(it) },
                        onPlay = { onPlay(display) },
                        onInfo = { onOpen(display) },
                        onNextHero = { heroIndex = rotation.next(heroIndex) },
                        onHeroFocused = { focusInRows = false; focusedRow = -1 },
                    )
                }
            }
            // Every row snaps to the same place (heading at the top, previous row out of view), like Google TV.
            PivotScroll(pivot = RowPivot) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().weight(1f).onPreviewKeyEvent { e ->
                        if (hasHero && e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp && focusedRow == 0 && focusInRows) {
                            pendingHeroFocus = true
                            focusInRows = false
                            true
                        } else false
                    },
                    contentPadding = PaddingValues(top = FtSpacing.s, bottom = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(FtSpacing.l),
                ) {
                    itemsIndexed(state.rows, key = { _, r -> r.id }, contentType = { _, r -> r.style }) { index, row ->
                        if (row.id == RowIds.MOODS) MoodsRow(row.title, state, restorer, cardActions) {
                            focusInRows = true
                            focusedRow = index
                        } else HomeRow(
                            row = row,
                            restorer = restorer,
                            active = focusedRow == index,
                            onFocused = { card ->
                                focusInRows = true
                                focusedRow = index
                                focusedCard = card
                            },
                            onClick = { card -> if (playsDirectly(row.id, card)) onPlay(card) else onOpen(card) },
                            onSeeAll = { onSeeAll(row) },
                            onEdit = if (row.hasCardActions()) { { editing = row.id } } else null,
                            onLongClick = if (row.hasCardActions()) { card -> options = row to card } else null,
                        )
                    }
                }
            }
        }
        options?.let { (row, card) ->
            fun close(action: ((Card) -> Unit)?) {
                options = null
                refocus = row.id to card.id
                action?.invoke(card)
            }
            BackHandler { close(null) }
            CardOptionsPanel(
                card = card,
                removeLabel = row.removeLabel(card),
                onMarkWatched = if (row.canMarkWatched()) { { close(cardActions.onMarkWatched) } } else null,
                onStopWatching = { close(cardActions.onStopWatching) },
                onMoreInfo = { options = null; refocus = row.id to card.id; onOpen(card) },
            )
        }
    }
    editing?.let { rowId ->
        val row = state.rows.firstOrNull { it.id == rowId }
        fun close() { editing = null; refocus = rowId to EDIT }
        BackHandler { close() }
        if (row == null) LaunchedEffect(Unit) { close() } // that was the last one
        else EditRowPanel(row, cardActions.onStopWatching)
    }
    // After the panel: back to the card, or (if an action removed it) the first card of its row, or of the first row.
    LaunchedEffect(refocus, state.rows) {
        val (rowId, cardId) = refocus ?: return@LaunchedEffect
        val target = state.rows.firstOrNull { it.id == rowId }?.let { r -> if (cardId == EDIT) FocusKeys.card(r.id, EDIT) else (r.items.firstOrNull { it.id == cardId } ?: r.items.firstOrNull())?.let { FocusKeys.card(r.id, it.id) } }
            ?: state.rows.firstOrNull()?.let { state.firstKey(it) }
        if (target != null) {
            val index = state.rows.indexOfFirst { it.id == FocusKeys.rowOf(target) }
            if (index >= 0 && !restorer.isAttached(target)) listState.scrollToItem(index)
            if (!restorer.focus(target)) restorer.focus(FocusKeys.card(rowId, state.rows.firstOrNull { it.id == rowId }?.items?.firstOrNull()?.id.orEmpty()))
        }
        refocus = null
    }
}

private const val EDIT = "edit"
private const val NEW_PICKS = "new-picks"

/** The element of [row] that gets focus when you arrive at it from above or below. */
private fun HomeUiState.firstKey(row: RowDto): String? =
    (if (row.id == RowIds.MOODS) openMood ?: moods.firstOrNull()?.id else row.items.firstOrNull()?.id)?.let { FocusKeys.card(row.id, it) }

/** "What do you feel like watching?": OK shows a mood's titles in the row below. New picks is left of the first one. */
@Composable
private fun MoodsRow(title: String, state: HomeUiState, restorer: FocusRestorer, actions: HomeCardActions, onFocused: () -> Unit) {
    val entry = (state.openMood ?: state.moods.firstOrNull()?.id)?.let { FocusKeys.card(RowIds.MOODS, it) }
    Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        Text(title, Modifier.padding(start = TvDims.contentStart), style = TvType.rowTitle)
        // Far enough in that New picks stays in view next to the first mood.
        PivotScroll(pivot = TvDims.contentStart + 132.dp) {
            LazyRow(
                modifier = Modifier
                    .focusProperties {
                        onEnter = {
                            val vertical = requestedFocusDirection == FocusDirection.Down || requestedFocusDirection == FocusDirection.Up
                            if (vertical && entry != null && restorer.isAttached(entry)) restorer.requester(entry).requestFocus()
                        }
                    }
                    .focusGroup(),
                contentPadding = PaddingValues(start = TvDims.contentStart, end = TvDims.safeStart, top = FtSpacing.xs, bottom = FtSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(FtSpacing.s),
            ) {
                if (state.canRefreshPicks) item(key = NEW_PICKS) {
                    // Stays focusable while it's working, so focus doesn't jump away.
                    TvButton(
                        if (state.choosingPicks) "Choosing…" else "New picks", actions.onNewPicks,
                        Modifier.restorableFocus(restorer, FocusKeys.card(RowIds.MOODS, NEW_PICKS), onFocused),
                        icon = Icons.Default.Refresh, compact = true,
                    )
                }
                items(state.moods, key = { it.id }) { m ->
                    TvChip(m.name, m.id == state.openMood, { actions.onMood(m.id) }, Modifier.restorableFocus(restorer, FocusKeys.card(RowIds.MOODS, m.id), onFocused))
                }
            }
        }
    }
}

/** Takes titles off a row: every title in one list, OK removes it. Doesn't depend on holding a button. */
@Composable
private fun EditRowPanel(row: RowDto, onRemove: (Card) -> Unit) {
    val requesters = remember { HashMap<String, FocusRequester>() }
    var focusIndex by remember { mutableIntStateOf(0) }
    SidePanel("Edit ${row.title}", subtitle = "OK takes a title off this row. It comes back when you watch it again.") {
        LazyColumn(Modifier.fillMaxSize().trapFocus(), contentPadding = PaddingValues(bottom = FtSpacing.xxl), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
            itemsIndexed(row.items, key = { _, c -> c.id }) { index, card ->
                PanelRow({ focusIndex = index; onRemove(card) }, Modifier.focusRequester(requesters.getOrPut(card.id) { FocusRequester() })) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                        Column(Modifier.weight(1f)) {
                            Text(showName(card), style = TvType.bodyStrong.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            cardLine(card)?.let { Text(it, style = TvType.caption.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        Text("Remove", style = TvType.label.inherit())
                    }
                }
            }
        }
    }
    // First the top one; after removing one, the title that took its place.
    LaunchedEffect(row.items.map { it.id }) { row.items.getOrNull(focusIndex.coerceAtMost(row.items.lastIndex))?.let { requesters[it.id]?.tryFocus() } }
}

/** Hold OK (or Menu) on a card of a row with card actions. [onMarkWatched] null: can't be watched yet. */
@Composable
private fun CardOptionsPanel(card: Card, removeLabel: String, onMarkWatched: (() -> Unit)?, onStopWatching: () -> Unit, onMoreInfo: () -> Unit) {
    val episode = ItemIds.kindOf(card.id) == ItemKind.Episode
    val first = remember { FocusRequester() }
    SidePanel(card.title, subtitle = card.subtitle) {
        Column(Modifier.fillMaxSize().ignoreHeldOkRelease().trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
            if (onMarkWatched != null) OptionRow(
                "Mark as watched",
                if (episode) "Next up moves on to the following episode" else "Takes it off Continue watching",
                onMarkWatched, Modifier.focusRequester(first),
            )
            OptionRow(
                removeLabel, "Hidden until you watch it again", onStopWatching,
                if (onMarkWatched == null) Modifier.focusRequester(first) else Modifier,
            )
            OptionRow(if (episode) "Go to the show" else "More info", null, onMoreInfo)
        }
    }
    LaunchedEffect(Unit) { first.tryFocus() }
}

@Composable
private fun OptionRow(title: String, subtitle: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PanelRow(onClick, modifier) {
        Column {
            Text(title, style = TvType.bodyStrong.inherit())
            subtitle?.let { Text(it, style = TvType.caption.inherit(), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun HeroInfo(
    card: Card,
    detail: ItemDetail?,
    compact: Boolean,
    showButtons: Boolean,
    heroCount: Int,
    heroIndex: Int,
    restorer: FocusRestorer,
    downTarget: String?,
    onPlay: () -> Unit,
    onInfo: () -> Unit,
    onNextHero: () -> Unit,
    onHeroFocused: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(start = TvDims.contentStart, top = if (compact) 20.dp else FtSpacing.xxl, end = 320.dp)) {
        // The buttons are measured first and keep their size; the text above gets what's left and drops whole lines
        // from the bottom when a title has more than fits (logo + episode title + ratings + overview + cast). Before,
        // the buttons were squeezed into the leftover few dp and their labels were cut to slivers.
        FitColumn(Modifier.weight(1f, fill = false), spacing = FtSpacing.s) {
            TitleOrLogo(detail ?: card, compact, name = showName(card))
            if (detail == null && card.kind == ItemKind.Episode) Text(card.title, style = TvType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) DetailLines(detail) else MetaLine(card)
            Text(
                (detail?.overview ?: card.overview).orEmpty(),
                style = TvType.body,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(520.dp),
            )
            detail?.cast?.takeIf { it.isNotEmpty() && !compact }?.let { cast ->
                Text(
                    cast.take(4).joinToString(", ") { it.name },
                    style = TvType.caption.copy(color = FtColors.TextSecondary),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(520.dp),
                )
            }
        }
        if (showButtons) {
            Spacer(Modifier.height(FtSpacing.s + FtSpacing.xs + FtSpacing.s))
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
                val resumable = card.progress?.let { !it.watched && it.percent > 0 } == true
                val down = Modifier.focusProperties { downTarget?.let { down = restorer.requester(it) } }
                TvButton(
                    if (resumable) "Resume" else "Play", onPlay,
                    down.restorableFocus(restorer, FocusKeys.button("play"), onHeroFocused),
                    icon = Icons.Default.PlayArrow, primary = true,
                )
                TvButton(
                    "More info", onInfo,
                    down.restorableFocus(restorer, FocusKeys.button("info"), onHeroFocused)
                        .onPreviewKeyEvent { e ->
                            if (heroCount > 1 && e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight) { onNextHero(); true } else false
                        },
                    icon = Icons.Default.Info,
                )
                if (heroCount > 1) {
                    Spacer(Modifier.width(FtSpacing.l))
                    PageDots(heroCount, heroIndex)
                }
            }
        }
    }
}

/**
 * A column that shows its children top to bottom only while they fit in the height it's given, then stops: a line
 * either appears whole or not at all (no squeezed or clipped text). Children are measured at their natural height.
 */
@Composable
private fun FitColumn(modifier: Modifier, spacing: Dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
        val placeables = ArrayList<Placeable>(measurables.size)
        var used = 0
        for (m in measurables) {
            val p = m.measure(loose)
            val next = used + (if (placeables.isEmpty()) 0 else gap) + p.height
            if (next > constraints.maxHeight) break
            placeables += p
            used = next
        }
        val width = (placeables.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        layout(width, used.coerceAtLeast(constraints.minHeight)) {
            var y = 0
            placeables.forEachIndexed { i, p ->
                if (i > 0) y += gap
                p.placeRelative(0, y)
                y += p.height
            }
        }
    }
}

/**
 * Detail lines for the focused title: episode name, then "S1 · E2 · 25 Dec 2026 · 62m · [TV-PG]" or
 * "2018 · 85m · Comedy, Fantasy · [PG]", then rating badges (Rotten Tomatoes, IMDb…) and progress.
 */
@Composable
private fun DetailLines(d: ItemDetail) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (d.kind == ItemKind.Episode) Text(d.title, style = TvType.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
            val parts = buildList {
                if (d.kind == ItemKind.Episode) {
                    if (d.seasonNumber != null && d.episodeNumber != null) add("S${d.seasonNumber} · E${d.episodeNumber}")
                    Format.date(d.releaseDate)?.let { add(it) }
                } else {
                    add(if (d.kind == ItemKind.Show) "Series" else (d.year?.toString() ?: "Movie"))
                    if (d.kind == ItemKind.Show) d.year?.let { add(it.toString()) }
                }
                Format.runtime(d.runtimeMin)?.let { add(it) }
                if (d.kind != ItemKind.Episode && d.genres.isNotEmpty()) add(d.genres.take(2).joinToString(", "))
            }
            Text(parts.joinToString("  ·  "), style = TvType.meta, maxLines = 1)
            d.contentRating?.takeIf { it.isNotBlank() }?.let { Badge(it, color = FtColors.TextPrimary) }
            d.progress?.takeIf { !it.watched && it.percent > 0 }?.let { p ->
                Format.remaining(p.positionMs, p.durationMs)?.let { Text("·  $it", style = TvType.meta) }
            }
            if (d.progress?.watched == true) Badge("WATCHED", color = FtColors.Accent)
        }
        val badges = RatingBadges.of(d.ratings, d.rating)
        if (badges.isNotEmpty()) RatingBadgesRow(badges, height = 16.dp, textStyle = TvType.meta)
    }
}

@Composable
private fun TitleOrLogo(card: CardFields, compact: Boolean, name: String = card.title) {
    val logo = card.images.logo
    if (logo != null) {
        AsyncImage(
            model = TmdbSize.resize(logo, TmdbSize.W500),
            contentDescription = card.title,
            contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart,
            modifier = Modifier.height(if (compact) 40.dp else 64.dp).width(300.dp),
        )
    } else {
        Text(
            name,
            style = if (compact) TvType.display.copy(fontSize = 22.sp, lineHeight = 28.sp) else TvType.hero,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The big title of the hero: an episode card ("S1 · E3 · Game of Thrones") shows its show's name. */
internal fun showName(card: Card): String =
    if (card.kind == ItemKind.Episode) card.subtitle?.split(" · ")?.takeIf { it.size >= 3 }?.drop(2)?.joinToString(" · ") ?: card.title
    else card.title

/** Second line under a card: "S2 · E4 · Woe's Hollow" (the name above it is the show's), else its subtitle. */
internal fun cardLine(card: Card): String? {
    val name = showName(card)
    return if (name == card.title) card.subtitle else listOfNotNull(card.subtitle?.removeSuffix(" · $name"), card.title).joinToString(" · ")
}

/** "Series · 2019 · ★ 8.4 · 48m left · IN LIBRARY" */
@Composable
fun MetaLine(card: CardFields, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
        val parts = buildList {
            when (card.kind) {
                ItemKind.Movie -> add("Movie")
                ItemKind.Show -> add("Series")
                ItemKind.Episode -> card.subtitle?.let { add(it) }
                ItemKind.Unknown -> Unit
            }
            if (card.kind != ItemKind.Episode) card.year?.let { add(it.toString()) }
        }
        Text(parts.joinToString("  ·  "), style = TvType.meta, maxLines = 1)
        Format.rating(card.rating)?.let {
            Text("·", style = TvType.meta)
            Text("★ $it", style = TvType.meta.copy(color = FtColors.Accent))
        }
        card.progress?.takeIf { !it.watched && it.percent > 0 }?.let { p ->
            Format.remaining(p.positionMs, p.durationMs)?.let {
                Text("·", style = TvType.meta)
                Text(it, style = TvType.meta)
            }
        }
        if (card.progress?.watched == true) Badge("WATCHED", color = FtColors.Accent)
    }
}

@Composable
private fun PageDots(count: Int, index: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            Box(
                Modifier.size(width = if (i == index) 18.dp else 6.dp, height = 6.dp).clip(CircleShape)
                    .background(if (i == index) FtColors.Accent else FtColors.TextPrimary.copy(alpha = 0.35f)),
            )
        }
    }
}

@Composable
private fun HomeRow(
    row: RowDto,
    restorer: FocusRestorer,
    active: Boolean,
    onFocused: (Card) -> Unit,
    onClick: (Card) -> Unit,
    onSeeAll: () -> Unit,
    onLongClick: ((Card) -> Unit)? = null,
    /** Adds an Edit card at the end of the row. */
    onEdit: (() -> Unit)? = null,
) {
    val style = if (row.style == RowStyle.Landscape) CardStyle.Landscape else CardStyle.Poster
    val rowState = rememberLazyListState()
    val firstKey = row.items.firstOrNull()?.let { FocusKeys.card(row.id, it.id) }
    // Once you move to another row (or the hero), this one goes back to its start, like Google TV.
    var wasActive by remember { mutableStateOf(active) }
    LaunchedEffect(active) {
        if (wasActive && !active) rowState.scrollToItem(0)
        wasActive = active
    }
    Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        Text(row.title, Modifier.padding(start = TvDims.contentStart), style = TvType.rowTitle)
        PivotScroll(pivot = TvDims.contentStart) {
            LazyRow(
                state = rowState,
                // Coming from the row above or below lands on the first card, not the one that happens to be underneath.
                modifier = Modifier
                    .focusProperties {
                        onEnter = {
                            val vertical = requestedFocusDirection == FocusDirection.Down || requestedFocusDirection == FocusDirection.Up
                            if (vertical && firstKey != null && restorer.isAttached(firstKey)) {
                                restorer.requester(firstKey).requestFocus()
                            }
                        }
                    }
                    .focusGroup(),
                contentPadding = PaddingValues(start = TvDims.contentStart, end = TvDims.safeStart, top = FtSpacing.xs, bottom = FtSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
            ) {
                itemsIndexed(row.items, key = { _, c -> c.id }) { _, card ->
                    MediaCard(
                        card = card,
                        style = style,
                        onClick = { onClick(card) },
                        focusModifier = Modifier.restorableFocus(restorer, FocusKeys.card(row.id, card.id)) { onFocused(card) },
                        onLongClick = onLongClick?.let { f -> { f(card) } },
                    )
                }
                if (row.browse != null) {
                    item(key = "see-all") {
                        ActionCard("See all", style, onSeeAll, Modifier.restorableFocus(restorer, FocusKeys.card(row.id, "see-all")))
                    }
                }
                if (onEdit != null) {
                    item(key = EDIT) {
                        ActionCard("Edit", style, onEdit, Modifier.restorableFocus(restorer, FocusKeys.card(row.id, EDIT)), Icons.Default.Edit)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionCard(label: String, style: CardStyle, onClick: () -> Unit, modifier: Modifier, icon: ImageVector? = null) {
    val width = if (style == CardStyle.Poster) FtDimens.tvPosterWidth else FtDimens.tvLandscapeWidth
    FocusCard(onClick, modifier.width(width).aspectRatio(if (style == CardStyle.Poster) FtDimens.POSTER_ASPECT else FtDimens.LANDSCAPE_ASPECT)) {
        Box(Modifier.fillMaxSize().background(FtColors.Surface), contentAlignment = Alignment.Center) {
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint = FtColors.Accent)
                Text(label, style = TvType.bodyStrong.copy(color = FtColors.Accent))
            }
        }
    }
}

@Composable
private fun HomeSkeleton() {
    Column(Modifier.fillMaxSize().padding(start = TvDims.contentStart, top = 56.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        Skeleton(Modifier.width(380.dp).height(44.dp))
        Skeleton(Modifier.width(240.dp).height(18.dp))
        Skeleton(Modifier.width(520.dp).height(54.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            Skeleton(Modifier.width(120.dp).height(40.dp))
            Skeleton(Modifier.width(140.dp).height(40.dp))
        }
        Spacer(Modifier.heightIn(min = 40.dp))
        Skeleton(Modifier.width(180.dp).height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            repeat(4) { CardSkeleton(CardStyle.Landscape) }
        }
    }
}
