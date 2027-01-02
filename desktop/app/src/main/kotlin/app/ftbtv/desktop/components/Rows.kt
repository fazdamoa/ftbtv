package app.ftbtv.desktop.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.Card
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import kotlinx.coroutines.launch

/** Section heading with an optional "See all" link on the right. */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, onSeeAll: (() -> Unit)? = null, seeAllTag: String? = null, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = FtType.rowTitle.copy(fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold))
        Spacer(Modifier.weight(1f))
        trailing()
        if (onSeeAll != null) FtTextLink("See all", onSeeAll, if (seeAllTag != null) Modifier.testTag(seeAllTag) else Modifier)
    }
}

/**
 * A horizontally scrolling row: shift+wheel / trackpad scroll it natively; on hover, left/right arrow strips page it
 * by ~80% of its width. Plain wheel scrolls the page (the parent list).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ScrollRow(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    horizontalPadding: Dp = FtSpacing.xxl,
    spacing: Dp = FtSpacing.l,
    content: LazyListScope.() -> Unit,
) {
    var hovered by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box(
        modifier.fillMaxWidth()
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false },
    ) {
        LazyRow(
            state = state,
            modifier = Modifier.fillMaxWidth(),
            // Vertical room so hovered (scaled, shadowed) cards aren't clipped.
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
        fun page(sign: Int) {
            val w = state.layoutInfo.viewportSize.width
            scope.launch { state.animateScrollBy(sign * w * 0.8f, tween(450)) }
        }
        ArrowStrip(hovered && state.canScrollBackward, left = true, Modifier.align(Alignment.CenterStart)) { page(-1) }
        ArrowStrip(hovered && state.canScrollForward, left = false, Modifier.align(Alignment.CenterEnd)) { page(1) }
    }
}

@Composable
private fun ArrowStrip(visible: Boolean, left: Boolean, modifier: Modifier, onClick: () -> Unit) {
    AnimatedVisibility(visible, modifier.fillMaxHeight(), enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
        Box(
            Modifier.fillMaxHeight().width(72.dp).background(
                Brush.horizontalGradient(
                    if (left) listOf(FtColors.Background.copy(alpha = 0.92f), Color.Transparent) else listOf(Color.Transparent, FtColors.Background.copy(alpha = 0.92f)),
                ),
            ),
            contentAlignment = if (left) Alignment.CenterStart else Alignment.CenterEnd,
        ) {
            FtIconButton(
                if (left) FtIcons.ChevronLeft else FtIcons.ChevronRight,
                if (left) "Scroll left" else "Scroll right",
                onClick,
                Modifier.padding(horizontal = FtSpacing.s),
                size = 44.dp,
                background = FtColors.SurfaceHighlight.copy(alpha = 0.92f),
                tooltip = null,
            )
        }
    }
}

/** A titled row of media cards ("See all" when [onSeeAll] is set). */
@Composable
fun MediaRow(
    title: String,
    cards: List<Card>,
    style: CardStyle,
    sizes: CardSizes,
    onClick: (Card) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = FtSpacing.xxl,
    onSeeAll: (() -> Unit)? = null,
    playOverlay: Boolean = false,
    menuFor: (Card) -> List<CardMenuItem> = { emptyList() },
    tag: String = "row",
    /** On the right of the heading. */
    trailing: @Composable () -> Unit = {},
) {
    Column(modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
        SectionHeader(title, Modifier.padding(horizontal = horizontalPadding), onSeeAll, seeAllTag = "$tag.seeAll", trailing = trailing)
        ScrollRow(horizontalPadding = horizontalPadding) {
            items(cards, key = { it.id }) { card ->
                MediaCard(card, style, { onClick(card) }, Modifier.width(sizes.of(style)), playOverlay = playOverlay, menu = menuFor(card))
            }
        }
    }
}

/** Loading placeholder for a [MediaRow]. */
@Composable
fun MediaRowSkeleton(style: CardStyle, sizes: CardSizes, horizontalPadding: Dp = FtSpacing.xxl, count: Int = 8) {
    Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        Skeleton(Modifier.padding(horizontal = horizontalPadding).width(180.dp).height(20.dp))
        Row(
            Modifier.fillMaxWidth().clipToBounds().wrapContentWidth(Alignment.Start, unbounded = true)
                .padding(horizontal = horizontalPadding).padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(FtSpacing.l),
        ) {
            repeat(count) { CardSkeleton(style, Modifier.width(sizes.of(style))) }
        }
    }
}
