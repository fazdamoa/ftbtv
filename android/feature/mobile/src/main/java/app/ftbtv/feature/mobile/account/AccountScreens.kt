package app.ftbtv.feature.mobile.account

import androidx.compose.ui.platform.LocalContext
import app.ftbtv.core.ui.vm.InviteUi
import androidx.compose.material.icons.rounded.PersonAdd
import app.ftbtv.core.player.DownloadLimits
import app.ftbtv.feature.mobile.downloads.heightLabel
import app.ftbtv.feature.mobile.downloads.sizeLabel
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tablet
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.update.UpdateProgress
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.CardFields
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.Quality
import app.ftbtv.core.model.Session
import app.ftbtv.core.player.CastState
import app.ftbtv.core.ui.components.About
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.portrait
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.RequestsUiState
import app.ftbtv.core.ui.vm.SettingsUiState
import app.ftbtv.core.ui.vm.UpdateCheck
import app.ftbtv.feature.mobile.ui.CastButton
import app.ftbtv.feature.mobile.ui.ErrorState
import app.ftbtv.feature.mobile.ui.MessageState
import app.ftbtv.feature.mobile.ui.Skeleton
import app.ftbtv.feature.mobile.ui.Tag
import java.time.Duration
import java.time.Instant

// ------------------------------------------------------------------ Requests

class RequestsActions(
    val onOpen: (itemId: String) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onCast: () -> Unit = {},
    val onSearch: () -> Unit = {},
)

