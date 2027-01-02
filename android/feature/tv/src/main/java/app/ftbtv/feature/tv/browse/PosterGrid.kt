package app.ftbtv.feature.tv.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import app.ftbtv.feature.tv.ui.PageScroll
import app.ftbtv.feature.tv.ui.restRow
import app.ftbtv.feature.tv.ui.restTop
import app.ftbtv.core.model.Card
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.ui.CardSkeleton
import app.ftbtv.feature.tv.ui.CardStyle
import app.ftbtv.feature.tv.ui.MediaCard
import app.ftbtv.feature.tv.ui.MessageState
import app.ftbtv.feature.tv.ui.Spinner
import app.ftbtv.feature.tv.ui.TvDims

const val GRID_COLUMNS = 6

/** Ask for the next page when focus is within this many items of the end. */
const val LOAD_MORE_THRESHOLD = 12

/** True when focusing item [index] of [size] should trigger `loadMore()`. */
fun shouldLoadMore(index: Int, size: Int, list: PagedList<*>): Boolean =
    index >= size - LOAD_MORE_THRESHOLD && !list.endReached && !list.loadingMore && !list.loading && list.error == null

/**
 * Paged poster grid used by Browse, Library and Search. [header] items span the full width (titles, filter chips).
 * Paging is driven by focus: reaching the last two rows calls [onLoadMore].
 */
@Composable
fun PosterGrid(
    list: PagedList<Card>,
    restorer: FocusRestorer,
    onOpen: (Card) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    emptyTitle: String = "Nothing here",
    emptyMessage: String? = null,
    caption: (Card) -> String? = { it.year?.toString() },
    header: LazyGridScope.() -> Unit = {},
) {
    val gridState = rememberLazyGridState()
    // Where focus is: HEADER, or the index of the focused card. The grid rests at its top for the header and the first row.
    var focusedIndex by remember { mutableIntStateOf(NO_FOCUS) }
    val focusedRow = if (focusedIndex >= 0) focusedIndex / GRID_COLUMNS else focusedIndex
    val items by rememberUpdatedState(list.items)
    val density = LocalDensity.current
    LaunchedEffect(focusedRow) {
        val key = items.getOrNull(focusedIndex)?.id
        when {
            focusedRow == NO_FOCUS -> Unit
            focusedRow <= 0 -> gridState.restTop(key, with(density) { FtSpacing.s.toPx() })
            key != null -> {
                // Items come after the header's, and how many those are only the grid knows.
                val headers = gridState.layoutInfo.visibleItemsInfo
                    .firstNotNullOfOrNull { v -> items.indexOfFirst { it.id == v.key }.takeIf { it >= 0 }?.let { v.index - it } } ?: 0
                gridState.restRow(headers + focusedIndex, with(density) { RowTop.toPx() })
            }
        }
    }
    CompositionLocalProvider(LocalHeaderFocused provides { focusedIndex = HEADER }) { PageScroll { LazyVerticalGrid(
        columns = GridCells.Fixed(GRID_COLUMNS),
        state = gridState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = TvDims.contentStart, end = TvDims.safeStart, top = 27.dp, bottom = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.l),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.xl),
    ) {
        header()
        when {
            list.loading && list.items.isEmpty() -> items(GRID_COLUMNS * 2, contentType = { "skeleton" }) {
                CardSkeleton(CardStyle.Poster, width = TvDims.gridPosterWidth)
            }
            list.error != null && list.items.isEmpty() -> fullWidth("error") {
                MessageState("Couldn't load this", list.error, actionLabel = "Try again", onAction = onRetry, isError = true)
            }
            list.isEmpty -> fullWidth("empty") { MessageState(emptyTitle, emptyMessage) }
            else -> {
                val size = list.items.size
                itemsIndexed(list.items, key = { _, c -> c.id }, contentType = { _, _ -> "card" }) { index, card ->
                    MediaCard(
                        card = card,
                        style = CardStyle.Poster,
                        onClick = { onOpen(card) },
                        width = TvDims.gridPosterWidth,
                        showTitle = true,
                        caption = caption(card),
                        focusModifier = Modifier.restorableFocus(restorer, FocusKeys.grid(card.id)) {
                            focusedIndex = index
                            if (shouldLoadMore(index, size, list)) onLoadMore()
                        },
                    )
                }
                if (list.loadingMore) fullWidth("more") { Box(Modifier.fillMaxWidth().height(64.dp), Alignment.Center) { Spinner() } }
                if (list.error != null) fullWidth("more-error", header = false) {
                    MessageState("Couldn't load more", list.error, actionLabel = "Try again", onAction = onRetry, isError = true)
                }
            }
        }
    } } }
}

/** A full-width grid item. [header]: it belongs to the top of the page, so focusing it scrolls all the way up. */
fun LazyGridScope.fullWidth(key: String, header: Boolean = true, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key) {
        val onHeaderFocused = LocalHeaderFocused.current
        Box(
            Modifier.fillMaxWidth().onFocusChanged { if (header && it.hasFocus) onHeaderFocused() }.padding(vertical = FtSpacing.xs),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

private const val NO_FOCUS = -2
private const val HEADER = -1

/** Rows below the first rest here, so the end of the row above and the start of the next one stay visible. */
private val RowTop = 140.dp

private val LocalHeaderFocused = staticCompositionLocalOf<() -> Unit> { {} }
