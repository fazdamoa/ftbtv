package app.ftbtv.feature.tv.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ftbtv.core.model.Resolution
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.feature.tv.focus.trapFocus
import app.ftbtv.feature.tv.focus.tryFocus
import app.ftbtv.feature.tv.ui.Badge
import app.ftbtv.feature.tv.ui.MessageState
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.SidePanel
import app.ftbtv.feature.tv.ui.Spinner
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.contentColor
import app.ftbtv.feature.tv.ui.inherit

/** "2160p" → "4K" etc. Null for unknown. */
fun resolutionLabel(resolution: String): String? = when (resolution) {
    Resolution.P2160 -> "4K"
    Resolution.P1080 -> "1080p"
    Resolution.P720 -> "720p"
    Resolution.P480 -> "SD"
    else -> null
}

fun hdrLabel(hdr: String): String = when (hdr.lowercase()) {
    "dv", "dolby vision", "dolbyvision" -> "DOLBY VISION"
    else -> hdr.uppercase()
}

/**
 * "Versions" side panel: every [SourceInfo] with its label, size and state (cached / in library / not playable on
 * this TV + reason). Picking a playable one plays it.
 */
@Composable
fun SourcesPanel(
    state: SourcesUiState,
    onPick: (SourceInfo) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = "Best match for this TV first",
) {
    SidePanel("Versions", modifier, subtitle = subtitle) {
        when {
            state.loading -> Column(Modifier.fillMaxSize().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
                Spinner()
                Text("Checking available versions…", style = TvType.body)
            }
            state.error != null -> {
                val retry = remember { FocusRequester() }
                MessageState("Couldn't load versions", state.error, Modifier.fillMaxWidth().trapFocus(), "Try again", onRetry, Modifier.focusRequester(retry), isError = true)
                LaunchedEffect(Unit) { retry.tryFocus() }
            }
            state.sources.isEmpty() -> MessageState("No versions found", "Nothing is cached for this title yet. You can request it.")
            else -> {
                val first = remember { FocusRequester() }
                LazyColumn(Modifier.fillMaxSize().trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
                    items(state.sources, key = { it.sourceId }) { s ->
                        SourceRow(s, { if (s.playable) onPick(s) }, if (s === state.sources.first()) Modifier.focusRequester(first) else Modifier)
                    }
                    item { Box(Modifier.padding(bottom = FtSpacing.xxl)) }
                }
                LaunchedEffect(Unit) { first.tryFocus() }
            }
        }
    }
}

@Composable
private fun SourceRow(s: SourceInfo, onClick: () -> Unit, modifier: Modifier) {
    PanelRow(onClick = onClick, modifier = modifier, enabled = s.playable) {
        Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
            Text(s.label, style = TvType.bodyStrong.inherit(), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (s.releaseName.isNotBlank()) {
                Text(s.releaseName, style = TvType.caption.inherit(), color = contentColor().copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                Format.size(s.sizeBytes)?.let { Text(it, style = TvType.caption.inherit()) }
                val c = contentColor()
                if (s.inLibrary) Badge("IN LIBRARY", color = if (c == FtColors.TextPrimary) FtColors.Teal else c)
                else if (s.cached) Badge("CACHED", color = if (c == FtColors.TextPrimary) FtColors.Teal else c)
                if (!s.playable) Badge("NOT PLAYABLE", color = if (c == FtColors.TextTertiary) FtColors.Warning else c)
            }
            if (!s.playable && s.reason != null) {
                Text(s.reason!!, style = TvType.caption.inherit(), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
