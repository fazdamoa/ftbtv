package app.ftbtv.core.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.loadSvgPainter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ftbtv.core.ui.theme.BRAND_NAME

/*
 * Desktop replacement for android/core/ui/.../components/Brand.kt (same API). The art is on the classpath under
 * /ftbtv/brand/, made from design/logo: emblem_256.png (emblem.png scaled down) and wordmark.svg (white outlines).
 */

object BrandAssets {
    const val EMBLEM_PNG = "ftbtv/brand/emblem_256.png"
    const val WORDMARK_SVG = "ftbtv/brand/wordmark.svg"

    private fun stream(path: String) =
        BrandAssets::class.java.classLoader.getResourceAsStream(path) ?: error("Missing resource $path")

    /** The mark as a bitmap (also the window icon). Loaded once. */
    val emblem: ImageBitmap by lazy { stream(EMBLEM_PNG).use { loadImageBitmap(it) } }

    fun emblemPainter(): Painter = BitmapPainter(emblem)

    fun wordmarkPainter(density: Density): Painter = stream(WORDMARK_SVG).use { loadSvgPainter(it, density) }
}

/** The mark (design/logo/emblem.svg: a glitched chevron), [size] square. */
@Composable
fun FtGlyph(size: Dp, modifier: Modifier = Modifier) {
    val painter = remember { BrandAssets.emblemPainter() }
    Image(painter, BRAND_NAME, modifier.size(size))
}

/** Mark + white "ftbtv" wordmark; [height] = the mark's size. */
@Composable
fun FtLogo(height: Dp, modifier: Modifier = Modifier, wordmark: Boolean = true) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(height * 0.08f)) {
        FtGlyph(height)
        if (wordmark) {
            val density = LocalDensity.current
            val painter = remember(density) { BrandAssets.wordmarkPainter(density) }
            val h = height * WORDMARK_TO_EMBLEM
            Image(painter, null, Modifier.height(h).width(h * WORDMARK_ASPECT))
        }
    }
}

private const val WORDMARK_ASPECT = 237.9f / 75.0f
private const val WORDMARK_TO_EMBLEM = 0.6f

/** Size presets. */
object FtLogoSize {
    val rail = 30.dp
    val header = 40.dp
    val hero = 52.dp
}
