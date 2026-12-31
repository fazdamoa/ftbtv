package app.ftbtv.core.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.AudienceState
import app.ftbtv.core.model.Ratings
import app.ftbtv.core.model.TomatometerState
import app.ftbtv.core.ui.theme.FtColors
import java.util.Locale

/** Metacritic's colour bands: green ≥ 61, yellow 40–60, red < 40. */
enum class MetacriticTier { Favorable, Mixed, Unfavorable }

/** One badge in the ratings row. */
@Immutable
sealed interface RatingBadge {
    val description: String

    data class Tomatometer(val percent: Int, val fresh: Boolean) : RatingBadge {
        override val description get() = "Rotten Tomatoes critics $percent%, ${if (fresh) "fresh" else "rotten"}"
    }

    data class Audience(val percent: Int, val upright: Boolean) : RatingBadge {
        override val description get() = "Rotten Tomatoes audience $percent%"
    }

    data class Imdb(val score: Double) : RatingBadge {
        override val description get() = "IMDb ${RatingBadges.oneDecimal(score)}"
    }

    data class Metacritic(val score: Int, val tier: MetacriticTier) : RatingBadge {
        override val description get() = "Metacritic $score"
    }

    data class Tmdb(val score: Double) : RatingBadge {
        override val description get() = "TMDB ${RatingBadges.oneDecimal(score)}"
    }
}

/** Pure mapping from the contract's [Ratings] to badges (unit-tested). */
object RatingBadges {
    const val FRESH_THRESHOLD = 60

    fun metacriticTier(score: Int): MetacriticTier = when {
        score >= 61 -> MetacriticTier.Favorable
        score >= 40 -> MetacriticTier.Mixed
        else -> MetacriticTier.Unfavorable
    }

    /**
     * Badges in display order (RT critics, RT audience, IMDb, Metacritic). Missing values are skipped. TMDB is shown
     * only when nothing else is known, from [Ratings.tmdb] or else [fallbackTmdb] (the item's own `rating`).
     * Fresh/upright come from the server's state, or the 60 % threshold when it sent none.
     */
    fun of(ratings: Ratings?, fallbackTmdb: Double? = null): List<RatingBadge> {
        val list = buildList {
            ratings?.tomatometer?.takeIf { it in 0..100 }?.let { p ->
                val fresh = when (ratings.tomatometerState) {
                    TomatometerState.Fresh -> true
                    TomatometerState.Rotten -> false
                    null -> p >= FRESH_THRESHOLD
                }
                add(RatingBadge.Tomatometer(p, fresh))
            }
            ratings?.audienceScore?.takeIf { it in 0..100 }?.let { p ->
                val upright = when (ratings.audienceState) {
                    AudienceState.Upright -> true
                    AudienceState.Spilled -> false
                    null -> p >= FRESH_THRESHOLD
                }
                add(RatingBadge.Audience(p, upright))
            }
            ratings?.imdb?.takeIf { it > 0 }?.let { add(RatingBadge.Imdb(it)) }
            ratings?.metacritic?.takeIf { it in 0..100 }?.let { add(RatingBadge.Metacritic(it, metacriticTier(it))) }
        }
        if (list.isNotEmpty()) return list
        return listOfNotNull((ratings?.tmdb ?: fallbackTmdb)?.takeIf { it > 0 }?.let { RatingBadge.Tmdb(it) })
    }

    fun oneDecimal(x: Double): String = String.format(Locale.US, "%.1f", x)

    // Brand-neutral colours, tuned for the dark UI.
    val ImdbYellow = Color(0xFFF5C518)
    val McGreen = Color(0xFF54B848)
    val McYellow = Color(0xFFF7C431)
    val McRed = Color(0xFFE5484D)
    val TmdbTeal = Color(0xFF3BC4B0)

    fun metacriticColor(tier: MetacriticTier): Color = when (tier) {
        MetacriticTier.Favorable -> McGreen
        MetacriticTier.Mixed -> McYellow
        MetacriticTier.Unfavorable -> McRed
    }
}

/**
 * The ratings row: small drawn icons + scores. [height] is the icon size (text follows [textStyle]). Draws nothing
 * when [badges] is empty.
 */
