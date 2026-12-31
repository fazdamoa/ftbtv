package app.ftbtv.feature.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.model.SubtitleResult
import app.ftbtv.core.player.TrackInfo
import app.ftbtv.core.player.TrackLabels
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.SubtitlePreview
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.OnlineSubtitlesUi
import app.ftbtv.feature.tv.account.subtitleOptionRows
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import app.ftbtv.feature.tv.focus.trapFocus
import app.ftbtv.feature.tv.focus.tryFocus
import app.ftbtv.feature.tv.ui.Badge
import app.ftbtv.feature.tv.ui.MessageState
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.SidePanel
import app.ftbtv.feature.tv.ui.Spinner
import app.ftbtv.feature.tv.ui.TvChip
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.contentColor
import app.ftbtv.feature.tv.ui.inherit
import app.ftbtv.core.ui.components.SubtitleSync

/**
 * Subtitles: Off, the file's tracks (and attached downloads), then "Search online…" (when the server has
 * OpenSubtitles) and "Subtitle appearance…".
 */
@Composable
internal fun SubtitlesPanel(
    tracks: List<TrackInfo>,
    online: OnlineSubtitlesUi,
    style: SubtitleStyle,
    onPick: (String?) -> Unit,
    onSearchOnline: () -> Unit,
    onAppearance: () -> Unit,
    subtitleDelayMs: Long = 0,
    /** Opens the sync panel; null hides the row. */
    onSync: (() -> Unit)? = null,
) {
    val first = remember { FocusRequester() }
    val rows: List<TrackInfo?> = listOf<TrackInfo?>(null) + tracks
    val selectedIndex = rows.indexOfFirst { it?.selected ?: tracks.none { t -> t.selected } }.coerceAtLeast(0)
    SidePanel("Subtitles") {
        LazyColumn(Modifier.fillMaxSize().trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs), contentPadding = PaddingValues(bottom = FtSpacing.xxl)) {
            items(rows.size, key = { rows[it]?.id ?: "off" }) { i ->
                val t = rows[i]
                val selected = t?.selected ?: tracks.none { it.selected }
                PanelRow(onClick = { onPick(t?.id) }, modifier = if (i == selectedIndex) Modifier.focusRequester(first) else Modifier, enabled = t?.supported ?: true) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                        Box(Modifier.size(20.dp)) { if (selected) Icon(Icons.Default.Check, null, Modifier.size(20.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(t?.label ?: "Off", style = TvType.bodyStrong.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            when {
                                t != null && !t.supported -> Text("Not supported on this TV", style = TvType.caption.inherit())
                                t?.externalId != null -> Text("Downloaded for this playback", style = TvType.caption.inherit())
                            }
                        }
                    }
                }
            }
            item(key = "divider") { Box(Modifier.padding(vertical = FtSpacing.s, horizontal = FtSpacing.l).fillMaxWidth().height(1.dp).background(FtColors.Outline)) }
            if (online.available) {
                item(key = "online") {
                    PanelRow(onClick = onSearchOnline) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                            Icon(Icons.Default.Search, null, Modifier.size(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Search online…", style = TvType.bodyStrong.inherit())
                                Text(
                                    listOfNotNull("OpenSubtitles", online.downloadsRemaining?.let { "$it downloads left today" }).joinToString(" · "),
                                    style = TvType.caption.inherit(), maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            if (onSync != null && tracks.any { it.selected }) {
                item(key = "sync") {
                    PanelRow(onClick = onSync) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { Text("±", style = TvType.bodyStrong.inherit()) }
                            Column(Modifier.weight(1f)) {
                                Text("Subtitle sync…", style = TvType.bodyStrong.inherit())
                                Text(SubtitleSync.summary(subtitleDelayMs), style = TvType.caption.inherit(), maxLines = 1)
                            }
                        }
                    }
                }
            }
            item(key = "appearance") {
                PanelRow(onClick = onAppearance) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                        Box(Modifier.size(20.dp).clip(FtShapes.chip).background(contentColor().copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                            Text("Aa", style = TvType.badge.inherit())
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Subtitle appearance…", style = TvType.bodyStrong.inherit())
                            Text(style.summary, style = TvType.caption.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { first.tryFocus() }
}

/**
 * Subtitle sync: each row shifts the subtitles straight away (the panel stays open, subtitles stay visible at
 * the bottom). Later = subtitles appear after the speech they were showing before.
 */
@Composable
internal fun SyncPanel(delayMs: Long, onDelta: (Long) -> Unit, onReset: () -> Unit) {
    val first = remember { FocusRequester() }
    val rows = listOf(
        "Later  +0.1 s" to 100L, "Later  +1 s" to 1_000L, "Earlier  −0.1 s" to -100L, "Earlier  −1 s" to -1_000L,
    )
    SidePanel("Subtitle sync", subtitle = SubtitleSync.summary(delayMs)) {
        LazyColumn(Modifier.fillMaxSize().trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs), contentPadding = PaddingValues(bottom = FtSpacing.xxl)) {
            items(rows.size, key = { rows[it].second }) { i ->
                val (label, step) = rows[i]
                PanelRow(onClick = { onDelta(step) }, modifier = if (i == 0) Modifier.focusRequester(first) else Modifier) {
                    Text(label, style = TvType.bodyStrong.inherit())
                }
            }
            item(key = "reset") {
                PanelRow(onClick = onReset, enabled = delayMs != 0L) {
                    Column {
                        Text("Reset", style = TvType.bodyStrong.inherit())
                        Text("Currently ${SubtitleSync.value(delayMs)}", style = TvType.caption.inherit())
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { first.tryFocus() }
}

/** OpenSubtitles results for one language, with a language switcher. Picking one downloads and attaches it. */
@Composable
internal fun OnlineSubtitlesPanel(
    online: OnlineSubtitlesUi,
    title: String?,
    onLanguage: (String) -> Unit,
    onPick: (SubtitleResult) -> Unit,
) {
    val firstResult = remember { FocusRequester() }
    val languageChip = remember { FocusRequester() }
    val langName = TrackLabels.languageName(online.language) ?: online.language
    SidePanel("Search online", subtitle = listOfNotNull(title, "OpenSubtitles · $langName").joinToString(" · ")) {
        Column(Modifier.fillMaxSize().trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), contentPadding = PaddingValues(vertical = FtSpacing.xs, horizontal = FtSpacing.xxs)) {
                items(online.languages, key = { it }) { code ->
                    val selected = code == online.language
                    TvChip(
                        TrackLabels.languageName(code) ?: code, selected, { if (!selected) onLanguage(code) },
                        if (selected) Modifier.focusRequester(languageChip) else Modifier,
                    )
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    online.loading -> Column(Modifier.fillMaxWidth().padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
                        Spinner()
                        Text("Searching OpenSubtitles…", style = TvType.body)
                    }
                    online.error != null && online.results.isEmpty() ->
                        MessageState("Couldn't search subtitles", online.error, Modifier.fillMaxWidth(), isError = true)
                    online.searched && online.results.isEmpty() ->
                        MessageState("No $langName subtitles found", "Try another language.", Modifier.fillMaxWidth())
                    else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs), contentPadding = PaddingValues(bottom = FtSpacing.xxl)) {
                        if (online.error != null) item(key = "error") {
                            Text(online.error!!, Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), style = TvType.bodyStrong.copy(color = FtColors.Error))
                        }
                        items(online.results, key = { it.subtitleId }) { r ->
                            ResultRow(
                                r, fetching = online.fetchingId == r.subtitleId, attached = r.subtitleId in online.attachedIds,
                                onClick = { if (online.fetchingId == null) onPick(r) },
                                modifier = if (r === online.results.first()) Modifier.focusRequester(firstResult) else Modifier,
                            )
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(online.loading, online.results.isEmpty()) {
        if (!online.loading && online.results.isNotEmpty()) firstResult.tryFocus() else languageChip.tryFocus()
    }
}

@Composable
private fun ResultRow(r: SubtitleResult, fetching: Boolean, attached: Boolean, onClick: () -> Unit, modifier: Modifier) {
    PanelRow(onClick, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                    Text(TrackLabels.languageName(r.language) ?: r.language, style = TvType.bodyStrong.inherit())
                    val c = contentColor()
                    val onFocus = c == FtColors.OnAccent
                    if (r.hashMatch) Badge("EXACT MATCH", color = if (onFocus) c else FtColors.Teal, outlined = false)
                    if (r.hearingImpaired) Badge("SDH", color = if (onFocus) c else FtColors.TextSecondary)
                    if (r.forced) Badge("FORCED", color = if (onFocus) c else FtColors.Warning)
                }
                Text(r.release ?: "Release not specified", style = TvType.caption.inherit(), color = contentColor().copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Format.downloads(r.downloads), style = TvType.caption.inherit())
            }
            when {
                fetching -> Spinner(size = 20.dp, color = contentColor())
                attached -> Icon(Icons.Default.Check, "Added", Modifier.size(20.dp))
            }
        }
    }
}

/** In-player "Subtitle appearance": a preview plus the same option rows as Settings; changes apply live. */
@Composable
internal fun AppearancePanel(style: SubtitleStyle, onChange: (SubtitleStyle) -> Unit) {
    val restorer = rememberFocusRestorer()
    SidePanel("Subtitle appearance", subtitle = "Changes apply straight away") {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            SubtitlePreview(style, tv = true, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(FtShapes.card).background(Color.Black))
            LazyColumn(Modifier.fillMaxWidth().weight(1f).trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs), contentPadding = PaddingValues(bottom = FtSpacing.xl)) {
                subtitleOptionRows(style, onChange, restorer)
            }
        }
    }
    LaunchedEffect(Unit) { restorer.restore("sub:size") }
}
