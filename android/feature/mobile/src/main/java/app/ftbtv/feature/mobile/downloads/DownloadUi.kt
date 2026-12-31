package app.ftbtv.feature.mobile.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ftbtv.core.data.downloads.DownloadEntry
import app.ftbtv.core.data.downloads.DownloadPhase
import app.ftbtv.core.player.DownloadLimits
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.DownloadsUiState
import app.ftbtv.core.ui.vm.ItemDownloadUiState
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.feature.mobile.catalog.ChoiceChip
import app.ftbtv.feature.mobile.detail.VersionsSheetContent
import app.ftbtv.feature.mobile.ui.MessageState
import app.ftbtv.feature.mobile.ui.PrimaryButton
import app.ftbtv.feature.mobile.ui.SecondaryButton

/** Short status for badges: "Downloaded", "42%", "Waiting for Wi-Fi"… */
fun DownloadEntry.shortStatus(): String = when (status.phase) {
    DownloadPhase.Done -> "Downloaded"
    DownloadPhase.Running -> status.fraction?.let { "${(it * 100).toInt()}%" } ?: "Downloading"
    DownloadPhase.Queued -> "Queued"
    DownloadPhase.Paused -> status.reason ?: "Paused"
    DownloadPhase.Failed -> "Failed"
}

fun DownloadEntry?.icon(): ImageVector = when (this?.status?.phase) {
    DownloadPhase.Done -> Icons.Rounded.DownloadDone
    DownloadPhase.Failed -> Icons.Rounded.ErrorOutline
    null -> Icons.Rounded.Download
    else -> Icons.Rounded.DownloadForOffline
}

fun heightLabel(h: Int?) = h?.let { "${it}p" } ?: "Best for screen"
fun sizeLabel(gb: Int) = if (gb > 0) "$gb GB" else "No limit"

class DownloadSheetActions(
    val onStart: (sourceId: String?) -> Unit = {},
    val onLimits: (DownloadLimits) -> Unit = {},
    val onShowVersions: () -> Unit = {},
    val onHideVersions: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onPlay: () -> Unit = {},
)

