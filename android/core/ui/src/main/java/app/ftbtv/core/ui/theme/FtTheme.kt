package app.ftbtv.core.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/** Material 3 color scheme from [FtColors] (phone UI). The TV UI maps the same tokens onto tv-material. */
fun ftMaterialColorScheme(): ColorScheme = darkColorScheme(
    primary = FtColors.Accent,
    onPrimary = FtColors.OnAccent,
    primaryContainer = FtColors.AccentDim,
    onPrimaryContainer = FtColors.TextPrimary,
    secondary = FtColors.Teal,
    onSecondary = FtColors.Background,
    background = FtColors.Background,
    onBackground = FtColors.TextPrimary,
    surface = FtColors.Surface,
    onSurface = FtColors.TextPrimary,
    surfaceVariant = FtColors.SurfaceRaised,
    onSurfaceVariant = FtColors.TextSecondary,
    surfaceContainerLowest = FtColors.Background,
    surfaceContainerLow = FtColors.Surface,
    surfaceContainer = FtColors.Surface,
    surfaceContainerHigh = FtColors.SurfaceRaised,
    surfaceContainerHighest = FtColors.SurfaceHighlight,
    outline = FtColors.Outline,
    outlineVariant = FtColors.Outline,
    error = FtColors.Error,
    onError = FtColors.Background,
)

fun ftMaterialTypography(): Typography = Typography(
    displayLarge = FtType.heroTitle,
    displayMedium = FtType.display,
    headlineMedium = FtType.headline,
    titleLarge = FtType.headline,
    titleMedium = FtType.title,
    titleSmall = FtType.rowTitle,
    bodyLarge = FtType.bodyStrong,
    bodyMedium = FtType.body,
    labelLarge = FtType.bodyStrong,
    labelMedium = FtType.label,
    labelSmall = FtType.caption,
)

/** Material 3 theme for the phone UI (and shared composables). Always dark. */
@Composable
fun FtTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ftMaterialColorScheme(), typography = ftMaterialTypography(), content = content)
}
