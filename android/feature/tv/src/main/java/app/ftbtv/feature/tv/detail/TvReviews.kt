package app.ftbtv.feature.tv.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import app.ftbtv.core.model.Ratings
import app.ftbtv.core.model.Review
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ReviewAvatar
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.focus.tryFocus
import app.ftbtv.feature.tv.ui.PivotScroll
import app.ftbtv.feature.tv.ui.TvColors
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvType
import kotlinx.coroutines.launch
import java.time.Instant

object ReviewKeys {
    fun card(index: Int) = "review:$index"
}

private val ReviewCardWidth = 340.dp
private val ReviewCardHeight = 214.dp

/** "Reviews" row: focusable cards (avatar, author, ★ x/10, relative date, ~6-line excerpt). Select opens [onOpen]. */
@Composable
fun ReviewsRow(reviews: List<Review>, onOpen: (Int) -> Unit, restorer: FocusRestorer, modifier: Modifier = Modifier, ratings: Ratings? = null, now: Instant = Instant.now()) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        Row(Modifier.padding(start = TvDims.safeStart), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            Text("Reviews", style = TvType.rowTitle)
            Text("from TMDB members", style = TvType.caption, modifier = Modifier.padding(bottom = 2.dp))
        }
        Format.tomatoCounts(ratings)?.let { Text(it, Modifier.padding(start = TvDims.safeStart), style = TvType.label) }
        PivotScroll(pivot = TvDims.safeStart) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = TvDims.safeStart, vertical = FtSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(FtSpacing.l),
            ) {
                items(reviews.size, key = { "review$it" }) { i ->
                    ReviewCard(reviews[i], { onOpen(i) }, Modifier.restorableFocus(restorer, ReviewKeys.card(i)), now)
                }
            }
        }
    }
}

@Composable
private fun ReviewCard(review: Review, onClick: () -> Unit, modifier: Modifier, now: Instant) {
    Surface(
        onClick = onClick,
        modifier = modifier.width(ReviewCardWidth).height(ReviewCardHeight),
        shape = ClickableSurfaceDefaults.shape(FtShapes.cardLarge),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = FtColors.SurfaceRaised.copy(alpha = 0.92f),
            contentColor = FtColors.TextPrimary,
            focusedContainerColor = FtColors.SurfaceHighlight,
            focusedContentColor = FtColors.TextPrimary,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, FtColors.Outline.copy(alpha = 0.6f)), shape = FtShapes.cardLarge),
            focusedBorder = Border(BorderStroke(3.dp, TvColors.FocusFill), shape = FtShapes.cardLarge),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Column(Modifier.fillMaxSize().padding(FtSpacing.l), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            ReviewHeader(review, avatar = 38, now = now)
            Text(
                review.content, style = TvType.body,
                maxLines = 6, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReviewHeader(review: Review, avatar: Int, now: Instant, big: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        ReviewAvatar(review, avatar.dp)
        Column(Modifier.weight(1f)) {
            Text(review.author, style = if (big) TvType.title else TvType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Format.relativeDate(review.createdAt, now)?.let { Text(it, style = TvType.caption) }
        }
        Format.reviewScore(review.rating)?.let {
            Box(Modifier.clip(FtShapes.chip).background(FtColors.Accent.copy(alpha = 0.16f)).padding(horizontal = FtSpacing.s, vertical = FtSpacing.xxs)) {
                Text(it, style = (if (big) TvType.bodyStrong else TvType.label).copy(color = FtColors.Accent))
            }
        }
    }
}

/**
 * Full review, readable from the sofa: a wide right-hand panel; Up/Down scroll the text, Left/Right switch to the
 * previous/next review, Back closes (handled by the caller).
 */
@Composable
fun ReviewPanel(
    reviews: List<Review>,
    index: Int,
    title: String,
    onIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    now: Instant = Instant.now(),
) {
    val review = reviews.getOrNull(index) ?: return
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val step = with(LocalDensity.current) { 140.dp.toPx() }
    LaunchedEffect(index) { scroll.scrollTo(0); focus.tryFocus() }

    Box(modifier.fillMaxSize().background(TvColors.PanelScrim)) {
        Surface(
            modifier = Modifier.align(Alignment.CenterEnd).width(600.dp).fillMaxSize(),
            colors = SurfaceDefaults.colors(containerColor = TvColors.Panel),
            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
        ) {
            Column(Modifier.fillMaxSize().padding(start = FtSpacing.xxl, end = FtSpacing.xxl, top = FtSpacing.xxl, bottom = FtSpacing.xl)) {
                Text("REVIEW OF ${title.uppercase()}", style = TvType.badge.copy(color = FtColors.Accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(FtSpacing.m))
                ReviewHeader(review, avatar = 52, now = now, big = true)
                Spacer(Modifier.height(FtSpacing.l))
                Box(
                    Modifier.fillMaxWidth().weight(1f)
                        .focusRequester(focus)
                        .onFocusChanged { focused = it.isFocused }
                        .onKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                            when (e.key) {
                                Key.DirectionDown -> { scope.launch { scroll.animateScrollBy(step) }; true }
                                Key.DirectionUp -> { scope.launch { scroll.animateScrollBy(-step) }; true }
                                Key.DirectionLeft -> { if (index > 0) onIndex(index - 1); true }
                                Key.DirectionRight -> { if (index < reviews.lastIndex) onIndex(index + 1); true }
                                else -> false
                            }
                        }
                        .focusable(),
                ) {
                    Text(
                        review.content,
                        Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = FtSpacing.m, bottom = FtSpacing.xl),
                        style = TvType.body.copy(color = FtColors.TextPrimary, fontSize = 15.sp, lineHeight = 24.sp),
                    )
                    if (scroll.maxValue > 0 && scroll.value < scroll.maxValue) {
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp).background(Brush.verticalGradient(listOf(Color.Transparent, TvColors.Panel))))
                    }
                }
                Spacer(Modifier.height(FtSpacing.m))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
                    if (scroll.maxValue > 0) KeyHint("▲ ▼", "Scroll")
                    if (reviews.size > 1) KeyHint("◀ ▶", "Review ${index + 1} of ${reviews.size}")
                    KeyHint("BACK", "Close")
                }
            }
        }
    }
}

@Composable
private fun KeyHint(key: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
        Box(Modifier.clip(RoundedCornerShape(4.dp)).border(1.dp, FtColors.Outline, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp)) {
            Text(key, style = TvType.badge.copy(color = FtColors.TextSecondary))
        }
        Text(label, style = TvType.caption)
    }
}

