package app.ftbtv.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import app.ftbtv.core.model.Images
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtDimens

/** TMDB image sizes; swap the size segment of a contract URL (`/t/p/w500/x.jpg`). */
object TmdbSize {
    const val W185 = "w185"
    const val W300 = "w300"
    const val W500 = "w500"
    const val W780 = "w780"
    const val W1280 = "w1280"
    const val ORIGINAL = "original"

    fun resize(url: String?, size: String): String? =
        url?.replace(Regex("/t/p/[a-z0-9]+/"), "/t/p/$size/")
}

/** Best image for a landscape (16:9) card: still → backdrop → poster. */
fun Images.landscape(): String? = still ?: backdrop ?: poster

/** Best image for a poster card: poster → backdrop. */
fun Images.portrait(): String? = poster ?: backdrop

/**
 * Network image over a flat placeholder. In previews/screenshot tests (LocalInspectionMode) Coil doesn't hit the
 * network; provide [PreviewImages.handler] via `LocalAsyncImagePreviewHandler` to render real TMDB art there.
 */
@Composable
fun FtImage(
    url: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
) {
    Box(modifier.background(FtColors.SurfaceRaised)) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = contentDescription,
                contentScale = contentScale,
                alignment = alignment,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/** Thin watch-progress bar (0..100). */
@Composable
fun ProgressLine(percent: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(FtDimens.progressHeight).clip(androidx.compose.foundation.shape.RoundedCornerShape(50)).background(FtColors.ProgressTrack)) {
        Box(Modifier.fillMaxWidth((percent / 100f).coerceIn(0f, 1f)).height(FtDimens.progressHeight).background(FtColors.Accent))
    }
}
