package app.ftbtv.core.ui.components

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.ftbtv.core.data.settings.SubtitleStyle

enum class VideoScale { Fit, Fill, Zoom }

/**
 * Video + subtitles (SRT/ASS/PGS cues render in PlayerView's SubtitleView) without Media3's controls: each UI draws
 * its own overlay. Pass `PlayerViewModel.player` and the user's [subtitleStyle] (`PlayerUiState.subtitleStyle`);
 * [tv] picks the TV size scale.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(
    player: Player?,
    modifier: Modifier = Modifier,
    scale: VideoScale = VideoScale.Fit,
    subtitleStyle: SubtitleStyle = SubtitleStyle(),
    tv: Boolean = false,
) {
    Box(modifier.background(Color.Black)) {
        if (player == null) return@Box
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    setKeepContentOnPlayerReset(true)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { view ->
                view.player = player
                view.subtitleView?.let { SubtitleStyles.apply(it, subtitleStyle, tv) }
                view.resizeMode = when (scale) {
                    VideoScale.Fit -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    VideoScale.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    VideoScale.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.matchParentSize(),
        )
    }
}
