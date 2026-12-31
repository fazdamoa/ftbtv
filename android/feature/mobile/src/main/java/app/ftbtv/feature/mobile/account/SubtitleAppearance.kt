package app.ftbtv.feature.mobile.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ftbtv.core.data.settings.SubtitleBackground
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitleEdge
import app.ftbtv.core.data.settings.SubtitlePosition
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.ui.components.SubtitlePreview
import app.ftbtv.core.ui.components.SubtitleStyles
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.feature.mobile.catalog.ChoiceChip

/** Settings → Subtitle appearance: live preview on top, then the options as chip groups. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubtitleAppearanceContent(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit, onBack: () -> Unit, bottomPadding: Dp = 0.dp) {
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        TopAppBar(
            title = { Text("Subtitle appearance") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = FtColors.Background),
        )
        SubtitlePreview(
            style, tv = false,
            Modifier.padding(horizontal = FtSpacing.l).fillMaxWidth().aspectRatio(16f / 9f).clip(FtShapes.cardLarge).border(1.dp, FtColors.Outline, FtShapes.cardLarge),
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottomPadding + FtSpacing.xl)) {
            SubtitleOptions(style, onChange)
        }
    }
}

/** The in-player sheet: same options and preview, without the app bar. Wide (landscape) sheets put them side by side. */
@Composable
fun SubtitleAppearanceSheetContent(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth > 560.dp
        Column(Modifier.fillMaxWidth()) {
            Text("Subtitle appearance", Modifier.padding(horizontal = FtSpacing.l), style = FtType.title)
            Text("Changes apply straight away", Modifier.padding(horizontal = FtSpacing.l), style = FtType.caption)
            Spacer(Modifier.height(FtSpacing.m))
            val preview = @Composable { m: Modifier ->
                SubtitlePreview(style, tv = false, m.aspectRatio(16f / 9f).clip(FtShapes.cardLarge))
            }
            if (wide) {
                Row(Modifier.fillMaxWidth()) {
                    preview(Modifier.padding(start = FtSpacing.l).weight(0.42f))
                    Column(Modifier.weight(0.58f).verticalScroll(rememberScrollState()).padding(bottom = FtSpacing.xl)) {
                        SubtitleOptions(style, onChange, topSpacer = false)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = FtSpacing.xl)) {
                    preview(Modifier.padding(horizontal = FtSpacing.l).fillMaxWidth())
                    SubtitleOptions(style, onChange)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> OptionGroup(title: String, options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.s)) {
        Text(title, style = FtType.label.copy(color = FtColors.TextSecondary))
        Spacer(Modifier.height(FtSpacing.xs))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            options.forEach { o -> ChoiceChip(label(o), o == selected, { onPick(o) }) }
        }
    }
}

@Composable
private fun SubtitleOptions(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit, topSpacer: Boolean = true) {
    if (topSpacer) Spacer(Modifier.height(FtSpacing.s))
    OptionGroup("Size", SubtitleSize.entries, style.size, { it.label }) { onChange(style.copy(size = it)) }
    OptionGroup("Text colour", SubtitleColor.entries, style.color, { it.label }) { onChange(style.copy(color = it)) }
    OptionGroup("Background", SubtitleBackground.entries, style.background, { it.label }) { onChange(style.copy(background = it)) }
    OptionGroup("Edge", SubtitleEdge.entries, style.edge, { it.label }) { onChange(style.copy(edge = it)) }
    OptionGroup("Position", SubtitlePosition.entries, style.position, { it.label }) { onChange(style.copy(position = it)) }
    Row(
        Modifier.fillMaxWidth().clickable { onChange(style.copy(bold = !style.bold)) }.padding(horizontal = FtSpacing.l, vertical = FtSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Bold", Modifier.weight(1f), style = FtType.bodyStrong)
        Switch(
            style.bold, { onChange(style.copy(bold = it)) },
            colors = SwitchDefaults.colors(checkedThumbColor = FtColors.OnAccent, checkedTrackColor = FtColors.Accent, uncheckedTrackColor = FtColors.SurfaceRaised, uncheckedThumbColor = FtColors.TextSecondary, uncheckedBorderColor = FtColors.Outline),
        )
    }
    Text(SubtitleStyles.PGS_NOTE, Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), style = FtType.caption)
    TextButton(onClick = { onChange(SubtitleStyle()) }, enabled = style != SubtitleStyle(), modifier = Modifier.padding(horizontal = FtSpacing.s)) {
        Text("Reset to default")
    }
}
