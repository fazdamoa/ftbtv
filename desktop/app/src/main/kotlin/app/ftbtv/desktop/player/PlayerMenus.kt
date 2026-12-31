package app.ftbtv.desktop.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ftbtv.core.player.TrackInfo
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.SubtitleSync
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.OnlineSubtitlesUi
import app.ftbtv.core.ui.vm.PlayerUiState
import app.ftbtv.desktop.settings.SubtitleStyleOptions
import java.util.Locale

/** The open panel above the bottom-right controls: audio, subtitles (+ timing), online search, appearance. */
@Composable
internal fun PlayerMenuPanel(menu: PlayerMenu, state: PlayerUiState, actions: PlayerActions, modifier: Modifier = Modifier) {
    Column(
        modifier
            .width(380.dp)
            .heightIn(max = 520.dp)
            .clip(FtShapes.cardLarge)
            .background(Color(0xF2121219))
            .border(1.dp, Color(0x26FFFFFF), FtShapes.cardLarge)
            // Clicks inside the panel must not reach the video (play/pause).
            .clickable(enabled = true, indication = null, interactionSource = null) { actions.onActivity() }
            .testTag(PlayerTags.MENU),
    ) {
        when (menu) {
            PlayerMenu.Audio -> AudioMenu(state, actions)
            PlayerMenu.Subtitles -> SubtitleMenu(state, actions)
            PlayerMenu.Online -> OnlineMenu(state.online, actions)
            PlayerMenu.Appearance -> {
                MenuHeader("Subtitle appearance", onBack = { actions.onMenu(PlayerMenu.Subtitles) })
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = FtSpacing.m)) {
                    SubtitleStyleOptions(state.subtitleStyle, actions.onSubtitleStyle, compact = true)
                }
            }
        }
    }
}

@Composable
private fun MenuHeader(title: String, onBack: (() -> Unit)? = null, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = FtSpacing.s, end = FtSpacing.l, top = FtSpacing.s, bottom = FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            Box(Modifier.size(36.dp).clip(FtShapes.pill).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", Modifier.size(20.dp), tint = Color.White)
            }
        } else {
            Spacer(Modifier.width(FtSpacing.s))
        }
        Text(title, style = FtType.title, modifier = Modifier.weight(1f).padding(start = FtSpacing.xs, top = FtSpacing.xs, bottom = FtSpacing.xs))
        trailing?.let { Text(it, style = FtType.caption) }
    }
}

@Composable
private fun AudioMenu(state: PlayerUiState, actions: PlayerActions) {
    MenuHeader("Audio")
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = FtSpacing.s)) {
        if (state.tracks.audio.isEmpty()) {
            Text("No audio tracks yet", style = FtType.body, modifier = Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s))
        }
        state.tracks.audio.forEach { t ->
            TrackRow(t.label, t.selected, t.supported, PlayerTags.audioTrack(t.id), note = trackNote(t)) { actions.onSelectAudio(t.id) }
        }
    }
}

private fun trackNote(t: TrackInfo): String? = when {
    !t.supported -> "Not supported on this PC"
    t.forced -> "Forced"
    t.externalId != null -> "Downloaded for this playback"
    else -> null
}

@Composable
private fun SubtitleMenu(state: PlayerUiState, actions: PlayerActions) {
    MenuHeader("Subtitles")
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = FtSpacing.s)) {
        TrackRow("Off", state.tracks.subtitlesOff, true, PlayerTags.MENU_OFF) { actions.onSelectSubtitle(null) }
        state.tracks.subtitles.forEach { t ->
            TrackRow(t.label, t.selected, t.supported, PlayerTags.subtitleTrack(t.id), note = trackNote(t)) { actions.onSelectSubtitle(t.id) }
        }
        HorizontalDivider(Modifier.padding(vertical = FtSpacing.xs), color = Color(0x1FFFFFFF))
        if (state.online.available) {
            NavRow(Icons.Filled.Search, "Search online…", "OpenSubtitles", PlayerTags.SEARCH_ONLINE) {
                actions.onMenu(PlayerMenu.Online)
                if (!state.online.searched || state.online.error != null) actions.onSearchOnline(null)
            }
        }
        NavRow(PlayerIcons.Subtitles, "Appearance…", state.subtitleStyle.summary, "player.menu.appearance") { actions.onMenu(PlayerMenu.Appearance) }
        SubtitleTiming(state.playback.subtitleDelayMs, actions)
    }
}

