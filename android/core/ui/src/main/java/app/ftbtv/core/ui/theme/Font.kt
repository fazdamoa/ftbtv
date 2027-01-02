@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package app.ftbtv.core.ui.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import app.ftbtv.core.ui.R

private fun figtree(weight: FontWeight) =
    Font(R.font.figtree, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

/** Figtree (OFL), a variable font. The Windows app has its own copy of this file: DesktopFont.kt. */
val FtFont = FontFamily(
    figtree(FontWeight.Normal), figtree(FontWeight.Medium), figtree(FontWeight.SemiBold), figtree(FontWeight.Bold), figtree(FontWeight.ExtraBold),
)
