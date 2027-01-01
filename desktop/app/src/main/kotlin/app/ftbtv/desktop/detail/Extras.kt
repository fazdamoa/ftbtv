package app.ftbtv.desktop.detail

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.Person
import app.ftbtv.core.model.Ratings
import app.ftbtv.core.model.Review
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ReviewAvatar
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.desktop.components.Gutter
import app.ftbtv.desktop.components.ScrollRow
import app.ftbtv.desktop.components.SectionHeader
import app.ftbtv.desktop.components.SidePanel
import app.ftbtv.desktop.components.focusRing
import app.ftbtv.desktop.components.ftClickable
import app.ftbtv.desktop.components.rememberHoverFocus
import app.ftbtv.desktop.components.rememberSource

fun initials(name: String): String = name.split(' ').filter { it.isNotBlank() }.let { parts ->
    (parts.firstOrNull()?.take(1).orEmpty() + (if (parts.size > 1) parts.last().take(1) else "")).uppercase()
}

@Composable
internal fun CastRow(cast: List<Person>, onPerson: (Person) -> Unit = {}) {
    Column(Modifier.testTag("detail.cast"), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
        SectionHeader("Cast", Modifier.padding(horizontal = Gutter))
        ScrollRow(horizontalPadding = Gutter, spacing = FtSpacing.l) {
            items(cast.size, key = { "cast$it" }) { i ->
                val p = cast[i]
                val source = rememberSource()
                val hf = rememberHoverFocus(source)
                val click = Modifier.ftClickable(source, enabled = p.id != null, onClickLabel = p.name) { onPerson(p) }
                Column(
                    Modifier.width(120.dp).testTag("cast:$i").then(click),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FtSpacing.s),
                ) {
                    val ring = if (hf.active && p.id != null) Modifier.border(2.dp, FtColors.Accent, CircleShape) else Modifier
                    Box(Modifier.size(104.dp).clip(CircleShape).background(FtColors.SurfaceHighlight).then(ring), contentAlignment = Alignment.Center) {
                        if (p.image != null) FtImage(TmdbSize.resize(p.image, TmdbSize.W185), p.name, Modifier.fillMaxSize())
                        else Text(initials(p.name), style = FtType.title.copy(color = FtColors.TextSecondary))
                    }
                    Text(p.name, style = FtType.bodyStrong.copy(fontSize = 13.sp, color = if (hf.active && p.id != null) FtColors.Accent else FtColors.TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    p.character?.let { Text(it, style = FtType.caption.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
                }
            }
        }
    }
}

@Composable
internal fun ReviewsRow(reviews: List<Review>, ratings: Ratings?, onOpen: (Int) -> Unit) {
    Column(Modifier.testTag("detail.reviews"), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
        SectionHeader("Reviews", Modifier.padding(horizontal = Gutter), onSeeAll = { onOpen(0) }, seeAllTag = "reviews.seeAll")
        Format.tomatoCounts(ratings)?.let { Text(it, Modifier.padding(horizontal = Gutter), style = FtType.label.copy(fontSize = 13.sp)) }
        ScrollRow(horizontalPadding = Gutter, spacing = FtSpacing.l) {
            items(reviews.size, key = { "review$it" }) { i -> ReviewCard(reviews[i]) { onOpen(i) } }
        }
    }
}

@Composable
private fun ReviewHeader(r: Review) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        ReviewAvatar(r, 38.dp)
        Column(Modifier.weight(1f)) {
            Text(r.author, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(Format.relativeDate(r.createdAt), r.source.uppercase().takeIf { it.isNotBlank() }).joinToString("  ·  ")
            if (meta.isNotEmpty()) Text(meta, style = FtType.caption)
        }
        Format.reviewScore(r.rating)?.let { Text(it, style = FtType.label.copy(fontSize = 13.sp, color = FtColors.Accent, fontWeight = FontWeight.Bold)) }
    }
}

@Composable
private fun ReviewCard(r: Review, onClick: () -> Unit) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val shape = RoundedCornerShape(12.dp)
    val bg by animateColorAsState(if (hf.active) FtColors.SurfaceHighlight else FtColors.SurfaceRaised)
    Column(
        Modifier.width(380.dp).height(208.dp).clip(shape).background(bg)
            .then(if (hf.active) Modifier.border(2.dp, FtColors.Accent, shape) else Modifier.border(1.dp, FtColors.Outline, shape))
            .focusRing(hf.focused, shape)
            .ftClickable(source, onClickLabel = "Read review", onClick = onClick).padding(FtSpacing.l),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
    ) {
        ReviewHeader(r)
        Text(r.content, style = FtType.body.copy(fontSize = 14.sp, lineHeight = 21.sp, color = FtColors.TextPrimary.copy(alpha = 0.82f)), maxLines = 5, overflow = TextOverflow.Ellipsis)
    }
}

/** All reviews, full text, starting at [index] (highlighted). */
@Composable
internal fun ReviewsPanel(reviews: List<Review>, index: Int, title: String, onClose: () -> Unit) {
    SidePanel("Reviews", onClose, subtitle = title, width = 600.dp, tag = "reviews.panel") {
        val list = rememberLazyListState(initialFirstVisibleItemIndex = index.coerceIn(0, (reviews.size - 1).coerceAtLeast(0)))
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(end = FtSpacing.xs, bottom = FtSpacing.xxl), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            itemsIndexed(reviews, key = { i, _ -> "r$i" }) { i, r ->
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier.fillMaxWidth().clip(shape).background(FtColors.SurfaceRaised)
                        .then(if (i == index) Modifier.border(1.dp, FtColors.Accent.copy(alpha = 0.6f), shape) else Modifier)
                        .padding(FtSpacing.l),
                    verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
                ) {
                    ReviewHeader(r)
                    Text(r.content, style = FtType.body.copy(fontSize = 14.5.sp, lineHeight = 22.sp, color = FtColors.TextPrimary.copy(alpha = 0.88f)))
                }
            }
        }
    }
}
