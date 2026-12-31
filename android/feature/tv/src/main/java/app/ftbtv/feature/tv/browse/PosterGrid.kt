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
    LazyVerticalGrid(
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
                            if (shouldLoadMore(index, size, list)) onLoadMore()
                        },
                    )
                }
                if (list.loadingMore) fullWidth("more") { Box(Modifier.fillMaxWidth().height(64.dp), Alignment.Center) { Spinner() } }
                if (list.error != null) fullWidth("more-error") {
                    MessageState("Couldn't load more", list.error, actionLabel = "Try again", onAction = onRetry, isError = true)
                }
            }
        }
    }
}

fun LazyGridScope.fullWidth(key: String, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { Box(Modifier.fillMaxWidth().padding(vertical = FtSpacing.xs), contentAlignment = Alignment.Center) { content() } }
}