@Composable
fun RatingBadgesRow(
    badges: List<RatingBadge>,
    modifier: Modifier = Modifier,
    height: Dp = 18.dp,
    textStyle: TextStyle = TextStyle(color = FtColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    spacing: Dp = 14.dp,
) {
    if (badges.isEmpty()) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(spacing), verticalAlignment = Alignment.CenterVertically) {
        badges.forEach { b -> RatingBadgeView(b, height, textStyle) }
    }
}

@Composable
private fun RatingBadgeView(badge: RatingBadge, height: Dp, textStyle: TextStyle) {
    Row(
        Modifier.semantics(mergeDescendants = true) { contentDescription = badge.description },
        horizontalArrangement = Arrangement.spacedBy(height * 0.3f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (badge) {
            is RatingBadge.Tomatometer -> {
                Image(if (badge.fresh) RatingIcons.FreshTomato else RatingIcons.RottenSplat, null, Modifier.size(height))
                BasicText("${badge.percent}%", style = textStyle)
            }
            is RatingBadge.Audience -> {
                Image(if (badge.upright) RatingIcons.PopcornUpright else RatingIcons.PopcornSpilled, null, Modifier.size(height))
                BasicText("${badge.percent}%", style = textStyle)
            }
            is RatingBadge.Imdb -> {
                Mark("IMDb", RatingBadges.ImdbYellow, Color.Black, height)
                BasicText(RatingBadges.oneDecimal(badge.score), style = textStyle)
            }
            is RatingBadge.Metacritic -> {
                val bg = RatingBadges.metacriticColor(badge.tier)
                Box(
                    Modifier.height(height).widthIn(min = height).clip(RoundedCornerShape(height * 0.18f)).background(bg)
                        .padding(horizontal = height * 0.12f),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        "${badge.score}",
                        style = textStyle.copy(
                            color = if (badge.tier == MetacriticTier.Mixed) Color.Black else Color.White,
                            fontSize = textStyle.fontSize * 0.92f, fontWeight = FontWeight.Black, textAlign = TextAlign.Center,
                        ),
                    )
                }
            }
            is RatingBadge.Tmdb -> {
                Mark("TMDB", RatingBadges.TmdbTeal, Color(0xFF0D2530), height)
                BasicText(RatingBadges.oneDecimal(badge.score), style = textStyle)
            }
        }
    }
}

/** A small filled word-mark (e.g. "IMDb") in our own type, not the services' artwork. */
@Composable
private fun Mark(text: String, bg: Color, fg: Color, height: Dp) {
    Box(
        Modifier.height(height).clip(RoundedCornerShape(height * 0.2f)).background(bg).padding(horizontal = height * 0.22f),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = TextStyle(color = fg, fontSize = (height.value * 0.56f).sp, fontWeight = FontWeight.Black, letterSpacing = (-0.2).sp))
    }
}

/** Rating icons drawn for ftbtv (24×24 viewport): a fresh tomato, a rotten splat, upright and spilled popcorn. */
object RatingIcons {
    private val TomatoRed = Color(0xFFE8452C)
    private val LeafGreen = Color(0xFF3FA34D)
    private val SplatGreen = Color(0xFF8BC34A)
    private val Popcorn = Color(0xFFFFD866)
    private val BucketWhite = Color(0xFFF7F3EA)

