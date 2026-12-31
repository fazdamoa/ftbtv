package app.ftbtv.core.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Brand placeholder; change in one place. */
const val BRAND_NAME = "ftbtv"

/**
 * Dark-first cinematic palette. Raw tokens: Material 3 (phone) and tv-material (TV) color schemes are both derived
 * from these, so the two UIs stay consistent.
 */
@Immutable
object FtColors {
    val Background = Color(0xFF0A0A0F)
    val Surface = Color(0xFF14141B)
    val SurfaceRaised = Color(0xFF1C1C26)
    val SurfaceHighlight = Color(0xFF262633)
    val Outline = Color(0xFF34343F)

    /** Pink accent (the logo's pink end): focus rings, primary buttons, progress. */
    val Accent = Color(0xFFFF4D7E)
    val AccentDim = Color(0xFFC2365E)
    val OnAccent = Color(0xFF1F0710)

    /** Secondary accent (badges like "In library", HDR chips). */
    val Teal = Color(0xFF4FD1C5)

    val TextPrimary = Color(0xFFF4F4F7)
    val TextSecondary = Color(0xFFA6A6B4)
    val TextTertiary = Color(0xFF6E6E7C)

    val Error = Color(0xFFFF6B6B)
    val Success = Color(0xFF5BD68A)
    val Warning = Color(0xFFFFB454)

    /** Progress bar track on posters. */
    val ProgressTrack = Color(0x66FFFFFF)

    /** Scrims for text over backdrops. */
    val ScrimBottom = Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color(0x990A0A0F), 1f to Background)
    val ScrimStart = Brush.horizontalGradient(0f to Background, 0.45f to Color(0xCC0A0A0F), 1f to Color.Transparent)
}

/** Spacing scale (dp). */
@Immutable
object FtSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp

    /** TV overscan-safe content padding (5% of 960x540 dp). */
    val tvSafeHorizontal = 48.dp
    val tvSafeVertical = 27.dp
}

/** Card sizes. Posters are 2:3, landscape cards 16:9. */
@Immutable
object FtDimens {
    const val POSTER_ASPECT = 2f / 3f
    const val LANDSCAPE_ASPECT = 16f / 9f
    val tvPosterWidth = 96.dp
    val tvLandscapeWidth = 160.dp
    val phonePosterWidth = 112.dp
    val phoneLandscapeWidth = 240.dp
    val progressHeight = 3.dp
    val focusBorder = 2.dp
}

@Immutable
object FtShapes {
    val card = RoundedCornerShape(8.dp)
    val cardLarge = RoundedCornerShape(12.dp)
    val chip = RoundedCornerShape(6.dp)
    val pill = RoundedCornerShape(50)
}

/**
 * Type scale. System sans-serif (no bundled fonts to keep the APK small); hierarchy comes from weight and size.
 * The TV theme has its own scale for these styles (`TvType`).
 */
@Immutable
object FtType {
    private val base = TextStyle(fontFamily = FontFamily.SansSerif, color = FtColors.TextPrimary)
    val heroTitle = base.copy(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp)
    val display = base.copy(fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
    val headline = base.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
    val title = base.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val rowTitle = base.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val body = base.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, color = FtColors.TextSecondary)
    val bodyStrong = base.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
    val label = base.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp)
    val caption = base.copy(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Normal, color = FtColors.TextSecondary)
    val badge = base.copy(fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
}
