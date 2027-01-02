package app.ftbtv.feature.tv.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.update.UpdateProgress
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Quality
import app.ftbtv.core.model.Session
import app.ftbtv.core.ui.components.About
import app.ftbtv.core.ui.components.QrCode
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.SettingsUiState
import app.ftbtv.core.ui.vm.UpdateCheck
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.ui.Badge
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.Spinner
import app.ftbtv.feature.tv.ui.Toast
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.contentColor
import app.ftbtv.feature.tv.ui.inherit
import kotlinx.coroutines.delay

class SettingsActions(
    val onQuality: (Quality?) -> Unit = {},
    val onAutoplay: (Boolean) -> Unit = {},
    val onPassthrough: (Boolean) -> Unit = {},
    val onTunneling: (Boolean) -> Unit = {},
    val onMatchFrameRate: (Boolean) -> Unit = {},
    val onSubtitlesEnabled: (Boolean) -> Unit = {},
    val onAudioLanguage: (String?) -> Unit = {},
    val onSubtitleLanguage: (String?) -> Unit = {},
    /** Open Settings → Subtitle appearance. */
    val onSubtitleAppearance: () -> Unit = {},
    val onAutoDownloadSubtitles: (Boolean) -> Unit = {},
    /** Open Settings → Lists. */
    val onLists: () -> Unit = {},
    /** Open the "Change server" screen. */
    val onServer: () -> Unit = {},
    val onLicence: () -> Unit = {},
    val onDemoMode: (Boolean) -> Unit = {},
    val onRevokeSession: (String) -> Unit = {},
    val onSignOut: () -> Unit = {},
    val onCheckUpdate: () -> Unit = {},
    /** Download the release in the app and open the installer (or reopen it once downloaded). */
    val onInstallUpdate: (AppRelease) -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

/** Language choices for the pickers (cycled with Select). null = automatic. */
val LANGUAGES: List<Pair<String?, String>> = listOf(
    null to "Automatic", "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian",
    "pt" to "Portuguese", "nl" to "Dutch", "sv" to "Swedish", "pl" to "Polish", "ja" to "Japanese", "ko" to "Korean",
    "zh" to "Chinese", "hi" to "Hindi", "ar" to "Arabic",
)

val QUALITIES: List<Pair<Quality?, String>> = listOf(
    null to "Automatic (best for this TV)", Quality.Best to "Best (remux / 4K when possible)",
    Quality.Balanced to "Balanced", Quality.DataSaver to "Data saver",
)

/** The next option after [current] in [options] (wraps around). */
fun <T> cycle(options: List<Pair<T, String>>, current: T): T {
    val i = options.indexOfFirst { it.first == current }
    return options[(i + 1).mod(options.size)].first
}

fun languageName(code: String?): String = LANGUAGES.firstOrNull { it.first == code }?.second ?: code ?: "Automatic"

fun deviceSummary(p: DeviceProfile): String = buildList {
    add("Up to ${p.maxWidth}×${p.maxHeight}")
    if (p.hdr.isNotEmpty()) add(p.hdr.joinToString(", ") { it.uppercase() })
    add(p.videoCodecs.joinToString("/") { it.uppercase() })
    if (p.audioPassthrough.isNotEmpty()) add("Passthrough " + p.audioPassthrough.joinToString("/") { it.uppercase() })
}.joinToString("  ·  ")

@Composable
fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    restorer: FocusRestorer = rememberFocusRestorer(),
) {
    var confirmRevoke by remember { mutableStateOf<String?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { restorer.restore("quality") }
    val s = state.settings

    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = TvDims.contentStart, end = 200.dp, top = 27.dp, bottom = 64.dp),
            verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs),
        ) {
            item(key = "title") { Text("Settings", Modifier.padding(bottom = FtSpacing.m), style = TvType.display) }

            section("Playback")
            item(key = "quality") {
                SettingRow("Default quality", QUALITIES.first { it.first == s.quality }.second, { actions.onQuality(cycle(QUALITIES, s.quality)) }, Modifier.restorableFocus(restorer, "quality"))
            }
            item(key = "autoplay") { ToggleRow("Auto-play next episode", "Counts down 10 s when the end credits start", s.autoplayNext, { actions.onAutoplay(!s.autoplayNext) }, Modifier.restorableFocus(restorer, "autoplay")) }
            item(key = "passthrough") { ToggleRow("Audio passthrough", "Send Dolby/DTS to your TV or receiver untouched", s.audioPassthrough, { actions.onPassthrough(!s.audioPassthrough) }, Modifier.restorableFocus(restorer, "passthrough")) }
            item(key = "matchFrameRate") { ToggleRow("Match frame rate", "Switch the TV to the film's frame rate (e.g. 24 Hz) to avoid judder; the screen blanks briefly", s.matchFrameRate, { actions.onMatchFrameRate(!s.matchFrameRate) }, Modifier.restorableFocus(restorer, "matchFrameRate")) }
            item(key = "tunneling") { ToggleRow("Tunneled playback", "Smoother A/V sync on some TVs; turn off if video stutters", s.tunneling, { actions.onTunneling(!s.tunneling) }, Modifier.restorableFocus(restorer, "tunneling")) }
            item(key = "audioLang") {
                SettingRow("Preferred audio language", languageName(s.preferredAudioLanguage), { actions.onAudioLanguage(cycle(LANGUAGES, s.preferredAudioLanguage)) }, Modifier.restorableFocus(restorer, "audioLang"))
            }
            item(key = "subs") { ToggleRow("Subtitles on by default", null, s.subtitlesEnabled, { actions.onSubtitlesEnabled(!s.subtitlesEnabled) }, Modifier.restorableFocus(restorer, "subs")) }
            item(key = "subLang") {
                SettingRow("Preferred subtitle language", languageName(s.preferredSubtitleLanguage), { actions.onSubtitleLanguage(cycle(LANGUAGES, s.preferredSubtitleLanguage)) }, Modifier.restorableFocus(restorer, "subLang"))
            }
            item(key = "subStyle") {
                SettingRow("Subtitle appearance", s.subtitleStyle.summary, actions.onSubtitleAppearance, Modifier.restorableFocus(restorer, "subStyle"),
                    subtitle = "Size, colour, background and position, with a preview")
            }
            item(key = "subAuto") {
                ToggleRow(
                    "Download subtitles automatically",
                    if (state.onlineSubtitles == false) "Needs OpenSubtitles on the server" else "From OpenSubtitles when a title has none in your language",
                    s.autoDownloadSubtitles, { actions.onAutoDownloadSubtitles(!s.autoDownloadSubtitles) }, Modifier.restorableFocus(restorer, "subAuto"),
                )
            }
            state.deviceProfile?.let { p -> item(key = "device") { InfoRow("This TV", deviceSummary(p)) } }

            section("Home")
            item(key = "lists") {
                SettingRow("Lists from MDBList", null, actions.onLists, Modifier.restorableFocus(restorer, "lists"), subtitle = "Add public lists of movies and shows as rows on your Home")
            }

            section("Account")
            item(key = "user") { InfoRow("Signed in as", state.user?.let { it.username + if (it.isAdmin) "  ·  admin" else "" } ?: "—") }
            item(key = "signout") {
                SettingRow(
                    if (confirmSignOut) "Press again to sign out" else "Sign out", null,
                    { if (confirmSignOut) actions.onSignOut() else confirmSignOut = true },
                    Modifier.restorableFocus(restorer, "signout"), danger = true,
                )
            }

            section("Devices")
            if (state.sessionsLoading && state.sessions.isEmpty()) item(key = "sessions-loading") { Box(Modifier.padding(FtSpacing.l)) { Spinner(size = 24.dp) } }
            state.sessions.forEach { session ->
                item(key = "session:${session.sessionId}") {
                    SessionRow(session, confirmRevoke == session.sessionId, {
                        if (session.current) return@SessionRow
                        if (confirmRevoke == session.sessionId) { actions.onRevokeSession(session.sessionId); confirmRevoke = null } else confirmRevoke = session.sessionId
                    }, Modifier.restorableFocus(restorer, "session:${session.sessionId}"))
                }
            }

            section("Server")
            item(key = "server") {
                SettingRow("Server address", ServerAddress.display(s.serverUrl).ifBlank { "Not set" }, actions.onServer, Modifier.restorableFocus(restorer, "server"))
            }
            if (state.demoAvailable) {
                item(key = "demo") { ToggleRow("Demo mode", "Use built-in sample data instead of a server (debug builds)", s.demoMode, { actions.onDemoMode(!s.demoMode) }, Modifier.restorableFocus(restorer, "demo")) }
            }

            section("About")
            item(key = "version") { InfoRow("App version", state.appVersion) }
            item(key = "update") {
                val u = state.update
                val i = state.install
                val row: UpdateRowUi = updateRow(u, i)
                SettingRow(row.title, row.value, {
                    when {
                        i is UpdateProgress.Downloading -> Unit
                        i is UpdateProgress.Ready -> actions.onInstallUpdate(i.release)
                        i is UpdateProgress.Failed -> actions.onInstallUpdate(i.release)
                        u is UpdateCheck.Available -> actions.onInstallUpdate(u.release)
                        else -> actions.onCheckUpdate()
                    }
                }, Modifier.restorableFocus(restorer, "update"), subtitle = row.subtitle, progress = row.progress)
            }
            // Only the address compiled into the app: the server's is no better than the file that was just refused.
            val fallback = state.releasesUrl.takeIf { state.install is UpdateProgress.Failed }
            fallback?.let { url ->
                item(key = "update-qr") {
                    Row(Modifier.padding(FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.l), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(140.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(FtSpacing.s)) { QrCode(url, Modifier.fillMaxSize()) }
                        Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
                            Text("Still stuck?", style = TvType.bodyStrong)
                            Text("The project's own page has every version. Scan it, or open it in a browser or downloader app:", style = TvType.body)
                            Text(url, style = TvType.label.copy(color = FtColors.Accent), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            item(key = "notices") {
                PanelRow(actions.onLicence, Modifier.restorableFocus(restorer, "notices")) {
                    Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                        Text(About.TMDB_ATTRIBUTION, style = TvType.body.inherit())
                        Text(About.LICENCE + " " + About.ANDROID_LIBRARIES, style = TvType.body.inherit())
                        state.sourceUrl?.let { Text("Source code: ${ServerAddress.display(it)}", style = TvType.body.inherit()) }
                        Text("Press OK to read the licence", style = TvType.body.inherit())
                    }
                }
            }
        }
        state.message?.let { msg ->
            Toast(msg, Modifier.align(Alignment.BottomCenter).padding(bottom = FtSpacing.xxl))
            LaunchedEffect(msg) { delay(3_000); actions.onMessageShown() }
        }
    }
}

private fun LazyListScope.section(title: String) {
    item(key = "section:$title", contentType = "section") {
        Text(title.uppercase(), Modifier.padding(start = FtSpacing.l, top = FtSpacing.xl, bottom = FtSpacing.xs), style = TvType.badge.copy(color = FtColors.Accent))
    }
}

@Composable
private fun SettingRow(
    title: String, value: String?, onClick: () -> Unit, modifier: Modifier, subtitle: String? = null, danger: Boolean = false,
    progress: Float? = null,
) {
    PanelRow(onClick, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            Column(Modifier.weight(1f)) {
                val c = contentColor()
                Text(title, style = TvType.bodyStrong.copy(color = if (danger && c == FtColors.TextPrimary) FtColors.Error else c))
                subtitle?.let { Text(it, style = TvType.caption.inherit(), maxLines = 2, overflow = TextOverflow.Ellipsis) }
                progress?.let { ProgressBar(it, Modifier.padding(top = FtSpacing.xs)) }
            }
            value?.let { Text(it, style = TvType.body.inherit(), maxLines = 1) }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String?, on: Boolean, onClick: () -> Unit, modifier: Modifier) {
    PanelRow(onClick, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = TvType.bodyStrong.inherit())
                subtitle?.let { Text(it, style = TvType.caption.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Toggle(on)
        }
    }
}

/** Thin bar in the row's content colour (stays visible on the coral focus fill). */
@Composable
private fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    val c = contentColor()
    val bar = if (c == FtColors.OnAccent) FtColors.OnAccent else FtColors.Accent
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(bar.copy(alpha = 0.25f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(50)).background(bar))
    }
}

