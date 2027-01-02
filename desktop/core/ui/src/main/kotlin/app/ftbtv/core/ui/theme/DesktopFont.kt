package app.ftbtv.core.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

private fun figtree(weight: FontWeight) =
    Font("ftbtv/font/figtree.ttf", weight, FontStyle.Normal, FontVariation.Settings(FontVariation.weight(weight.weight)))

/** Figtree (OFL), a variable font, from the classpath. Replaces android/core/ui's Font.kt. */
val FtFont = FontFamily(
    figtree(FontWeight.Normal), figtree(FontWeight.Medium), figtree(FontWeight.SemiBold), figtree(FontWeight.Bold), figtree(FontWeight.ExtraBold),
)