    private fun ImageVector.Builder.fill(color: Color, d: String, alpha: Float = 1f) =
        addPath(pathData = addPathNodes(d), fill = SolidColor(color), fillAlpha = alpha)

    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r},${cy}a$r,$r 0 1,0 ${2 * r},0a$r,$r 0 1,0 ${-2 * r},0z"

    private fun builder(name: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)

    val FreshTomato: ImageVector by lazy {
        builder("FreshTomato")
            .fill(TomatoRed, "M12,6.6c-4.9,0 -8.8,3.4 -8.8,7.8S7.1,22.2 12,22.2s8.8,-3.4 8.8,-7.8S16.9,6.6 12,6.6z")
            .fill(Color.White, "M6.6,13.4c0.3,-2.1 1.8,-3.6 3.6,-4.1c-0.7,1.1 -1.1,2.6 -1,4c-0.9,0.7 -1.9,0.7 -2.6,0.1z", alpha = 0.45f)
            .fill(LeafGreen, "M6.2,7.6L9.9,7.3L8.7,4.3L11.9,6.3L13.6,3.4L14.4,6.6L17.9,5.7L15.6,7.9L18.3,9.6L14.6,9.6L12,11.2L9.5,9.5L6.2,7.6z")
            .build()
    }

    val RottenSplat: ImageVector by lazy {
        builder("RottenSplat")
            .fill(
                SplatGreen,
                "M12,4.2c1.1,0 1.3,1.8 2.2,2.1c0.9,0.3 2.3,-1 3.1,-0.3c0.8,0.7 -0.4,2.2 0,3.1c0.4,0.9 2.5,1 2.7,2c0.2,1 -1.6,1.6 " +
                    "-1.6,2.6c0,1 1.8,1.8 1.4,2.8c-0.4,1 -2.3,0.5 -3,1.3c-0.7,0.8 0.1,2.6 -0.8,3.2c-0.9,0.5 -2,-1 -3,-1c-1,0 -1.8,1.8 " +
                    "-2.8,1.5c-1,-0.3 -0.8,-2.2 -1.6,-2.9c-0.8,-0.7 -2.7,-0.1 -3.1,-1c-0.4,-0.9 1.2,-2 1,-3c-0.2,-1 -2.3,-1.4 -2.2,-2.4" +
                    "c0.1,-1 2.2,-1.1 2.6,-2c0.4,-0.9 -0.7,-2.6 0.1,-3.2c0.8,-0.6 2.2,0.6 3.1,0.3c1,-0.3 1,-2.1 1.9,-2.1z",
            )
            .fill(SplatGreen, circle(3.6f, 5.6f, 1.1f))
            .fill(SplatGreen, circle(20.7f, 4.8f, 0.8f))
            .fill(SplatGreen, circle(3.2f, 19.4f, 0.8f))
            .fill(SplatGreen, circle(21.1f, 20.6f, 1.0f))
            .build()
    }

    private fun ImageVector.Builder.bucket(stripe: Color): ImageVector.Builder = this
        .fill(Popcorn, circle(7.6f, 9.4f, 2.4f))
        .fill(Popcorn, circle(10.6f, 7.4f, 2.6f))
        .fill(Popcorn, circle(14.0f, 7.5f, 2.6f))
        .fill(Popcorn, circle(16.7f, 9.5f, 2.3f))
        .fill(Popcorn, circle(12.2f, 5.0f, 2.3f))
        .fill(BucketWhite, "M5.2,10.2L18.8,10.2L17,22.2L7,22.2z")
        .fill(stripe, "M7.2,10.2L9.2,10.2L9.9,22.2L8.6,22.2z")
        .fill(stripe, "M11.0,10.2L13.0,10.2L12.65,22.2L11.35,22.2z")
        .fill(stripe, "M14.8,10.2L16.8,10.2L15.4,22.2L14.1,22.2z")

    val PopcornUpright: ImageVector by lazy { builder("PopcornUpright").bucket(TomatoRed).build() }

    /** The bucket lies on its side (mouth to the left) with kernels spilled in front of it. */
    val PopcornSpilled: ImageVector by lazy {
        val b = builder("PopcornSpilled")
        b.addGroup(rotate = -90f, pivotX = 12f, pivotY = 16f, translationX = 3.4f, translationY = -1.4f)
        b.fill(BucketWhite, "M5.2,10.2L18.8,10.2L17,22.2L7,22.2z")
        b.fill(SplatGreen, "M7.2,10.2L9.2,10.2L9.9,22.2L8.6,22.2z")
        b.fill(SplatGreen, "M11.0,10.2L13.0,10.2L12.65,22.2L11.35,22.2z")
        b.fill(SplatGreen, "M14.8,10.2L16.8,10.2L15.4,22.2L14.1,22.2z")
        b.clearGroup()
        b.fill(Popcorn, circle(6.0f, 17.2f, 2.1f))
        b.fill(Popcorn, circle(3.2f, 20.6f, 1.7f))
        b.fill(Popcorn, circle(7.4f, 21.0f, 1.6f))
        b.fill(Popcorn, circle(3.0f, 14.6f, 1.4f))
        b.build()
    }
}