internal class UpdateRowUi(val title: String, val value: String?, val subtitle: String?, val progress: Float? = null)

/** The About → update row: the in-app download wins over the last check's result. */
internal fun updateRow(u: UpdateCheck, i: UpdateProgress): UpdateRowUi = when (i) {
    is UpdateProgress.Downloading -> UpdateRowUi(
        "Downloading version ${i.release.versionName}…", i.fraction?.let { "${(it * 100).toInt()}%" },
        "Keep using the app if you like. The installer opens when it's done", i.fraction ?: 0f,
    )
    is UpdateProgress.Ready -> UpdateRowUi(
        "Version ${i.release.versionName} is ready to install", "Install",
        "If Android asks, allow ftbtv to install apps, then come back and press Install",
    )
    is UpdateProgress.Failed -> UpdateRowUi("Couldn't update to ${i.release.versionName}", "Try again", i.message)
    UpdateProgress.Idle -> when (u) {
        UpdateCheck.Idle -> UpdateRowUi("Check for updates", null, null)
        UpdateCheck.Checking -> UpdateRowUi("Checking for updates…", null, null)
        UpdateCheck.UpToDate -> UpdateRowUi("You're up to date", "Check again", null)
        is UpdateCheck.Available -> UpdateRowUi("Version ${u.release.versionName} is available", "Download and install", u.release.notes)
        is UpdateCheck.Failed -> UpdateRowUi("Couldn't check for updates", "Try again", u.message)
    }
}