/** Bottom-sheet body for one movie/episode: status if downloading/downloaded, else defaults + "change". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadSheetContent(title: String, state: ItemDownloadUiState, actions: DownloadSheetActions) {
    val versions = state.versions
    if (versions != null) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = actions.onHideVersions) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            }
            VersionsSheetContent(
                SourcesUiState(versions.loading, versions.sources, versions.error),
                onPick = { actions.onStart(it.sourceId) },
                onRetry = actions.onShowVersions,
                title = "Download a version",
                subtitle = "Within ${state.limits.label}. Others show why they're excluded.",
            )
        }
        return
    }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = FtSpacing.l).padding(bottom = FtSpacing.l)) {
        Text(title, style = FtType.headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(FtSpacing.s))
        val entry = state.entry
        if (entry != null) {
            EntryStatus(entry)
            Spacer(Modifier.height(FtSpacing.l))
            if (entry.status.phase == DownloadPhase.Done) {
                PrimaryButton("Play", Icons.Rounded.PlayArrow, actions.onPlay, Modifier.fillMaxWidth())
                Spacer(Modifier.height(FtSpacing.s))
            }
            if (entry.status.phase == DownloadPhase.Failed) {
                PrimaryButton("Download again", Icons.Rounded.Download, { actions.onStart(null) }, Modifier.fillMaxWidth(), enabled = !state.starting)
                Spacer(Modifier.height(FtSpacing.s))
            }
            SecondaryButton(if (entry.status.phase == DownloadPhase.Done) "Delete download" else "Cancel download", Icons.Rounded.Delete, actions.onDelete, Modifier.fillMaxWidth())
            return@Column
        }
        Text(state.limits.label, style = FtType.bodyStrong)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.wifiOnly) Icon(Icons.Rounded.Wifi, null, Modifier.size(14.dp), tint = FtColors.TextSecondary)
            if (state.wifiOnly) Spacer(Modifier.width(4.dp))
            Text(
                if (state.wifiOnly) "Waits for Wi-Fi. The best version for this phone within these limits." else "The best version for this phone within these limits.",
                style = FtType.caption,
            )
        }
        Spacer(Modifier.height(FtSpacing.m))
        if (state.starting) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
            Text(state.progressMessage ?: "Preparing…", Modifier.padding(top = 6.dp), style = FtType.caption)
        } else {
            PrimaryButton("Download", Icons.Rounded.Download, { actions.onStart(null) }, Modifier.fillMaxWidth())
        }
        state.error?.let { Text(it, Modifier.padding(top = FtSpacing.s), style = FtType.caption.copy(color = FtColors.Error)) }

        Spacer(Modifier.height(FtSpacing.l))
        Text("Resolution", style = FtType.label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            DownloadLimits.HEIGHTS.forEach { h -> ChoiceChip(heightLabel(h), state.limits.maxHeight == h, { actions.onLimits(state.limits.copy(maxHeight = h)) }) }
        }
        Spacer(Modifier.height(FtSpacing.s))
        Text("Maximum size", style = FtType.label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            DownloadLimits.SIZES_GB.forEach { gb -> ChoiceChip(sizeLabel(gb), state.limits.maxSizeGb == gb, { actions.onLimits(state.limits.copy(maxSizeGb = gb)) }) }
        }
        Spacer(Modifier.height(FtSpacing.s))
        TextButton(onClick = actions.onShowVersions, enabled = !state.starting) {
            Icon(Icons.Rounded.Layers, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Choose a specific version…")
        }
        Text("Defaults are in Settings → Downloads.", style = FtType.caption)
    }
}

@Composable
private fun EntryStatus(entry: DownloadEntry) {
    val s = entry.status
    Text(entry.record.source.label, style = FtType.bodyStrong, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val sizes = listOfNotNull(
        Format.size(s.bytes).takeIf { s.phase != DownloadPhase.Done },
        Format.size(s.totalBytes ?: entry.record.source.sizeBytes),
    ).joinToString(" of ")
    Text(listOf(entry.shortStatus(), sizes).filter { it.isNotBlank() }.joinToString("  ·  "), style = FtType.caption.copy(color = if (s.phase == DownloadPhase.Failed) FtColors.Error else FtColors.TextSecondary))
    if (s.phase != DownloadPhase.Done && s.phase != DownloadPhase.Failed) {
        Spacer(Modifier.height(6.dp))
        val f = s.fraction
        if (f != null) LinearProgressIndicator({ f }, Modifier.fillMaxWidth(), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
        else LinearProgressIndicator(Modifier.fillMaxWidth(), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
    }
    if (s.phase == DownloadPhase.Failed && s.reason != null) Text(s.reason!!, style = FtType.caption.copy(color = FtColors.Error))
}

class DownloadsActions(
    val onBack: () -> Unit = {},
    val onPlay: (itemId: String) -> Unit = {},
    val onOpen: (itemId: String) -> Unit = {},
    val onDelete: (itemId: String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsContent(state: DownloadsUiState, actions: DownloadsActions, bottomPadding: androidx.compose.ui.unit.Dp = 0.dp) {
    var confirmDelete by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        TopAppBar(
            title = { Text("Downloads") },
            navigationIcon = { IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = FtColors.Background),
        )
        when {
            state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = FtColors.Accent) }
            state.entries.isEmpty() -> MessageState(
                Icons.Rounded.DownloadForOffline, "No downloads",
                body = "Use Download on a movie or episode to watch it without a connection.",
            )
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding + FtSpacing.xl)) {
                item("space") {
                    Text(
                        listOfNotNull(Format.size(state.usedBytes)?.let { "$it used" }, state.freeBytes?.let { Format.size(it) }?.let { "$it free" }).joinToString("  ·  "),
                        Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.xs), style = FtType.caption,
                    )
                }
                items(state.entries, key = { it.record.itemId }) { e -> DownloadRow(e, actions, onDelete = { confirmDelete = e.record.itemId }) }
            }
        }
    }
    confirmDelete?.let { id ->
        val title = state.entries.firstOrNull { it.record.itemId == id }?.record?.card?.title ?: "this download"
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete download?") },
            text = { Text("$title will be removed from this phone.") },
            confirmButton = { TextButton(onClick = { actions.onDelete(id); confirmDelete = null }) { Text("Delete", color = FtColors.Error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Keep") } },
            containerColor = FtColors.SurfaceRaised,
        )
    }
}

@Composable
private fun DownloadRow(e: DownloadEntry, actions: DownloadsActions, onDelete: () -> Unit) {
    val card = e.record.card
    val done = e.status.phase == DownloadPhase.Done
    Row(
        Modifier.fillMaxWidth().clickable { if (done) actions.onPlay(card.id) else actions.onOpen(card.id) }
            .padding(horizontal = FtSpacing.l, vertical = FtSpacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(120.dp).aspectRatio(16f / 9f).clip(FtShapes.card).background(FtColors.SurfaceRaised)) {
            FtImage(card.images.still ?: card.images.backdrop ?: card.images.poster, card.title, Modifier.fillMaxSize())
            if (done) {
                Box(Modifier.align(Alignment.Center).size(30.dp).clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color(0x99000000)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.PlayArrow, "Play", Modifier.size(18.dp), tint = androidx.compose.ui.graphics.Color.White)
                }
            }
        }
        Spacer(Modifier.width(FtSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(card.title, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            card.subtitle?.let { Text(it, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val size = Format.size(e.status.totalBytes ?: e.record.source.sizeBytes)
            Text(
                listOfNotNull(e.shortStatus(), e.record.source.resolution.takeIf { it != "unknown" }, size).joinToString("  ·  "),
                style = FtType.caption.copy(color = if (e.status.phase == DownloadPhase.Failed) FtColors.Error else FtColors.TextSecondary),
            )
            if (!done && e.status.phase != DownloadPhase.Failed) {
                Spacer(Modifier.height(4.dp))
                val f = e.status.fraction
                if (f != null) LinearProgressIndicator({ f }, Modifier.fillMaxWidth(), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
                else LinearProgressIndicator(Modifier.fillMaxWidth(), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
            }
        }
        IconButton(onClick = onDelete) { Icon(Icons.Rounded.Delete, if (done) "Delete" else "Cancel", tint = FtColors.TextTertiary) }
    }
}