@Composable
private fun SubtitleTiming(delayMs: Long, actions: PlayerActions) {
    Column(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Subtitle timing", style = FtType.bodyStrong, modifier = Modifier.weight(1f))
            Text(SubtitleSync.value(delayMs), style = FtType.bodyStrong.copy(color = if (delayMs == 0L) FtColors.TextSecondary else FtColors.Accent))
        }
        Text(SubtitleSync.summary(delayMs) + "  ·  keys [ and ]", style = FtType.caption)
        Spacer(Modifier.size(FtSpacing.s))
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            SubtitleSync.STEPS_MS.forEach { step ->
                val tag = when (step) {
                    -100L -> PlayerTags.DELAY_MINUS
                    100L -> PlayerTags.DELAY_PLUS
                    else -> "player.menu.delay$step"
                }
                MenuChip(SubtitleSync.stepLabel(step), tag) { actions.onSubtitleDelay(step) }
            }
            Spacer(Modifier.weight(1f))
            if (delayMs != 0L) MenuChip("Reset", "player.menu.delayReset", actions.onResetSubtitleDelay)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OnlineMenu(online: OnlineSubtitlesUi, actions: PlayerActions) {
    MenuHeader("Search online", onBack = { actions.onMenu(PlayerMenu.Subtitles) }, trailing = online.downloadsRemaining?.let { "$it downloads left today" })
    FlowRow(Modifier.padding(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.xs), verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
        online.languages.forEach { lang ->
            MenuChip(languageName(lang), "player.menu.lang.$lang", selected = lang == online.language) { actions.onSearchOnline(lang) }
        }
    }
    Spacer(Modifier.size(FtSpacing.s))
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = FtSpacing.s)) {
        when {
            online.loading -> Row(Modifier.padding(FtSpacing.l), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(FtSpacing.s))
                Text("Searching OpenSubtitles…", style = FtType.body)
            }
            online.error != null -> Text(online.error.orEmpty(), style = FtType.body.copy(color = FtColors.Warning), modifier = Modifier.padding(FtSpacing.l))
            online.searched && online.results.isEmpty() -> Text("Nothing found in ${languageName(online.language)}.", style = FtType.body, modifier = Modifier.padding(FtSpacing.l))
        }
        online.results.forEach { r ->
            val attached = r.subtitleId in online.attachedIds
            val fetching = online.fetchingId == r.subtitleId
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = online.fetchingId == null && !attached) { actions.onPickOnline(r) }
                    .padding(horizontal = FtSpacing.l, vertical = FtSpacing.s)
                    .testTag(PlayerTags.onlineResult(r.subtitleId)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(r.label.ifBlank { languageName(r.language) }, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    r.release?.let { Text(it, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    val tags = listOfNotNull(
                        "Exact match".takeIf { r.hashMatch }, "Hearing impaired".takeIf { r.hearingImpaired }, "Forced".takeIf { r.forced },
                        Format.downloads(r.downloads).takeIf { r.downloads > 0 },
                    )
                    if (tags.isNotEmpty()) Text(tags.joinToString(" · "), style = FtType.caption.copy(color = if (r.hashMatch) FtColors.Teal else FtColors.TextTertiary))
                }
                when {
                    fetching -> CircularProgressIndicator(Modifier.size(18.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                    attached -> Icon(Icons.Filled.Check, "Added", Modifier.size(20.dp), tint = FtColors.Accent)
                }
            }
        }
    }
}

@Composable
private fun TrackRow(label: String, selected: Boolean, supported: Boolean, tag: String, note: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = supported, onClick = onClick).padding(horizontal = FtSpacing.l, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (selected) Icon(Icons.Filled.Check, "Selected", Modifier.size(20.dp), tint = FtColors.Accent)
        }
        Spacer(Modifier.width(FtSpacing.s))
        Column(Modifier.weight(1f)) {
            Text(
                label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = FtType.bodyStrong.copy(color = if (!supported) FtColors.TextTertiary else if (selected) FtColors.TextPrimary else FtColors.TextSecondary),
            )
            note?.let { Text(it, style = FtType.caption) }
        }
    }
}

@Composable
private fun NavRow(icon: ImageVector, label: String, detail: String?, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = FtSpacing.l, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = FtColors.TextSecondary)
        Spacer(Modifier.width(FtSpacing.m))
        Column(Modifier.weight(1f)) {
            Text(label, style = FtType.bodyStrong)
            detail?.let { Text(it, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = FtColors.TextTertiary)
    }
}

@Composable
private fun MenuChip(label: String, tag: String, onClick: () -> Unit) = MenuChip(label, tag, selected = false, onClick = onClick)

@Composable
private fun MenuChip(label: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = FtType.label.copy(color = if (selected) FtColors.OnAccent else FtColors.TextPrimary),
        modifier = Modifier
            .clip(FtShapes.pill)
            .background(if (selected) FtColors.Accent else Color(0x1FFFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = FtSpacing.m, vertical = 6.dp)
            .testTag(tag),
    )
}

/** "de" → "German" (in English, like the rest of the UI). */
internal fun languageName(code: String): String =
    Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }
