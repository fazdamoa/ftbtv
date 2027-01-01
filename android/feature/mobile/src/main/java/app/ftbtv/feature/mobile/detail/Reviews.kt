package app.ftbtv.feature.mobile.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.Ratings
import app.ftbtv.core.model.Review
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ReviewAvatar
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import java.time.Instant

/** "Reviews": a snapping horizontal row of cards; tapping one opens the full review ([onOpen] → bottom sheet). */
@Composable
fun ReviewsSection(reviews: List<Review>, onOpen: (Int) -> Unit, ratings: Ratings? = null, now: Instant = Instant.now()) {
    Column(Modifier.padding(top = FtSpacing.xl), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        Row(Modifier.padding(horizontal = FtSpacing.l), verticalAlignment = Alignment.Bottom) {
            Text("Reviews", style = FtType.rowTitle)
            Spacer(Modifier.width(FtSpacing.s))
            Text("from TMDB members", style = FtType.caption, modifier = Modifier.padding(bottom = 2.dp))
        }
        Format.tomatoCounts(ratings)?.let { Text(it, Modifier.padding(horizontal = FtSpacing.l), style = FtType.label) }
        val state = rememberLazyListState()
        LazyRow(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
            contentPadding = PaddingValues(horizontal = FtSpacing.l),
            horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
        ) {
            itemsIndexed(reviews, key = { i, _ -> "review$i" }) { i, r -> ReviewCard(r, { onOpen(i) }, now) }
        }
    }
}

@Composable
private fun ReviewCard(review: Review, onClick: () -> Unit, now: Instant) {
    Column(
        Modifier.width(288.dp).height(204.dp).clip(FtShapes.cardLarge).background(FtColors.SurfaceRaised)
            .border(1.dp, FtColors.Outline.copy(alpha = 0.5f), FtShapes.cardLarge)
            .clickable(onClick = onClick).padding(FtSpacing.l),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
    ) {
        ReviewHeader(review, 36, now)
        Text(
            review.content, style = FtType.body.copy(color = FtColors.TextPrimary.copy(alpha = 0.82f), fontSize = 13.sp, lineHeight = 19.sp),
            maxLines = 6, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReviewHeader(review: Review, avatar: Int, now: Instant, large: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ReviewAvatar(review, avatar.dp)
        Spacer(Modifier.width(FtSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(review.author, style = if (large) FtType.title else FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Format.relativeDate(review.createdAt, now)?.let { Text(it, style = FtType.caption) }
        }
        Format.reviewScore(review.rating)?.let {
            Box(Modifier.clip(FtShapes.chip).background(FtColors.Accent.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                Text(it, style = FtType.label.copy(color = FtColors.Accent))
            }
        }
    }
}

/** The full review (bottom-sheet body). */
@Composable
fun ReviewSheetContent(review: Review, title: String, modifier: Modifier = Modifier, now: Instant = Instant.now()) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = FtSpacing.xl).padding(bottom = FtSpacing.xxl)) {
        Text("REVIEW OF ${title.uppercase()}", style = FtType.badge.copy(color = FtColors.Accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(FtSpacing.m))
        ReviewHeader(review, 48, now, large = true)
        Spacer(Modifier.height(FtSpacing.l))
        Text(review.content, style = FtType.body.copy(color = FtColors.TextPrimary.copy(alpha = 0.92f), fontSize = 15.sp, lineHeight = 23.sp))
        Spacer(Modifier.height(FtSpacing.l))
        Text("Review from TMDB", style = FtType.caption)
    }
}