/** "2 h ago" from an ISO timestamp. */
fun relativeTime(iso: String?, now: Instant = Instant.now()): String? {
    val t = iso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
    val d = Duration.between(t, now)
    return when {
        d.isNegative || d.toMinutes() < 1 -> "just now"
        d.toMinutes() < 60 -> "${d.toMinutes()} min ago"
        d.toHours() < 24 -> "${d.toHours()} h ago"
        d.toDays() < 30 -> "${d.toDays()} d ago"
        else -> t.toString().take(10)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RequestsContent(state: RequestsUiState, titles: Map<String, CardFields>, castState: CastState, actions: RequestsActions, bottomPadding: Dp = 0.dp, now: Instant = Instant.now()) {
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        TopAppBar(
            title = { Text("Requests") },
            actions = { CastButton(castState, actions.onCast) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = FtColors.Background),
        )
        PullToRefreshBox(isRefreshing = false, onRefresh = actions.onRefresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding + FtSpacing.xl)) {
                when {
                    state.loading && state.jobs.isEmpty() -> items(4) { JobSkeleton() }
                    state.error != null && state.jobs.isEmpty() -> item { ErrorState(state.error!!, actions.onRefresh) }
                    state.jobs.isEmpty() -> item {
                        MessageState(
                            Icons.Rounded.Inbox, "No requests yet",
                            body = "When something isn't cached, request it from its page. Downloads and followed shows show up here.",
                            actionLabel = "Find something", onAction = actions.onSearch,
                        )
                    }
                    else -> {
                        item {
                            Text("Titles download in the background on the server. They appear in your library when ready.",
                                Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.xs), style = FtType.caption)
                        }
                        items(state.jobs, key = { it.jobId }) { JobRow(it, titles[it.itemId], now) { actions.onOpen(it.itemId) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun JobRow(job: Job, title: CardFields?, now: Instant, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = FtSpacing.l, vertical = FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 48.dp, height = 72.dp).clip(FtShapes.card)) {
            FtImage(title?.images?.portrait(), title?.title, Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(FtSpacing.m))
        Column(Modifier.weight(1f)) {
            // Episodes: subtitle is "S1 · E3 · Show"; lead with the show, then code + episode name.
            val isEpisode = job.itemId.count { it == ':' } == 2
            val parts = title?.subtitle?.split(" · ").orEmpty()
            val heading = if (isEpisode && parts.size >= 3) parts.last() else title?.title ?: job.itemId
            val episodeLine = if (isEpisode && parts.size >= 3) parts.take(2).joinToString(" · ") + " · " + title?.title else null
            Text(heading, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            episodeLine?.let { Text(it, style = FtType.caption.copy(color = FtColors.TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val kind = when (job.kind) { JobKind.Follow -> "New episode"; JobKind.Play -> "Play"; else -> "Request" }
            Text(listOfNotNull(kind, relativeTime(job.updatedAt ?: job.createdAt, now)).joinToString("  ·  "),
                style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusTag(job.status)
                job.message?.takeIf { !it.trimEnd('…', '.').equals(job.status.name, ignoreCase = true) }?.let {
                    Spacer(Modifier.width(FtSpacing.s))
                    Text(it, style = FtType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (job.status == JobStatus.Downloading || job.status == JobStatus.Searching) {
                Spacer(Modifier.height(6.dp))
                val p = job.progress
                if (p != null) LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().height(3.dp).clip(CircleShape), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
                else LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
            }
        }
    }
}

@Composable
private fun StatusTag(status: JobStatus) {
    val (text, color) = when (status) {
        JobStatus.Queued -> "QUEUED" to FtColors.TextSecondary
        JobStatus.Searching -> "SEARCHING" to FtColors.Warning
        JobStatus.Downloading -> "DOWNLOADING" to FtColors.Teal
        JobStatus.Ready -> "READY" to FtColors.Success
        JobStatus.Failed -> "FAILED" to FtColors.Error
        JobStatus.Unknown -> "PENDING" to FtColors.TextSecondary
    }
    Tag(text, color = color, filled = true)
}

@Composable
private fun JobSkeleton() {
    Row(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
        Skeleton(Modifier.size(48.dp, 72.dp))
        Spacer(Modifier.width(FtSpacing.m))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Skeleton(Modifier.size(180.dp, 14.dp))
            Skeleton(Modifier.size(120.dp, 10.dp))
        }
    }
}

// ------------------------------------------------------------------ Settings

class SettingsActions(
    /** Open Settings → Lists. */
    val onLists: () -> Unit = {},
    val onQuality: (Quality?) -> Unit = {},
    val onAutoplay: (Boolean) -> Unit = {},
    val onSubtitles: (Boolean) -> Unit = {},
    val onAudioLanguage: (String?) -> Unit = {},
    val onSubtitleLanguage: (String?) -> Unit = {},
    val onSubtitleAppearance: () -> Unit = {},
    val onAutoDownloadSubtitles: (Boolean) -> Unit = {},
    /** Open the "Change server" screen. */
    val onServer: () -> Unit = {},
    /** Open a page of the project (address compiled into the app). */
    val onOpenLink: (String) -> Unit = {},
    val onLicence: () -> Unit = {},
    val onApproveTv: () -> Unit = {},
    val onRevokeSession: (String) -> Unit = {},
    val onCheckUpdate: () -> Unit = {},
    val onInstallUpdate: (AppRelease) -> Unit = {},
    val onDownloads: () -> Unit = {},
    /** Admins: create an invite code (opens the invite dialog). */
    val onInvite: () -> Unit = {},
    val onDismissInvite: () -> Unit = {},
    val onDownloadHeight: (Int?) -> Unit = {},
    val onDownloadSize: (Int) -> Unit = {},
    val onDownloadWifiOnly: (Boolean) -> Unit = {},
    val onDemoMode: (Boolean) -> Unit = {},
    val onSignOut: () -> Unit = {},
    val onCast: () -> Unit = {},
)

/** ISO 639-1 codes offered as preferred languages (null = device language). */
val LANGUAGES = listOf(
    "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
    "nl" to "Dutch", "sv" to "Swedish", "da" to "Danish", "no" to "Norwegian", "fi" to "Finnish", "pl" to "Polish",
    "ru" to "Russian", "tr" to "Turkish", "ar" to "Arabic", "hi" to "Hindi", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese",
)

fun languageName(code: String?): String = code?.let { c -> LANGUAGES.firstOrNull { it.first == c }?.second ?: c } ?: "Device language"

fun qualityLabel(q: Quality?): String = when (q) {
    null -> "Automatic (Balanced)"
    Quality.Best -> "Best"
    Quality.Balanced -> "Balanced"
    Quality.DataSaver -> "Data saver"
}

private fun qualityHelp(q: Quality?): String = when (q) {
    null, Quality.Balanced -> "Good quality at a sensible size."
    Quality.Best -> "Largest, highest quality release your device can play."
    Quality.DataSaver -> "Smallest release that still looks good. Best on mobile data."
}

/** Invite code, with Share (message with the install link) and Copy. */
@Composable
private fun InviteDialog(invite: InviteUi, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val code = invite.code
    val until = invite.expiresAt?.let { runCatching {
        java.time.Instant.parse(it).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.getDefault()))
    }.getOrNull() }
    val message = code?.let {
        "You're invited to ftbtv.\n\n1. Install the app on an Android phone: ${invite.installUrl}\n" +
            "2. Open it and enter the server address: ${invite.serverAddress}\n" +
            "3. Tap Register and enter this invite code: $it\n\n" +
            "The code works for one account" + (until?.let { u -> " until $u" } ?: "") + "."
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FtColors.SurfaceRaised,
        title = { Text("Invite someone") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                when {
                    invite.busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(FtSpacing.m))
                        Text("Creating a code…", style = FtType.body)
                    }
                    code != null -> {
                        Text(
                            code, style = FtType.headline.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = FtColors.TextPrimary),
                            modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Text(
                            "Works for one account" + (until?.let { " until $it" } ?: "") + ". They install the app from ${ServerAddress.display(invite.installUrl)}, " +
                                "enter ${invite.serverAddress} as the server, tap Register and enter the code.",
                            style = FtType.caption,
                        )
                    }
                    else -> Text(invite.error ?: "Couldn't create a code.", style = FtType.body.copy(color = FtColors.Error))
                }
            }
        },
        confirmButton = {
            if (message != null) {
                TextButton(onClick = {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, message)
                    runCatching { context.startActivity(android.content.Intent.createChooser(send, "Send invite")) }
                }) { Text("Share") }
            }
        },
        dismissButton = {
            Row {
                if (code != null) {
                    TextButton(onClick = {
                        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("ftbtv invite", code))
                    }) { Text("Copy code") }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

private enum class SettingsDialog { Quality, AudioLang, SubLang, DownloadHeight, DownloadSize }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsContent(state: SettingsUiState, castState: CastState, actions: SettingsActions, bottomPadding: Dp = 0.dp) {
    var dialog by rememberSaveable { mutableStateOf<SettingsDialog?>(null) }
    val s = state.settings
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        TopAppBar(
            title = { Text("Settings") },
            actions = { CastButton(castState, actions.onCast) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = FtColors.Background),
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottomPadding + FtSpacing.xl)) {
            // Account
            Row(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(FtColors.Accent), contentAlignment = Alignment.Center) {
                    Text(state.user?.username?.take(1)?.uppercase() ?: "?", style = FtType.headline.copy(color = FtColors.OnAccent))
                }
                Spacer(Modifier.width(FtSpacing.m))
                Column(Modifier.weight(1f)) {
                    Text(state.user?.username ?: "Not signed in", style = FtType.title)
                    Text(ServerAddress.display(s.serverUrl) + if (s.demoMode) " · demo" else "", style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (state.user?.isAdmin == true) Tag("ADMIN", color = FtColors.Accent, filled = true)
            }

            SectionTitle("Playback")
            SettingRow(Icons.Rounded.HighQuality, "Streaming quality", qualityLabel(s.quality)) { dialog = SettingsDialog.Quality }
            SwitchRow(Icons.Rounded.SkipNext, "Auto-play next episode", "Counts down 10 seconds when the end credits start", s.autoplayNext, actions.onAutoplay)
            SwitchRow(Icons.Rounded.Subtitles, "Subtitles on by default", null, s.subtitlesEnabled, actions.onSubtitles)
            SettingRow(Icons.Rounded.Language, "Preferred audio language", languageName(s.preferredAudioLanguage)) { dialog = SettingsDialog.AudioLang }
            SettingRow(Icons.Rounded.Subtitles, "Preferred subtitle language", languageName(s.preferredSubtitleLanguage)) { dialog = SettingsDialog.SubLang }
            SettingRow(Icons.Rounded.TextFields, "Subtitle appearance", s.subtitleStyle.summary, onClick = actions.onSubtitleAppearance)
            SwitchRow(
                Icons.Rounded.CloudDownload, "Download subtitles automatically",
                if (state.onlineSubtitles == false) "Needs OpenSubtitles on the server" else "From OpenSubtitles when a title has none in your language",
                s.autoDownloadSubtitles, actions.onAutoDownloadSubtitles,
            )

            SectionTitle("Home")
            SettingRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "Lists from MDBList", "Add public lists of movies and shows as rows", onClick = actions.onLists)

            SectionTitle("Downloads")
            SettingRow(Icons.Rounded.DownloadForOffline, "My downloads", "Watch without a connection", onClick = actions.onDownloads)
            SettingRow(Icons.Rounded.HighQuality, "Download resolution", heightLabel(s.downloadMaxHeight)) { dialog = SettingsDialog.DownloadHeight }
            SettingRow(Icons.Rounded.SdStorage, "Maximum download size", sizeLabel(s.downloadMaxSizeGb)) { dialog = SettingsDialog.DownloadSize }
            SwitchRow(Icons.Rounded.Wifi, "Download on Wi-Fi only", "Downloads wait until you're on Wi-Fi", s.downloadWifiOnly, actions.onDownloadWifiOnly)

            SectionTitle("Devices")
            SettingRow(Icons.Rounded.Tv, "Sign in a TV", "Enter the code shown on your TV", onClick = actions.onApproveTv)
            if (state.user?.isAdmin == true) {
                SettingRow(Icons.Rounded.PersonAdd, "Invite someone", "A one-time code for a new account, valid 7 days", onClick = actions.onInvite)
            }
            if (state.sessionsLoading && state.sessions.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(FtSpacing.l), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
            }
            state.sessions.forEach { SessionRow(it, actions.onRevokeSession) }

            SectionTitle("Server")
            SettingRow(Icons.Rounded.Dns, "Server address", ServerAddress.display(s.serverUrl).ifBlank { "Not set" }, onClick = actions.onServer)

            SectionTitle("App")
            UpdateRow(state.update, state.install, state.appVersion, state.releasesUrl, actions)
            state.deviceProfile?.let { p ->
                SettingRow(
                    Icons.Rounded.PhoneAndroid, "This device",
                    "${p.maxWidth}×${p.maxHeight} · ${p.videoCodecs.joinToString(", ").uppercase()}" + if (p.hdr.isNotEmpty()) " · ${p.hdr.joinToString(", ").uppercase()}" else "",
                )
            }
            if (state.demoAvailable) SwitchRow(Icons.Rounded.Science, "Demo mode", "Use built-in sample data instead of the server", s.demoMode, actions.onDemoMode)
            SettingRow(Icons.AutoMirrored.Rounded.Logout, "Sign out", null, tint = FtColors.Error, onClick = actions.onSignOut)

            SectionTitle("About")
            state.sourceUrl?.let { url -> SettingRow(Icons.Rounded.Code, "Source code", ServerAddress.display(url)) { actions.onOpenLink(url) } }
            SettingRow(Icons.Rounded.Description, "Licence", "GNU General Public License, version 3", onClick = actions.onLicence)
            Column(Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                Text(About.TMDB_ATTRIBUTION, style = FtType.caption)
                Text(About.LICENCE + " " + About.ANDROID_LIBRARIES, style = FtType.caption)
            }
        }
    }

    state.invite?.let { InviteDialog(it, actions.onDismissInvite) }
    when (dialog) {
        SettingsDialog.DownloadHeight -> ChoiceDialog(
            "Download resolution", DownloadLimits.HEIGHTS, s.downloadMaxHeight, ::heightLabel,
            { if (it == null) "The highest this phone's screen can show" else null },
            onPick = { actions.onDownloadHeight(it); dialog = null }, onDismiss = { dialog = null },
        )
        SettingsDialog.DownloadSize -> ChoiceDialog(
            "Maximum download size", DownloadLimits.SIZES_GB, s.downloadMaxSizeGb, ::sizeLabel,
            { when (it) { 10 -> "Fits most 1080p films"; 0 -> "4K remuxes can be 40–80 GB"; else -> null } },
            onPick = { actions.onDownloadSize(it); dialog = null }, onDismiss = { dialog = null },
        )
        SettingsDialog.Quality -> ChoiceDialog(
            "Streaming quality", listOf(null, Quality.Best, Quality.Balanced, Quality.DataSaver), s.quality, { qualityLabel(it) }, { qualityHelp(it) },
            onPick = { actions.onQuality(it); dialog = null }, onDismiss = { dialog = null },
        )
        SettingsDialog.AudioLang -> ChoiceDialog(
            "Preferred audio language", listOf<String?>(null) + LANGUAGES.map { it.first }, s.preferredAudioLanguage, ::languageName, null,
            onPick = { actions.onAudioLanguage(it); dialog = null }, onDismiss = { dialog = null },
        )
        SettingsDialog.SubLang -> ChoiceDialog(
            "Preferred subtitle language", listOf<String?>(null) + LANGUAGES.map { it.first }, s.preferredSubtitleLanguage, ::languageName, null,
            onPick = { actions.onSubtitleLanguage(it); dialog = null }, onDismiss = { dialog = null },
        )
        null -> Unit
    }
}

@Composable
private fun SectionTitle(text: String) {
    Column {
        Spacer(Modifier.height(FtSpacing.l))
        HorizontalDivider(color = FtColors.Outline.copy(alpha = 0.5f))
        Text(text.uppercase(), Modifier.padding(start = FtSpacing.l, top = FtSpacing.l, bottom = FtSpacing.xs), style = FtType.badge.copy(color = FtColors.Accent))
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector, title: String, value: String?, tint: Color = FtColors.TextPrimary, onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = FtSpacing.l, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (tint == FtColors.TextPrimary) FtColors.TextSecondary else tint)
        Spacer(Modifier.width(FtSpacing.l))
        Column(Modifier.weight(1f)) {
            Text(title, style = FtType.bodyStrong.copy(color = tint))
            value?.let { Text(it, style = FtType.caption, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = FtSpacing.l, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = FtColors.TextSecondary)
        Spacer(Modifier.width(FtSpacing.l))
        Column(Modifier.weight(1f)) {
            Text(title, style = FtType.bodyStrong)
            subtitle?.let { Text(it, style = FtType.caption) }
        }
        Switch(
            checked, onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = FtColors.OnAccent, checkedTrackColor = FtColors.Accent, uncheckedTrackColor = FtColors.SurfaceRaised, uncheckedThumbColor = FtColors.TextSecondary, uncheckedBorderColor = FtColors.Outline),
        )
    }
}

@Composable
private fun SessionRow(session: Session, onRevoke: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = FtSpacing.l, end = FtSpacing.xs, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            when (session.deviceKind) { DeviceKind.Tv -> Icons.Rounded.Tv; DeviceKind.Tablet -> Icons.Rounded.Tablet; else -> Icons.Rounded.PhoneAndroid },
            null, Modifier.size(22.dp), tint = FtColors.TextTertiary,
        )
        Spacer(Modifier.width(FtSpacing.l))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(session.deviceName, style = FtType.body.copy(color = FtColors.TextPrimary), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (session.current && !session.deviceName.equals("This device", true)) { Spacer(Modifier.width(6.dp)); Tag("THIS DEVICE", color = FtColors.Teal, filled = true) }
            }
            relativeTime(session.lastSeenAt)?.let { Text("Last active $it", style = FtType.caption) }
        }
        if (!session.current) TextButton(onClick = { onRevoke(session.sessionId) }) { Text("Sign out", color = FtColors.Error) }
    }
}

@Composable
private fun UpdateRow(update: UpdateCheck, install: UpdateProgress, version: String, releasesUrl: String?, actions: SettingsActions) {
    val release = when (install) {
        is UpdateProgress.Downloading -> install.release
        is UpdateProgress.Ready -> install.release
        is UpdateProgress.Failed -> install.release
        UpdateProgress.Idle -> (update as? UpdateCheck.Available)?.release
    }
    if (release == null) {
        SettingRow(
            when (update) { UpdateCheck.UpToDate -> Icons.Rounded.CheckCircle; is UpdateCheck.Failed -> Icons.Rounded.Error; UpdateCheck.Checking -> Icons.Rounded.Schedule; else -> Icons.Rounded.SystemUpdate },
            "Check for updates",
            when (update) {
                UpdateCheck.Checking -> "Checking…"
                UpdateCheck.UpToDate -> "Version $version is the latest"
                is UpdateCheck.Failed -> update.message
                else -> "Version $version"
            },
            onClick = actions.onCheckUpdate,
        )
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.s).clip(FtShapes.cardLarge)
            .background(FtColors.Accent.copy(alpha = 0.10f)).padding(FtSpacing.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (install is UpdateProgress.Failed) Icons.Rounded.Error else Icons.Rounded.NewReleases, null, tint = FtColors.Accent)
            Spacer(Modifier.width(FtSpacing.s))
            val title = when (install) {
                is UpdateProgress.Downloading -> "Downloading ${release.versionName}…" + (install.fraction?.let { " ${(it * 100).toInt()}%" } ?: "")
                is UpdateProgress.Ready -> "Version ${release.versionName} is ready to install"
                is UpdateProgress.Failed -> "Couldn't update to ${release.versionName}"
                UpdateProgress.Idle -> "Update available: ${release.versionName}"
            }
            Text(title, style = FtType.bodyStrong, modifier = Modifier.weight(1f))
        }
        when (install) {
            is UpdateProgress.Downloading -> {
                val p = install.fraction
                val m = Modifier.padding(top = FtSpacing.s).fillMaxWidth().height(3.dp).clip(CircleShape)
                if (p != null) LinearProgressIndicator(progress = { p }, m, color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
                else LinearProgressIndicator(m, color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
            }
            is UpdateProgress.Failed -> Text(install.message, Modifier.padding(top = 4.dp), style = FtType.body)
            is UpdateProgress.Ready -> Text("If Android asks, allow ftbtv to install apps, then come back and tap Install.", Modifier.padding(top = 4.dp), style = FtType.body)
            UpdateProgress.Idle -> release.notes?.let { Text(it, Modifier.padding(top = 4.dp), style = FtType.body) }
        }
        Text("You have $version", Modifier.padding(top = 4.dp), style = FtType.caption)
        if (install is UpdateProgress.Failed && releasesUrl != null) {
            TextButton(onClick = { actions.onOpenLink(releasesUrl) }, modifier = Modifier.align(Alignment.End)) { Text("Get it from the project's page") }
        }
        if (install !is UpdateProgress.Downloading) {
            TextButton(onClick = { actions.onInstallUpdate(release) }, modifier = Modifier.align(Alignment.End)) {
                Icon(Icons.Rounded.CloudDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(when (install) { is UpdateProgress.Ready -> "Install"; is UpdateProgress.Failed -> "Try again"; else -> "Download & install" })
            }
        }
    }
}

@Composable
private fun <T> ChoiceDialog(
    title: String, options: List<T>, selected: T, label: (T) -> String, help: ((T) -> String?)?, onPick: (T) -> Unit, onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = FtColors.SurfaceRaised,
        title = { Text(title) },
        text = {
            LazyColumn {
                items(options) { o ->
                    Row(
                        Modifier.fillMaxWidth().selectable(o == selected, role = Role.RadioButton) { onPick(o) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(o == selected, null, colors = RadioButtonDefaults.colors(selectedColor = FtColors.Accent))
                        Spacer(Modifier.width(FtSpacing.m))
                        Column {
                            Text(label(o), style = FtType.bodyStrong)
                            help?.invoke(o)?.let { Text(it, style = FtType.caption) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
