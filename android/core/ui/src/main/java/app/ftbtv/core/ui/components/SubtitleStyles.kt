package app.ftbtv.core.ui.components

import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import app.ftbtv.core.data.settings.SubtitleBackground
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitleEdge
import app.ftbtv.core.data.settings.SubtitlePosition
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleStyle

/** Plain values for Media3's [CaptionStyleCompat] + SubtitleView sizing (pure, so it's unit-testable). */
data class CaptionSpec(
    val foregroundColor: Int,
    val backgroundColor: Int,
    val windowColor: Int,
    val edgeType: Int,
    val edgeColor: Int,
    val bold: Boolean,
    /** Text size as a fraction of the view height (SubtitleView.setFractionalTextSize). */
    val textSizeFraction: Float,
    /** SubtitleView.setBottomPaddingFraction. */
    val bottomPaddingFraction: Float,
)

/** Maps the user's [SubtitleStyle] onto Media3's SubtitleView (player and the settings preview use the same code). */
@OptIn(UnstableApi::class)
object SubtitleStyles {
    const val WHITE = 0xFFFFFFFF.toInt()
    const val YELLOW = 0xFFFFE14D.toInt()
    const val LIGHT_GREY = 0xFFD0D0D0.toInt()
    const val BLACK = 0xFF000000.toInt()
    const val SEMI_BLACK = 0x99000000.toInt()
    const val TRANSPARENT = 0x00000000

    /** Fractions of the view height. Phones get slightly larger text (smaller screens, held further from the eye relative to size). */
    fun textSize(size: SubtitleSize, tv: Boolean): Float = when (size) {
        SubtitleSize.Small -> if (tv) 0.045f else 0.050f
        SubtitleSize.Medium -> if (tv) 0.053f else 0.058f
        SubtitleSize.Large -> if (tv) 0.062f else 0.068f
        SubtitleSize.ExtraLarge -> if (tv) 0.075f else 0.082f
    }

    fun bottomPadding(position: SubtitlePosition): Float = when (position) {
        SubtitlePosition.Low -> 0.04f
        SubtitlePosition.Normal -> 0.08f // SubtitleView's default
        SubtitlePosition.High -> 0.16f
    }

    fun spec(style: SubtitleStyle, tv: Boolean): CaptionSpec = CaptionSpec(
        foregroundColor = when (style.color) {
            SubtitleColor.White -> WHITE
            SubtitleColor.Yellow -> YELLOW
            SubtitleColor.LightGrey -> LIGHT_GREY
        },
        backgroundColor = when (style.background) {
            SubtitleBackground.None -> TRANSPARENT
            SubtitleBackground.SemiTransparent -> SEMI_BLACK
            SubtitleBackground.Black -> BLACK
        },
        windowColor = TRANSPARENT,
        edgeType = when (style.edge) {
            SubtitleEdge.Outline -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
            SubtitleEdge.DropShadow -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
            SubtitleEdge.None -> CaptionStyleCompat.EDGE_TYPE_NONE
        },
        edgeColor = BLACK,
        bold = style.bold,
        textSizeFraction = textSize(style.size, tv),
        bottomPaddingFraction = bottomPadding(style.position),
    )

    fun captionStyle(spec: CaptionSpec): CaptionStyleCompat = CaptionStyleCompat(
        spec.foregroundColor, spec.backgroundColor, spec.windowColor, spec.edgeType, spec.edgeColor,
        if (spec.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT,
    )

    /**
     * Applies [style] and turns off the file's own styles and font sizes, so an ASS/SSA/WebVTT file can't bring back a
     * background box or tiny text. Bitmap subtitles (PGS/VobSub) are images and are drawn as-is.
     */
    fun apply(view: SubtitleView, style: SubtitleStyle, tv: Boolean) {
        val spec = spec(style, tv)
        view.setApplyEmbeddedStyles(false)
        view.setApplyEmbeddedFontSizes(false)
        view.setStyle(captionStyle(spec))
        view.setFractionalTextSize(spec.textSizeFraction)
        view.setBottomPaddingFraction(spec.bottomPaddingFraction)
    }

    const val SAMPLE_TEXT = "I didn't come all this way\nto turn back now."

    /** A bright, busy frame (public TMDB backdrop): a hard case for text without a box. */
    const val SAMPLE_IMAGE = "https://image.tmdb.org/t/p/w780/xOMo8BRK7PfcJv9JCnx7s5hj0PX.jpg"

    const val PGS_NOTE = "Applies to text subtitles (SRT, ASS, WebVTT and downloaded ones). Picture-based subtitles (PGS, VobSub) are images and keep their own look."
}

/**
 * Live preview of [style]: a still image (or any [background]) with a sample line drawn by the real Media3
 * SubtitleView, so it matches playback exactly. Give it a 16:9 modifier.
 */
@OptIn(UnstableApi::class)
@Composable
fun SubtitlePreview(
    style: SubtitleStyle,
    tv: Boolean,
    modifier: Modifier = Modifier,
    imageUrl: String? = SubtitleStyles.SAMPLE_IMAGE,
    text: String = SubtitleStyles.SAMPLE_TEXT,
) {
    Box(modifier) {
        FtImage(imageUrl, null, Modifier.fillMaxSize())
        AndroidView(
            factory = { ctx -> SubtitleView(ctx) },
            update = { view ->
                SubtitleStyles.apply(view, style, tv)
                view.setCues(listOf(Cue.Builder().setText(text).build()))
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}
