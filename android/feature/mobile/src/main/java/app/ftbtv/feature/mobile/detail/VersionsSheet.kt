package app.ftbtv.feature.mobile.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.feature.mobile.ui.ErrorState
import app.ftbtv.feature.mobile.ui.MessageState
import app.ftbtv.feature.mobile.ui.Skeleton
import app.ftbtv.feature.mobile.ui.Tag

/** Body of the "Versions" bottom sheet (`POST /v1/items/{id}/sources`). Playable first; tap one to play it. */
@Composable
fun VersionsSheetContent(state: SourcesUiState, onPick: (SourceInfo) -> Unit, onRetry: () -> Unit, title: String = "Versions", subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Column(Modifier.padding(horizontal = FtSpacing.l).padding(bottom = FtSpacing.s)) {
            Text(title, style = FtType.headline)
            Text(subtitle ?: "Pick a release. Cached ones start instantly.", style = FtType.body)
        }
        when {
            state.loading -> {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
                Text("Searching releases… this can take a few seconds.", Modifier.padding(FtSpacing.l), style = FtType.caption)
                repeat(3) {
                    Column(Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Skeleton(Modifier.fillMaxWidth(0.7f).height(16.dp), RoundedCornerShape(3.dp))
                        Skeleton(Modifier.fillMaxWidth(0.9f).height(11.dp), RoundedCornerShape(3.dp))
                    }
                }
            }
            state.error != null -> ErrorState(state.error!!, onRetry)
            state.sources.isEmpty() -> MessageState(Icons.Rounded.Layers, "No versions found", body = "Nothing is available for this title yet. You can request it.")
            else -> LazyColumn(Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = FtSpacing.l)) {
                items(state.sources, key = { it.sourceId }) { SourceRow(it, onPick) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceRow(source: SourceInfo, onPick: (SourceInfo) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = source.playable) { onPick(source) }.padding(horizontal = FtSpacing.l, vertical = FtSpacing.m),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier.size(40.dp).clip(FtShapes.cardLarge).background(if (source.playable) FtColors.Accent.copy(alpha = 0.14f) else FtColors.SurfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (source.playable) Icons.Rounded.PlayArrow else Icons.Rounded.Block, null, tint = if (source.playable) FtColors.Accent else FtColors.TextTertiary)
        }
        Spacer(Modifier.width(FtSpacing.m))
        Column(Modifier.weight(1f).alpha(if (source.playable) 1f else 0.75f)) {
            Text(source.label, style = FtType.bodyStrong, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(source.releaseName, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Format.size(source.sizeBytes)?.let { Tag(it) }
                if (source.inLibrary) Tag("IN LIBRARY", color = FtColors.Accent, filled = true)
                if (source.cached) Tag("CACHED", color = FtColors.Teal, filled = true)
                else Tag("NOT CACHED", color = FtColors.TextSecondary)
            }
            if (!source.playable) {
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Block, null, Modifier.size(14.dp), tint = FtColors.Warning)
                    Spacer(Modifier.width(4.dp))
                    Text(source.reason ?: "Can't play on this device", style = FtType.caption.copy(color = FtColors.Warning))
                }
            } else if (source.cached || source.inLibrary) {
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (source.inLibrary) Icons.Rounded.CheckCircle else Icons.Rounded.Bolt, null, Modifier.size(14.dp), tint = FtColors.Success)
                    Spacer(Modifier.width(4.dp))
                    Text("Starts instantly", style = FtType.caption.copy(color = FtColors.Success))
                }
            }
        }
    }
}
