package app.ftbtv.feature.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtType

/**
 * 10-ft type scale for the 960x540 dp TV viewport. Body copy 14 sp, nothing
 * under 11 sp. Android TV draws the interface at 1080p and a 4K TV stretches it, so small or thin text looks soft. Secondary text uses solid greys, not alpha: translucent text over a backdrop looks soft on a TV.
 */
@Immutable
object TvType {
    val hero = FtType.heroTitle.copy(fontSize = 34.sp, lineHeight = 38.sp)
    val display = FtType.display.copy(fontSize = 26.sp, lineHeight = 30.sp)
    val headline = FtType.headline.copy(fontSize = 20.sp, lineHeight = 26.sp)
    val title = FtType.title.copy(fontSize = 17.sp, lineHeight = 22.sp)
    val rowTitle = FtType.rowTitle.copy(fontSize = 17.sp, lineHeight = 22.sp)
    val body = FtType.body.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, color = TvColors.TextBody)
    val bodyStrong = FtType.bodyStrong.copy(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
    val label = FtType.label.copy(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
    val caption = FtType.caption.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
    val badge = FtType.badge.copy(fontSize = 11.sp, lineHeight = 14.sp)
    val meta = FtType.label.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp, color = TvColors.TextMeta)
}

/** TV-only dimensions on top of the shared tokens. */
@Immutable
object TvDims {
    /** Collapsed navigation rail width; the rail overlays content, which starts at [contentStart]. */
    val railCollapsed = 72.dp
    val railExpanded = 232.dp

    /** Start padding of top-level screens (clears the collapsed rail). */
    val contentStart = 96.dp

    /** Start padding of pushed screens (Detail, Player): the TV overscan-safe margin. */
    val safeStart = 56.dp
    val sidePanelWidth = 420.dp
    val gridPosterWidth = 124.dp
}

/** Extra colors for TV surfaces (focus fills, glass buttons). */
@Immutable
object TvColors {
    val Glass = Color(0x26FFFFFF)

    /** Overviews over a backdrop (solid: alpha text over images renders soft on TVs). */
    val TextBody = Color(0xFFD6D6DE)
    /** Metadata lines ("Series · 2019 · 55m"). */
    val TextMeta = Color(0xFFE2E2E8)
    val GlassStrong = Color(0x40FFFFFF)
    val PanelScrim = Color(0xB3000000)
    val Panel = Color(0xFF16161E)
    val FocusFill = FtColors.Accent
    val OnFocus = FtColors.OnAccent

    /** Top-to-bottom shade for overlays drawn over video (cheap: no blur). */
    val PlayerTop = Brush.verticalGradient(0f to Color(0xCC000000), 1f to Color.Transparent)
    val PlayerBottom = Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color(0x99000000), 1f to Color(0xE6000000))
    val RailScrim = Brush.horizontalGradient(0f to Color(0xFA0A0A0F), 0.62f to Color(0xF20A0A0F), 1f to Color.Transparent)
    val RailScrimCollapsed = Brush.horizontalGradient(0f to Color(0xFF0A0A0F), 0.72f to Color(0xF20A0A0F), 1f to Color.Transparent)
}

/** tv-material theme derived from the shared tokens. */
@Composable
fun FtTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = FtColors.Accent,
            onPrimary = FtColors.OnAccent,
            secondary = FtColors.Teal,
            background = FtColors.Background,
            onBackground = FtColors.TextPrimary,
            surface = FtColors.Surface,
            onSurface = FtColors.TextPrimary,
            surfaceVariant = FtColors.SurfaceRaised,
            onSurfaceVariant = FtColors.TextSecondary,
            inverseSurface = FtColors.TextPrimary,
            inverseOnSurface = FtColors.Background,
            border = FtColors.Outline,
            borderVariant = FtColors.Outline,
            error = FtColors.Error,
        ),
        typography = Typography(
            displayLarge = TvType.hero,
            displayMedium = TvType.display,
            headlineMedium = TvType.headline,
            titleLarge = TvType.title,
            titleMedium = TvType.rowTitle,
            bodyLarge = TvType.bodyStrong,
            bodyMedium = TvType.body,
            labelLarge = TvType.bodyStrong,
            labelMedium = TvType.label,
            labelSmall = TvType.caption,
        ),
        content = content,
    )
}
