package app.ftbtv.desktop.detail

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.model.Resolution
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.desktop.components.Badge
import app.ftbtv.desktop.components.MessageState
import app.ftbtv.desktop.components.SidePanel
import app.ftbtv.desktop.components.Spinner
import app.ftbtv.desktop.components.focusRing
import app.ftbtv.desktop.components.ftClickable
import app.ftbtv.desktop.components.rememberHoverFocus
import app.ftbtv.desktop.components.rememberSource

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
 * The Sources side panel: every [SourceInfo] (playable first, as the ViewModel sorts them) with its label, release,
 * size and state; unplayable ones are dimmed with the server's reason. Picking a playable one calls [onPick].
 */
@Composable
fun SourcesPanel(state: SourcesUiState, onPick: (SourceInfo) -> Unit, onRetry: () -> Unit, onClose: () -> Unit, title: String? = null) {
    SidePanel("Sources", onClose, subtitle = listOfNotNull(title, "Best match for this PC first").joinToString(" · "), width = 540.dp, tag = "sources.panel") {
        when {
            state.loading -> Column(
                Modifier.fillMaxWidth().padding(top = 96.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FtSpacing.l),
            ) {
                Spinner()
                Text("Checking available versions…", style = FtType.body)
            }
            state.error != null -> MessageState("Couldn't load sources", state.error, Modifier.fillMaxWidth(), actionLabel = "Try again", onAction = onRetry, isError = true)
            state.sources.isEmpty() -> MessageState("No sources found", "Nothing is cached for this title yet. You can request it.", Modifier.fillMaxWidth())
            else -> {
                val recommended = state.sources.firstOrNull { it.playable }?.sourceId
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(end = FtSpacing.xs, bottom = FtSpacing.xxl), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                    itemsIndexed(state.sources, key = { _, s -> s.sourceId }) { _, s ->
                        SourceRow(s, s.sourceId == recommended) { onPick(s) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceRow(s: SourceInfo, recommended: Boolean, onPick: () -> Unit) {
    val source = rememberSource()
    val hf = rememberHoverFocus(source)
    val shape = RoundedCornerShape(10.dp)
    val bg by animateColorAsState(if (hf.active && s.playable) FtColors.SurfaceHighlight else FtColors.SurfaceRaised)
    Row(
        Modifier.fillMaxWidth().testTag("source:${s.sourceId}").clip(shape).background(bg).focusRing(hf.focused, shape)
            .ftClickable(source, enabled = s.playable, onClickLabel = "Play this version", onClick = onPick)
            .padding(FtSpacing.m + 2.dp),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).alpha(if (s.playable) 1f else 0.62f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs + 1.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                Text(s.label, style = FtType.bodyStrong.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (s.releaseName.isNotBlank()) {
                Text(
                    s.releaseName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = FtType.caption.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = FtColors.TextTertiary),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                Format.size(s.sizeBytes)?.let { Text(it, style = FtType.label.copy(color = FtColors.TextSecondary)) }
                if (recommended) Badge("RECOMMENDED", color = FtColors.Accent)
                if (s.inLibrary) Badge("IN LIBRARY", color = FtColors.Teal) else if (s.cached) Badge("CACHED", color = FtColors.Teal)
                if (!s.playable) Badge("NOT PLAYABLE", color = FtColors.Warning)
            }
            if (!s.playable && s.reason != null) {
                Text(s.reason!!, style = FtType.caption.copy(fontSize = 12.sp, color = FtColors.Warning), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (s.playable) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(50)).background(if (hf.active) FtColors.Accent else FtColors.SurfaceHighlight), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp), tint = if (hf.active) FtColors.OnAccent else FtColors.TextSecondary)
            }
        }
    }
}