/** Pill switch drawn with the row's content color so it stays visible on the coral focus fill. */
@Composable
internal fun Toggle(on: Boolean) {
    val c = contentColor()
    val focused = c == FtColors.OnAccent
    val track = when {
        focused -> if (on) FtColors.OnAccent else FtColors.OnAccent.copy(alpha = 0.25f)
        on -> FtColors.Accent
        else -> FtColors.SurfaceHighlight
    }
    val knob = when {
        focused -> if (on) FtColors.Accent else FtColors.OnAccent
        else -> FtColors.TextPrimary
    }
    Box(Modifier.width(44.dp).height(24.dp).clip(RoundedCornerShape(50)).background(track).padding(3.dp), contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.size(18.dp).clip(RoundedCornerShape(50)).background(knob))
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.m), horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
        Text(title, Modifier.weight(1f), style = TvType.bodyStrong)
        Text(value, style = TvType.body, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.4f, fill = false))
    }
}

@Composable
private fun SessionRow(session: Session, confirming: Boolean, onClick: () -> Unit, modifier: Modifier) {
    PanelRow(onClick, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            Column(Modifier.weight(1f)) {
                Text(session.deviceName, style = TvType.bodyStrong.inherit(), maxLines = 1)
                val kind = when (session.deviceKind) { DeviceKind.Tv -> "TV"; DeviceKind.Phone -> "Phone"; DeviceKind.Tablet -> "Tablet"; DeviceKind.Web -> "Web"; DeviceKind.Unknown -> "Device" }
                Text(listOfNotNull(kind, session.lastSeenAt?.take(10)?.let { "last seen $it" }).joinToString("  ·  "), style = TvType.caption.inherit())
            }
            when {
                session.current -> Badge("THIS TV", color = if (contentColor() == FtColors.OnAccent) FtColors.OnAccent else FtColors.Teal)
                confirming -> Text("Press again to sign it out", style = TvType.label.inherit())
                else -> Text("Sign out", style = TvType.label.inherit())
            }
        }
    }
}
