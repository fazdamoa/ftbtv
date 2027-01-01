package app.ftbtv.core.ui

import androidx.media3.ui.CaptionStyleCompat
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.SubtitleBackground
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitleEdge
import app.ftbtv.core.data.settings.SubtitlePosition
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.model.AudienceState
import app.ftbtv.core.model.Ratings
import app.ftbtv.core.model.TomatometerState
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.MetacriticTier
import app.ftbtv.core.ui.components.RatingBadge
import app.ftbtv.core.ui.components.RatingBadges
import app.ftbtv.core.ui.components.SubtitleStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SubtitleStyleMappingTest {

    @Test fun defaults_whiteOutline_noBox_medium_normal_regular() {
        val d = AppSettings().subtitleStyle
        assertEquals(SubtitleStyle(SubtitleSize.Medium, SubtitleColor.White, SubtitleBackground.None, SubtitleEdge.Outline, SubtitlePosition.Normal, false), d)
        val spec = SubtitleStyles.spec(d, tv = true)
        assertEquals(0xFFFFFFFF.toInt(), spec.foregroundColor)
        assertEquals(0, spec.backgroundColor) // no box
        assertEquals(0, spec.windowColor)
        assertEquals(CaptionStyleCompat.EDGE_TYPE_OUTLINE, spec.edgeType)
        assertEquals(0xFF000000.toInt(), spec.edgeColor)
        assertFalse(spec.bold)
        assertEquals(0.053f, spec.textSizeFraction, 1e-6f)
        assertEquals(0.08f, spec.bottomPaddingFraction, 1e-6f)
        assertEquals("Medium · White · Outline", d.summary)
    }

    @Test fun sizes_tvAndPhone() {
        val tv = SubtitleSize.entries.map { SubtitleStyles.textSize(it, tv = true) }
        assertEquals(listOf(0.045f, 0.053f, 0.062f, 0.075f), tv)
        val phone = SubtitleSize.entries.map { SubtitleStyles.textSize(it, tv = false) }
        phone.zip(tv).forEach { (p, t) -> assertTrue("phone is slightly larger", p > t && p < t * 1.2f) }
    }

    @Test fun everyOption_mapsToCaptionValues() {
        val s = SubtitleStyle(SubtitleSize.ExtraLarge, SubtitleColor.Yellow, SubtitleBackground.SemiTransparent, SubtitleEdge.DropShadow, SubtitlePosition.High, bold = true)
        val spec = SubtitleStyles.spec(s, tv = false)
        assertEquals(SubtitleStyles.YELLOW, spec.foregroundColor)
        assertEquals(0x99000000.toInt(), spec.backgroundColor)
        assertEquals(CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, spec.edgeType)
        assertTrue(spec.bold)
        assertEquals(0.082f, spec.textSizeFraction, 1e-6f)
        assertEquals(0.16f, spec.bottomPaddingFraction, 1e-6f)
        assertEquals(SubtitleStyles.BLACK, SubtitleStyles.spec(s.copy(background = SubtitleBackground.Black), true).backgroundColor)
        assertEquals(SubtitleStyles.LIGHT_GREY, SubtitleStyles.spec(s.copy(color = SubtitleColor.LightGrey), true).foregroundColor)
        assertEquals(CaptionStyleCompat.EDGE_TYPE_NONE, SubtitleStyles.spec(s.copy(edge = SubtitleEdge.None), true).edgeType)
        assertEquals(0.04f, SubtitleStyles.spec(s.copy(position = SubtitlePosition.Low), true).bottomPaddingFraction, 1e-6f)
        assertEquals("Extra large · Yellow · Semi-transparent box · Bold", s.summary)
    }
}

class RatingBadgesTest {

    @Test fun matrix_allFour_inOrder() {
        val b = RatingBadges.of(Ratings(83, TomatometerState.Fresh, 85, AudienceState.Upright, 8.7, 73, 8.2), 8.2)
        assertEquals(
            listOf(RatingBadge.Tomatometer(83, true), RatingBadge.Audience(85, true), RatingBadge.Imdb(8.7), RatingBadge.Metacritic(73, MetacriticTier.Favorable)),
            b,
        )
    }

