package app.ftbtv.desktop.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ftbtv.core.data.settings.SubtitleBackground
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitleEdge
import app.ftbtv.core.data.settings.SubtitlePosition
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType

/**
 * How mpv draws a [SubtitleStyle], as fractions of the video height (same numbers as :mpv MpvOptions: font size and
 * bottom margin are given there in pixels of a 720p window; `sub-scale-by-window` scales them with the window).
 */
object SubtitleLook {
    fun sizeFraction(size: SubtitleSize): Float = when (size) {
        SubtitleSize.Small -> 0.045f
        SubtitleSize.Medium -> 0.053f
        SubtitleSize.Large -> 0.062f
        SubtitleSize.ExtraLarge -> 0.075f
    }

    fun bottomFraction(position: SubtitlePosition): Float = when (position) {
        SubtitlePosition.Low -> 0.04f
        SubtitlePosition.Normal -> 0.08f
        SubtitlePosition.High -> 0.16f
    }

    fun color(c: SubtitleColor): Color = when (c) {
        SubtitleColor.White -> Color(0xFFFFFFFF)
        SubtitleColor.Yellow -> Color(0xFFFFE14D)
        SubtitleColor.LightGrey -> Color(0xFFD0D0D0)
    }

    fun boxColor(b: SubtitleBackground): Color? = when (b) {
        SubtitleBackground.None -> null
        SubtitleBackground.SemiTransparent -> Color(0x99000000)
        SubtitleBackground.Black -> Color(0xFF000000)
    }

    /** mpv's font size is roughly the line height; Compose's fontSize is the em size. */
    const val EM_PER_LINE = 0.78f

    const val NOTE = "Picture-based subtitles (PGS/VobSub, common on Blu-ray rips) are images and keep their own look."
}

/** A video still with a two-line subtitle drawn in [style], scaled to the preview's height like mpv does. */
@Composable
fun SubtitlePreview(style: SubtitleStyle, modifier: Modifier = Modifier, backdropUrl: String? = PREVIEW_BACKDROP) {
    BoxWithConstraints(modifier.background(Color.Black).testTag(SettingsTags.SUBTITLE_PREVIEW)) {
        if (backdropUrl != null) FtImage(backdropUrl, null, Modifier.fillMaxSize())
        val density = LocalDensity.current
        val h = maxHeight
        val fontSize = with(density) { (h * SubtitleLook.sizeFraction(style.size) * SubtitleLook.EM_PER_LINE).toSp() }
        val base = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontSize = fontSize,
            lineHeight = fontSize * 1.25f,
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        val fill = SubtitleLook.color(style.color)
        val box = SubtitleLook.boxColor(style.background)
        val outlinePx = with(density) { (h * (2.5f / 720f)).toPx() }.coerceAtLeast(1.5f)
        Box(
            Modifier.align(Alignment.BottomCenter).padding(bottom = h * SubtitleLook.bottomFraction(style.position), start = FtSpacing.l, end = FtSpacing.l),
        ) {
            val text = "Winter is coming.\nThis is how subtitles will look."
            val textModifier = if (box != null) Modifier.background(box).padding(horizontal = 6.dp, vertical = 2.dp) else Modifier
            Box(textModifier) {
                if (box == null && style.edge == SubtitleEdge.Outline) {
                    Text(text, style = base.copy(color = Color.Black, drawStyle = Stroke(width = outlinePx * 2)))
                }
                val shadow = if (box == null && style.edge == SubtitleEdge.DropShadow) Shadow(Color(0xC0000000), Offset(outlinePx, outlinePx), outlinePx) else null
                Text(text, style = base.copy(color = fill, shadow = shadow))
            }
        }
    }
}

/** A Game of Thrones frame (TMDB) behind the preview text. */
const val PREVIEW_BACKDROP = "https://image.tmdb.org/t/p/w1280/suopoADq0k8YZr4dQXcU6pToj6s.jpg"

/** The style options (Settings → Subtitle appearance, and the player's subtitle menu with [compact]). */
@Composable
fun SubtitleStyleOptions(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit, compact: Boolean = false) {
    val pad = if (compact) Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.xs) else Modifier.padding(vertical = FtSpacing.s)
    @Composable
    fun <T> group(title: String, key: String, options: List<T>, selected: T, label: (T) -> String, pick: (T) -> Unit) {
        Column(pad.fillMaxWidth()) {
            Text(title, style = FtType.label.copy(color = FtColors.TextSecondary))
            Spacer(Modifier.height(FtSpacing.xs))
            ChoiceChips(options, selected, label, { "${SettingsTags.SUBTITLE_OPTION}.$key.$it" }, pick)
        }
    }
    group("Size", "size", SubtitleSize.entries, style.size, { it.label }) { onChange(style.copy(size = it)) }
    group("Text colour", "color", SubtitleColor.entries, style.color, { it.label }) { onChange(style.copy(color = it)) }
    group("Background", "background", SubtitleBackground.entries, style.background, { it.label }) { onChange(style.copy(background = it)) }
    if (style.background == SubtitleBackground.None) {
        group("Edge", "edge", SubtitleEdge.entries, style.edge, { it.label }) { onChange(style.copy(edge = it)) }
    }
    group("Position", "position", SubtitlePosition.entries, style.position, { it.label }) { onChange(style.copy(position = it)) }
    Column(pad.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Bold", style = FtType.label.copy(color = FtColors.TextSecondary), modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(FtSpacing.xs))
        ChoiceChips(listOf(false, true), style.bold, { if (it) "Bold" else "Regular" }, { "${SettingsTags.SUBTITLE_OPTION}.bold.$it" }) { onChange(style.copy(bold = it)) }
    }
    Row(pad.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(SubtitleLook.NOTE, style = FtType.caption, modifier = Modifier.weight(1f))
        TextButton(onClick = { onChange(SubtitleStyle()) }, enabled = style != SubtitleStyle()) { Text("Reset") }
    }
}

/** Route.SubtitleAppearance: live preview on the left, options on the right. Changes are saved straight away. */
@Composable
fun SubtitleAppearanceContent(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(FtColors.Background).padding(FtSpacing.xl)) {
        PageHeader("Subtitle appearance", "Applies to text subtitles in every video, straight away (also while one is playing).", onBack)
        Spacer(Modifier.height(FtSpacing.l))
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > 900.dp
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.xl)) {
                    SubtitlePreview(
                        style,
                        Modifier.weight(0.58f).aspectRatio(16f / 9f).clip(FtShapes.cardLarge).border(1.dp, FtColors.Outline, FtShapes.cardLarge),
                    )
                    Column(Modifier.weight(0.42f).verticalScroll(rememberScrollState())) { SubtitleStyleOptions(style, onChange) }
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SubtitlePreview(style, Modifier.widthIn(max = 720.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(FtShapes.cardLarge))
                    Spacer(Modifier.height(FtSpacing.l))
                    SubtitleStyleOptions(style, onChange)
                }
            }
        }
    }
}
