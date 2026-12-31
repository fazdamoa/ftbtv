package app.ftbtv.desktop.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ftbtv.core.model.Card
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.PagedList
import kotlinx.coroutines.flow.distinctUntilChanged

/** How many items before the end of a paged list we ask for the next page. */
const val LOAD_MORE_THRESHOLD = 12

/** A full-width item in a grid (headers, states). */
fun LazyGridScope.fullWidth(key: String, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

/** Calls [onLoadMore] whenever the last visible item comes within [LOAD_MORE_THRESHOLD] of the end. */
@Composable
fun LoadMoreEffect(state: LazyGridState, onLoadMore: () -> Unit) {
    val load by rememberUpdatedState(onLoadMore)
    LaunchedEffect(state) {
        snapshotFlow { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) to state.layoutInfo.totalItemsCount }
            .distinctUntilChanged()
            .collect { (last, total) -> if (total > 0 && last >= total - LOAD_MORE_THRESHOLD) load() }
    }
}

/** Thin dark scrollbar on the right edge of scrolling screens (desktop convention). */
val FtScrollbarStyle = ScrollbarStyle(
    minimalHeight = 48.dp,
    thickness = 8.dp,
    shape = RoundedCornerShape(4.dp),
    hoverDurationMillis = 250,
    unhoverColor = FtColors.TextPrimary.copy(alpha = 0.16f),
    hoverColor = FtColors.TextPrimary.copy(alpha = 0.38f),
)

/**
 * Responsive, endless poster grid: column count follows the width (cards ~150–220 dp), skeletons while the first
 * page loads, error/empty states, footer spinner and retry. [header] items go above the cards (use [fullWidth]).
 */
@Composable
fun PosterGrid(
    list: PagedList<Card>,
    onOpen: (Card) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    emptyTitle: String,
    emptyMessage: String?,
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    emptyIcon: ImageVector? = null,
    errorTitle: String = "Couldn't load titles",
    tag: String = "grid",
    header: LazyGridScope.() -> Unit = {},
) {
    LoadMoreEffect(state, onLoadMore)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val minCard = (maxWidth / 9f).coerceIn(150.dp, 220.dp)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minCard),
            state = state,
            modifier = Modifier.fillMaxSize().testTag(tag),
            contentPadding = PaddingValues(start = Gutter, end = Gutter, top = FtSpacing.xl, bottom = 64.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            header()
            when {
                list.loading && list.items.isEmpty() -> items(18, key = { "sk$it" }) { CardSkeleton(CardStyle.Poster) }
                list.items.isEmpty() && list.error != null -> fullWidth("error") {
                    Box(Modifier.fillMaxWidth().padding(top = 64.dp), contentAlignment = Alignment.Center) {
                        MessageState(errorTitle, list.error, actionLabel = "Try again", onAction = onRetry, isError = true)
                    }
                }
                list.isEmpty -> fullWidth("empty") {
                    Box(Modifier.fillMaxWidth().padding(top = 64.dp), contentAlignment = Alignment.Center) {
                        MessageState(emptyTitle, emptyMessage, icon = emptyIcon)
                    }
                }
                else -> {
                    items(list.items, key = { it.id }) { card -> MediaCard(card, CardStyle.Poster, { onOpen(card) }, Modifier.fillMaxWidth()) }
                    if (list.loadingMore) fullWidth("more") {
                        Box(Modifier.fillMaxWidth().padding(FtSpacing.l), contentAlignment = Alignment.Center) { Spinner(size = 28.dp) }
                    } else if (list.error != null) fullWidth("more-error") {
                        Box(Modifier.fillMaxWidth().padding(FtSpacing.l), contentAlignment = Alignment.Center) {
                            FtButton("Couldn't load more · Try again", onRetry, compact = true)
                        }
                    }
                }
            }
        }
        VerticalScrollbar(
            rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(4.dp),
            style = FtScrollbarStyle,
        )
    }
}

/** The grid's minimum card width for a given width (exposed for tests/screens that build their own grid). */
fun gridMinCard(width: Dp): Dp = (width / 9f).coerceIn(150.dp, 220.dp)
