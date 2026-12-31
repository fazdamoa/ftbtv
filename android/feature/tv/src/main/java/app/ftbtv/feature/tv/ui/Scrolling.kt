package app.ftbtv.feature.tv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Scroll-on-focus behaviour that keeps the focused element at a fixed position ([pivot] from the start/top of the
 * list), like Google TV: the eye stays in one place and the content moves. Lists can't scroll past their
 * ends, so the first and last items still sit naturally.
 */
@OptIn(ExperimentalFoundationApi::class)
class PivotBringIntoViewSpec(
    private val pivotPx: Float,
    private val onlyWhenNeeded: Boolean = false,
    private val bottomMarginPx: Float = 0f,
) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (onlyWhenNeeded) {
            // Vertical page lists: leave fully visible elements alone (no jump when moving between header buttons),
            // and bring one below the fold up just far enough to clear [bottomMarginPx] (room for card labels), so
            // the top of the page stays on screen.
            val end = containerSize - bottomMarginPx
            if (offset >= 0f && offset + size <= end) return 0f
            if (offset >= 0f && size <= end - pivotPx) return offset + size - end
        }
        return offset - pivotPx
    }
}

/** Provides a [PivotBringIntoViewSpec] to [content] (a LazyRow/LazyColumn). Nested lists should re-provide their own. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PivotScroll(pivot: Dp, onlyWhenNeeded: Boolean = false, bottomMargin: Dp = 0.dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val px = with(density) { pivot.toPx() }
    val marginPx = with(density) { bottomMargin.toPx() }
    val spec = remember(px, onlyWhenNeeded, marginPx) { PivotBringIntoViewSpec(px, onlyWhenNeeded, marginPx) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}
