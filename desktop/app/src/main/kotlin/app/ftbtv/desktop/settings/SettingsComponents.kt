package app.ftbtv.desktop.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType

/** A titled group of settings rows on a raised card. */
@Composable
internal fun SettingsCard(title: String? = null, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (title != null) {
            Text(title, style = FtType.label.copy(color = FtColors.TextSecondary), modifier = Modifier.padding(start = FtSpacing.xs, bottom = FtSpacing.xs))
        }
        Column(
            Modifier.fillMaxWidth().clip(FtShapes.cardLarge).background(FtColors.Surface).border(1.dp, FtColors.Outline, FtShapes.cardLarge),
            content = content,
        )
        subtitle?.let { Text(it, style = FtType.caption, modifier = Modifier.padding(start = FtSpacing.xs, top = FtSpacing.xs)) }
    }
}

@Composable
internal fun RowDivider() = HorizontalDivider(Modifier.padding(horizontal = FtSpacing.l), color = FtColors.Outline.copy(alpha = 0.6f))

/** Title + optional description on the left, [trailing] on the right. */
@Composable
internal fun SettingRow(
    title: String,
    description: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = FtSpacing.l, vertical = FtSpacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = FtType.bodyStrong)
            description?.let { Text(it, style = FtType.body.copy(color = FtColors.TextSecondary)) }
        }
        Spacer(Modifier.width(FtSpacing.l))
        trailing()
    }
}

@Composable
internal fun SwitchRow(title: String, description: String?, checked: Boolean, tag: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SettingRow(
        title, description,
        modifier = Modifier.testTag(tag),
        onClick = if (enabled) ({ onChange(!checked) }) else null,
    ) {
        Switch(
            checked = checked,
            onCheckedChange = if (enabled) onChange else null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = FtColors.OnAccent, checkedTrackColor = FtColors.Accent,
                uncheckedTrackColor = FtColors.SurfaceRaised, uncheckedThumbColor = FtColors.TextSecondary, uncheckedBorderColor = FtColors.Outline,
            ),
        )
    }
}

/** A segmented choice (chips). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoiceChips(options: List<T>, selected: T, label: (T) -> String, tag: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(FtSpacing.xs), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
        options.forEach { o -> ChoiceChip(label(o), o == selected, tag(o)) { onPick(o) } }
    }
}

@Composable
internal fun ChoiceChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(FtShapes.pill)
            .background(if (selected) FtColors.Accent else FtColors.SurfaceRaised)
            .border(1.dp, if (selected) FtColors.Accent else FtColors.Outline, FtShapes.pill)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = FtSpacing.m, vertical = 7.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = FtColors.OnAccent)
            Spacer(Modifier.width(4.dp))
        }
        Text(label, style = FtType.label.copy(color = if (selected) FtColors.OnAccent else FtColors.TextPrimary))
    }
}

/** A dropdown picker showing the current choice's label. */
@Composable
internal fun <T> DropdownPicker(options: List<T>, selected: T, label: (T) -> String, tag: String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .widthIn(min = 180.dp)
                .clip(FtShapes.chip)
                .background(FtColors.SurfaceRaised)
                .border(1.dp, FtColors.Outline, FtShapes.chip)
                .clickable { open = true }
                .padding(start = FtSpacing.m, end = FtSpacing.xs, top = 7.dp, bottom = 7.dp)
                .testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label(selected), style = FtType.bodyStrong, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(FtSpacing.s))
            Icon(Icons.Filled.ArrowDropDown, null, tint = FtColors.TextSecondary)
        }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = FtColors.SurfaceRaised) {
            options.forEach { o ->
                DropdownMenuItem(
                    text = { Text(label(o), style = FtType.body.copy(color = if (o == selected) FtColors.Accent else FtColors.TextPrimary)) },
                    onClick = { open = false; onPick(o) },
                    modifier = Modifier.testTag("$tag.${label(o)}"),
                )
            }
        }
    }
}

/** Small uppercase badge. */
@Composable
internal fun Badge(text: String, color: androidx.compose.ui.graphics.Color = FtColors.Teal) {
    Text(
        text.uppercase(), style = FtType.badge.copy(color = color),
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.6f), FtShapes.chip).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
