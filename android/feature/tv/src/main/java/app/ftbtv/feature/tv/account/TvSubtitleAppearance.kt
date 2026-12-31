package app.ftbtv.feature.tv.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.ui.components.SubtitlePreview
import app.ftbtv.core.ui.components.SubtitleStyles
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.inherit

/** The next entry of an enum (wraps around). */
inline fun <reified E : Enum<E>> E.next(): E = enumValues<E>().let { it[(ordinal + 1) % it.size] }

/** The previous entry of an enum (wraps around). */
inline fun <reified E : Enum<E>> E.prev(): E = enumValues<E>().let { it[(ordinal - 1).mod(it.size)] }

/**
 * One row per subtitle option; Select cycles to the next value (like the other TV settings). Used by the Settings page
 * and the player's "Subtitle appearance" panel.
 */
fun LazyListScope.subtitleOptionRows(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit, restorer: FocusRestorer) {
    item(key = "sub:size") { CycleRow("Size", style.size.label, { onChange(style.copy(size = style.size.next())) }, { onChange(style.copy(size = style.size.prev())) }, Modifier.restorableFocus(restorer, "sub:size")) }
    item(key = "sub:color") { CycleRow("Text colour", style.color.label, { onChange(style.copy(color = style.color.next())) }, { onChange(style.copy(color = style.color.prev())) }, Modifier.restorableFocus(restorer, "sub:color")) }
    item(key = "sub:bg") { CycleRow("Background", style.background.label, { onChange(style.copy(background = style.background.next())) }, { onChange(style.copy(background = style.background.prev())) }, Modifier.restorableFocus(restorer, "sub:bg")) }
    item(key = "sub:edge") { CycleRow("Edge", style.edge.label, { onChange(style.copy(edge = style.edge.next())) }, { onChange(style.copy(edge = style.edge.prev())) }, Modifier.restorableFocus(restorer, "sub:edge")) }
    item(key = "sub:pos") { CycleRow("Position", style.position.label, { onChange(style.copy(position = style.position.next())) }, { onChange(style.copy(position = style.position.prev())) }, Modifier.restorableFocus(restorer, "sub:pos")) }
    item(key = "sub:bold") {
        PanelRow({ onChange(style.copy(bold = !style.bold)) }, Modifier.restorableFocus(restorer, "sub:bold")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Bold", Modifier.weight(1f), style = TvType.bodyStrong.inherit())
                Toggle(style.bold)
            }
        }
    }
    item(key = "sub:reset") {
        val isDefault = style == SubtitleStyle()
        PanelRow({ onChange(SubtitleStyle()) }, Modifier.restorableFocus(restorer, "sub:reset"), enabled = !isDefault) {
            Column {
                Text("Reset to default", style = TvType.bodyStrong.inherit())
                Text("White text, black outline, no background", style = TvType.caption.inherit())
            }
        }
    }
}

/** Select or Right → next value, Left → previous value. */
@Composable
private fun CycleRow(title: String, value: String, onNext: () -> Unit, onPrev: () -> Unit, modifier: Modifier) {
    PanelRow(onNext, modifier.onPreviewKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (e.key) {
            Key.DirectionRight -> { onNext(); true }
            Key.DirectionLeft -> { onPrev(); true }
            else -> false
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            Text(title, Modifier.weight(1f), style = TvType.bodyStrong.inherit())
            Text("‹  $value  ›", style = TvType.body.inherit(), maxLines = 1)
        }
    }
}

/** Settings → Subtitle appearance: options on the left, a live preview (real Media3 SubtitleView) on the right. */
@Composable
fun SubtitleAppearanceContent(
    style: SubtitleStyle,
    onChange: (SubtitleStyle) -> Unit,
    modifier: Modifier = Modifier,
    restorer: FocusRestorer = rememberFocusRestorer(),
    focusKey: String = "sub:size",
) {
    LaunchedEffect(Unit) { restorer.restore(focusKey) }
    Row(
        modifier.fillMaxSize().background(FtColors.Background)
            .padding(start = TvDims.safeStart, end = TvDims.safeStart, top = 27.dp),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.xxl),
    ) {
        LazyColumn(
            Modifier.width(380.dp).fillMaxSize(),
            contentPadding = PaddingValues(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs),
        ) {
            item(key = "title") {
                Column(Modifier.padding(start = FtSpacing.l, bottom = FtSpacing.m)) {
                    Text("Subtitle appearance", style = TvType.display)
                    Text("Use ◀ ▶ or Select to change an option", style = TvType.caption)
                }
            }
            subtitleOptionRows(style, onChange, restorer)
        }
        Column(Modifier.weight(1f).padding(top = 84.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            Text("PREVIEW", style = TvType.badge.copy(color = FtColors.Accent))
            SubtitlePreview(
                style, tv = true,
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(FtShapes.cardLarge).border(1.dp, FtColors.Outline, FtShapes.cardLarge),
            )
            Text(style.summary, style = TvType.bodyStrong)
            Text(SubtitleStyles.PGS_NOTE, style = TvType.caption)
        }
    }
}
