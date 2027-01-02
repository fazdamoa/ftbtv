package app.ftbtv.feature.mobile.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import app.ftbtv.core.ui.theme.FtTheme

/**
 * [FtTheme] with color-free typography: `FtType` styles carry fixed text colors, which would override Material
 * components' content colors (dark text on coral buttons/chips). Our own `Text(style = FtType.x)` calls keep theirs.
 */
@Composable
fun MobileTheme(content: @Composable () -> Unit) {
    FtTheme {
        val t = MaterialTheme.typography
        fun TextStyle.free() = copy(color = Color.Unspecified)
        val typography = Typography(
                displayLarge = t.displayLarge.free(), displayMedium = t.displayMedium.free(), displaySmall = t.displaySmall.free(),
                headlineLarge = t.headlineLarge.free(), headlineMedium = t.headlineMedium.free(), headlineSmall = t.headlineSmall.free(),
                titleLarge = t.titleLarge.free(), titleMedium = t.titleMedium.free(), titleSmall = t.titleSmall.free(),
                bodyLarge = t.bodyLarge.free(), bodyMedium = t.bodyMedium.free(), bodySmall = t.bodySmall.free(),
                labelLarge = t.labelLarge.free(), labelMedium = t.labelMedium.free(), labelSmall = t.labelSmall.free(),
        )
        MaterialTheme(colorScheme = MaterialTheme.colorScheme, typography = typography) {
            // MaterialTheme *merges* LocalTextStyle (an unspecified color keeps FtTheme's); replace it outright.
            CompositionLocalProvider(LocalTextStyle provides typography.bodyLarge, content = content)
        }
    }
}
