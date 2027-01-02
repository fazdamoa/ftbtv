package app.ftbtv.feature.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/**
 * Scroll-on-focus behaviour that keeps the focused element at a fixed position ([pivot] from the start/top of the
 * list), like Google TV: the eye stays in one place and the content moves. Lists can't scroll past their
 * ends, so the first and last items still sit naturally.
 */
@OptIn(ExperimentalFoundationApi::class)
class PivotBringIntoViewSpec(private val pivotPx: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - pivotPx
}

/** Provides a [PivotBringIntoViewSpec] to [content] (a LazyRow/LazyColumn). Nested lists should re-provide their own. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PivotScroll(pivot: Dp, content: @Composable () -> Unit) {
    val px = with(LocalDensity.current) { pivot.toPx() }
    val spec = remember(px) { PivotBringIntoViewSpec(px) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

@OptIn(ExperimentalFoundationApi::class)
private object NoScrollOnFocus : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Turns off scroll-on-focus for [content] (a page's LazyColumn or grid), so the page alone decides where it rests: see
 * [restSection] and [restRow]. Two scrolls started by one key press cancel each other, and then the page stops halfway.
 * Rows inside still need their own [PivotScroll].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PageScroll(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides NoScrollOnFocus, content = content)
}

private const val FIND_FRAMES = 12

/**
 * Scrolls so that section [index] ends [bottomMarginPx] above the bottom of the screen, or to the top of the page for the
 * first section. The same place whether you come from above or below.
 */
suspend fun LazyListState.restSection(index: Int, bottomMarginPx: Float) {
    if (index == 0) return animateScrollToItem(0)
    fun find() = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (find() == null) {
        // Focus can land on a section that's still off screen. Bring its edge in first; its height is known after that.
        val below = index > (layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0)
        scrollToItem(index, if (below) 1 - layoutInfo.viewportSize.height else 0)
    }
    val item = find() ?: return
    animateScrollBy(item.offset + item.size - (layoutInfo.viewportEndOffset - bottomMarginPx))
}

/** Scrolls so that the row with grid item [index] starts [topPx] below the top of the screen. */
suspend fun LazyGridState.restRow(index: Int, topPx: Float) {
    for (frame in 1..FIND_FRAMES) if (layoutInfo.visibleItemsInfo.isEmpty()) withFrameNanos { } // not laid out yet
    fun find() = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (find() == null) {
        // Focus can land on a row that's still off screen: bring it in first (three quarters down, clear of the
        // grid's padding).
        val below = index > (layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0)
        scrollToItem(index, if (below) -layoutInfo.viewportSize.height * 3 / 4 else 0)
    }
    val item = find() ?: return
    animateScrollBy(item.offset.y - topPx)
}

/** Back to the top of the grid; if item [key] doesn't fit on the screen from there, just far enough down to show it. */
suspend fun LazyGridState.restTop(key: Any?, bottomMarginPx: Float) {
    animateScrollToItem(0)
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
    val hidden = item.offset.y + item.size.height - (info.viewportEndOffset - bottomMarginPx)
    if (hidden > 0) animateScrollBy(hidden)
}