    @Test fun rotten_and_spilled_fromStateOrThreshold() {
        val b = RatingBadges.of(Ratings(15, TomatometerState.Rotten, 45, AudienceState.Spilled))
        assertEquals(RatingBadge.Tomatometer(15, false), b[0]); assertEquals(RatingBadge.Audience(45, false), b[1])
        // No state from the server: 60 % is the line.
        val t = RatingBadges.of(Ratings(tomatometer = 60, audienceScore = 59))
        assertEquals(RatingBadge.Tomatometer(60, true), t[0]); assertEquals(RatingBadge.Audience(59, false), t[1])
        // The server's state wins over the threshold.
        assertEquals(RatingBadge.Tomatometer(58, true), RatingBadges.of(Ratings(58, TomatometerState.Fresh))[0])
    }

    @Test fun rottenTomatoesCounts() {
        assertEquals(
            "Rotten Tomatoes: 92% from 467 critics  ·  95% from 5,000+ viewers",
            Format.tomatoCounts(Ratings(tomatometer = 92, criticCount = 467, audienceScore = 95, audienceCount = 5_000)),
        )
        assertEquals("Rotten Tomatoes: 100% from 1 critic", Format.tomatoCounts(Ratings(tomatometer = 100, criticCount = 1, audienceScore = 95)))
        assertEquals(null, Format.tomatoCounts(Ratings(tomatometer = 92))) // an older server sends no counts
        assertEquals(null, Format.tomatoCounts(null))
    }

    @Test fun metacritic_colourBands() {
        assertEquals(MetacriticTier.Favorable, RatingBadges.metacriticTier(61))
        assertEquals(MetacriticTier.Mixed, RatingBadges.metacriticTier(60))
        assertEquals(MetacriticTier.Mixed, RatingBadges.metacriticTier(40))
        assertEquals(MetacriticTier.Unfavorable, RatingBadges.metacriticTier(39))
        assertEquals(MetacriticTier.Unfavorable, RatingBadges.metacriticTier(0))
        assertEquals(MetacriticTier.Favorable, RatingBadges.metacriticTier(100))
    }

    @Test fun nullsHidden_tmdbOnlyAsFallback() {
        assertEquals(listOf(RatingBadge.Imdb(7.1)), RatingBadges.of(Ratings(imdb = 7.1, tmdb = 6.9)))
        assertEquals(listOf(RatingBadge.Tmdb(6.9)), RatingBadges.of(Ratings(tmdb = 6.9), 7.5))
        assertEquals(listOf(RatingBadge.Tmdb(7.5)), RatingBadges.of(null, 7.5))
        assertEquals(listOf(RatingBadge.Tmdb(7.5)), RatingBadges.of(Ratings(), 7.5))
        assertTrue(RatingBadges.of(null, null).isEmpty())
        assertTrue(RatingBadges.of(null, 0.0).isEmpty())
    }
}

class ReviewFormatTest {
    private val now = Instant.parse("2026-12-27T12:00:00Z")

    @Test fun relativeDates() {
        assertEquals("today", Format.relativeDate("2026-12-27T08:00:00Z", now))
        assertEquals("yesterday", Format.relativeDate("2026-12-26T08:00:00Z", now))
        assertEquals("12 days ago", Format.relativeDate("2026-12-15T12:00:00Z", now))
        assertEquals("3 months ago", Format.relativeDate("2026-09-20T12:00:00Z", now))
        assertEquals("2 years ago", Format.relativeDate("2024-09-14T18:22:00Z", now))
        assertEquals(null, Format.relativeDate("not a date", now))
    }

    @Test fun scoresAndCounts() {
        assertEquals("★ 9/10", Format.reviewScore(9.0))
        assertEquals("★ 8.5/10", Format.reviewScore(8.5))
        assertEquals(null, Format.reviewScore(null))
        assertEquals("48.2k downloads", Format.downloads(48_211))
        assertEquals("954 downloads", Format.downloads(954))
        assertEquals("B", Format.initial("  brent"))
    }
}
