package app.ftbtv.core.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ftbtv.core.ui.R
import app.ftbtv.core.ui.theme.BRAND_NAME

/** The mark (design/logo/emblem.svg: a glitched chevron), [size] square. */
@Composable
fun FtGlyph(size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ft_emblem), BRAND_NAME, modifier.size(size))
}

/** Mark + white "ftbtv" wordmark; [height] = the mark's size. */
@Composable
fun FtLogo(height: Dp, modifier: Modifier = Modifier, wordmark: Boolean = true) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(height * 0.08f)) {
        FtGlyph(height)
        if (wordmark) {
            val h = height * WORDMARK_TO_EMBLEM
            Image(painterResource(R.drawable.ft_wordmark), null, Modifier.height(h).width(h * WORDMARK_ASPECT))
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
