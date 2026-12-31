package app.ftbtv.desktop.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ftbtv.core.data.update.UpdateProgress
import app.ftbtv.core.data.update.WindowsUpdateVerifier
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Quality
import app.ftbtv.core.model.Session
import app.ftbtv.core.data.net.AddressResult
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.ui.components.About
import app.ftbtv.core.ui.components.FtLogo
import app.ftbtv.core.ui.components.FtLogoSize
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.core.ui.vm.SettingsUiState
import app.ftbtv.core.ui.vm.UpdateCheck
import app.ftbtv.desktop.player.PlayerIcons
import app.ftbtv.desktop.server.ServerAddressField
import app.ftbtv.desktop.server.ServerAddressProblem
import app.ftbtv.desktop.server.ServerSetupActions
import java.util.Locale

private val AccentButton @Composable get() = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent)

// ------------------------------------------------------------------ Account

@Composable
internal fun AccountSection(state: SettingsUiState, actions: SettingsActions) {
    val user = state.user
    SettingsCard {
        Row(Modifier.fillMaxWidth().padding(FtSpacing.l), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(FtColors.Accent), contentAlignment = Alignment.Center) {
                Text(Format.initial(user?.username ?: "?"), style = FtType.headline.copy(color = FtColors.OnAccent))
            }
            Spacer(Modifier.width(FtSpacing.l))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(user?.username ?: "Not signed in", style = FtType.title)
                    if (user?.isAdmin == true) {
                        Spacer(Modifier.width(FtSpacing.s))
                        Badge("Admin")
                    }
                }
                Text(
                    if (state.settings.demoMode) "Demo mode: nothing is sent to a server" else "Signed in to ${hostOf(state.settings.serverUrl)}",
                    style = FtType.body,
                )
            }
            OutlinedButton(onClick = actions.onSignOut, modifier = Modifier.testTag(SettingsTags.SIGN_OUT)) {
                Text("Sign out", color = FtColors.Error)
            }
        }
    }
    if (user?.isAdmin == true) {
        SettingsCard("Invites", "Each code creates one account and expires after 7 days.") {
            SettingRow("Invite someone", "Make a code a friend can register with on any ftbtv app.") {
                Button(onClick = actions.onCreateInvite, colors = AccentButton, modifier = Modifier.testTag(SettingsTags.INVITE)) { Text("Create code", color = FtColors.OnAccent) }
            }
            state.invite?.let { invite ->
                RowDivider()
                Column(Modifier.fillMaxWidth().padding(FtSpacing.l)) {
                    when {
                        invite.busy -> CircularProgressIndicator(Modifier.size(20.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                        invite.error != null -> Text(invite.error.orEmpty(), style = FtType.body.copy(color = FtColors.Error))
                        else -> {
                            Text(invite.code.orEmpty(), style = FtType.display.copy(color = FtColors.Accent))
                            Text(
                                listOfNotNull(Format.date(invite.expiresAt)?.let { "Valid until $it" }, "Install link: ${invite.installUrl}").joinToString(" · "),
                                style = FtType.body,
                            )
                            if (invite.serverAddress.isNotBlank()) {
                                Text("Server address to enter in the app: ${ServerAddress.display(invite.serverAddress)}", style = FtType.body)
                            }
                        }
                    }
                    TextButton(onClick = actions.onDismissInvite) { Text("Done") }
                }
            }
        }
    }
}

private fun hostOf(url: String): String = runCatching { java.net.URI(url).host }.getOrNull() ?: url

// ------------------------------------------------------------------ Devices

@Composable
internal fun DevicesSection(state: SettingsUiState, actions: SettingsActions) {
    SettingsCard("Signed-in devices", "Signing a device out ends its session at once; it has to sign in again.") {
        Row(Modifier.fillMaxWidth().padding(start = FtSpacing.l, end = FtSpacing.xs, top = FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.sessionsLoading) "Loading…" else "${state.sessions.size} device${if (state.sessions.size == 1) "" else "s"}",
                style = FtType.label.copy(color = FtColors.TextSecondary), modifier = Modifier.weight(1f),
            )
            TextButton(onClick = actions.onRefreshSessions) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(16.dp), tint = FtColors.TextSecondary)
                Spacer(Modifier.width(4.dp))
                Text("Refresh", style = FtType.label.copy(color = FtColors.TextSecondary))
            }
        }
        state.sessions.forEachIndexed { i, s ->
            if (i > 0) RowDivider()
            SessionRow(s, actions)
        }
    }
    SettingsCard("Sign in a TV") {
        SettingRow(
            "Approve a TV code",
            "On the TV, choose “Sign in with a code” and enter the code it shows here. The TV signs in as you.",
            modifier = Modifier.testTag(SettingsTags.APPROVE_DEVICE),
            onClick = actions.onApproveDevice,
        ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = FtColors.TextSecondary) }
    }
}

@Composable
private fun SessionRow(s: Session, actions: SettingsActions) {
    Row(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
        Icon(deviceIcon(s.deviceKind), null, Modifier.size(28.dp), tint = if (s.current) FtColors.Accent else FtColors.TextSecondary)
        Spacer(Modifier.width(FtSpacing.l))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.deviceName, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (s.current) {
                    Spacer(Modifier.width(FtSpacing.s))
                    Badge("This PC", FtColors.Accent)
                }
            }
            val seen = Format.relativeDate(s.lastSeenAt)?.let { "Active $it" }
            val since = Format.date(s.createdAt)?.let { "signed in $it" }
            Text(listOfNotNull(seen, since).joinToString(" · ").ifBlank { kindLabel(s.deviceKind) }, style = FtType.caption)
        }
        if (!s.current) {
            TextButton(onClick = { actions.onRevokeSession(s.sessionId) }, modifier = Modifier.testTag(SettingsTags.revoke(s.sessionId))) {
                Text("Sign out", color = FtColors.Error)
            }
        }
    }
}

private fun deviceIcon(kind: DeviceKind): ImageVector = when (kind) {
    DeviceKind.Tv -> PlayerIcons.Tv
    DeviceKind.Phone, DeviceKind.Tablet -> PlayerIcons.Smartphone
    else -> PlayerIcons.Computer
}

private fun kindLabel(kind: DeviceKind) = when (kind) {
    DeviceKind.Tv -> "TV"
    DeviceKind.Phone -> "Phone"
    DeviceKind.Tablet -> "Tablet"
    DeviceKind.Web -> "Computer"
    DeviceKind.Unknown -> "Device"
}

// ------------------------------------------------------------------ Playback

/** Preferred-language choices (ISO 639-1; null = this PC's language). */
internal val LANGUAGES: List<String?> = listOf(null, "en", "es", "fr", "de", "it", "pt", "nl", "sv", "da", "no", "fi", "pl", "ru", "tr", "ar", "hi", "ja", "ko", "zh")

internal fun languageLabel(code: String?): String =
    if (code == null) "Same as Windows (${Locale.getDefault().getDisplayLanguage(Locale.ENGLISH)})"
    else Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }

@Composable
internal fun PlaybackSection(state: SettingsUiState, desktop: DesktopSettingsUi, actions: SettingsActions) {
    val s = state.settings
    SettingsCard("Video") {
        Column(Modifier.fillMaxWidth().padding(FtSpacing.l)) {
            Text("Quality", style = FtType.bodyStrong)
            Text("Auto picks the best version this PC and its screen can play.", style = FtType.body)
            Spacer(Modifier.height(FtSpacing.s))
            ChoiceChips(listOf(null, Quality.Best, Quality.Balanced, Quality.DataSaver), s.quality, ::qualityLabel, SettingsTags::quality, actions.onQuality)
        }
        RowDivider()
        SwitchRow("Autoplay next episode", "Counts down 10 seconds when the end credits start.", s.autoplayNext, SettingsTags.AUTOPLAY, onChange = actions.onAutoplayNext)
    }
    SettingsCard("Audio", "A change to passthrough is used from the next video; which versions the server picks updates after restarting ftbtv.") {
        SettingRow("Preferred audio language", "Shows you watch remember your own choice per show.") {
            DropdownPicker(LANGUAGES, s.preferredAudioLanguage, ::languageLabel, SettingsTags.AUDIO_LANGUAGE, actions.onAudioLanguage)
        }
        RowDivider()
        SwitchRow(
            "Audio passthrough to an AV receiver",
            "Sends Dolby Digital, Dolby TrueHD/Atmos and DTS untouched over HDMI or S/PDIF (optical) so your receiver or " +
                "soundbar decodes them. Only for PCs connected to one: other apps go quiet while a video plays, and " +
                "speakers or headphones that can't decode them play nothing.",
            s.audioPassthrough, SettingsTags.PASSTHROUGH, onChange = actions.onAudioPassthrough,
        )
    }
    SettingsCard("Player", "Turn this on if the ftbtv controls don't show up or don't respond on this PC. Applies to the next video.") {
        SwitchRow(
            "Use mpv's built-in player controls",
            "Shows mpv's own on-screen controls and keyboard shortcuts instead of ftbtv's.",
            desktop.useMpvControls, SettingsTags.MPV_CONTROLS, onChange = actions.onUseMpvControls,
        )
    }
}

private fun qualityLabel(q: Quality?): String = when (q) {
    null -> "Auto"
    Quality.Best -> "Best"
    Quality.Balanced -> "Balanced"
    Quality.DataSaver -> "Data saver"
}

// ------------------------------------------------------------------ Subtitles

@Composable
internal fun SubtitlesSection(state: SettingsUiState, actions: SettingsActions) {
    val s = state.settings
    SettingsCard {
        SwitchRow(
            "Show subtitles", "Off: only forced subtitles (signs, foreign dialogue) are shown.",
            s.subtitlesEnabled, SettingsTags.SUBTITLES_ON, onChange = actions.onSubtitlesEnabled,
        )
        RowDivider()
        SettingRow("Subtitle language") {
            DropdownPicker(LANGUAGES, s.preferredSubtitleLanguage, ::languageLabel, SettingsTags.SUBTITLE_LANGUAGE, actions.onSubtitleLanguage)
        }
        if (state.onlineSubtitles != false) {
            RowDivider()
            SwitchRow(
                "Download subtitles automatically",
                "When a video has none in your language, fetch the best match from OpenSubtitles.",
                s.autoDownloadSubtitles, SettingsTags.AUTO_DOWNLOAD, enabled = s.subtitlesEnabled, onChange = actions.onAutoDownloadSubtitles,
            )
        }
    }
    SettingsCard("Appearance") {
        SettingRow("Subtitle appearance", s.subtitleStyle.summary, modifier = Modifier.testTag(SettingsTags.APPEARANCE), onClick = actions.onSubtitleAppearance) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = FtColors.TextSecondary)
        }
        SubtitlePreview(s.subtitleStyle, Modifier.padding(start = FtSpacing.l, end = FtSpacing.l, bottom = FtSpacing.l).fillMaxWidth().height(200.dp).clip(FtShapes.card))
    }
}

// ------------------------------------------------------------------ Updates

@Composable
internal fun UpdatesSection(state: SettingsUiState, desktop: DesktopSettingsUi, actions: SettingsActions) {
    SettingsCard {
        SettingRow("$BRAND_NAME for Windows", "Version ${state.appVersion}") {
            val checking = state.update == UpdateCheck.Checking
            OutlinedButton(onClick = actions.onCheckForUpdate, enabled = !checking && state.install !is UpdateProgress.Downloading, modifier = Modifier.testTag(SettingsTags.CHECK_UPDATE)) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                    Spacer(Modifier.width(FtSpacing.s))
                }
                Text("Check for updates")
            }
        }
        RowDivider()
        Column(Modifier.fillMaxWidth().padding(FtSpacing.l), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            when (val u = state.update) {
                UpdateCheck.Idle -> Text("Updates are checked when you open Settings.", style = FtType.body)
                UpdateCheck.Checking -> Text("Checking…", style = FtType.body)
                UpdateCheck.UpToDate -> Text("You're on the latest version.", style = FtType.body.copy(color = FtColors.Success))
                is UpdateCheck.Failed -> Text("Couldn't check: ${u.message}", style = FtType.body.copy(color = FtColors.Warning))
                is UpdateCheck.Available -> {
                    Text("Version ${u.release.versionName} is available", style = FtType.title)
                    u.release.notes?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = FtType.body, modifier = Modifier.clip(FtShapes.card).background(FtColors.SurfaceRaised).fillMaxWidth().padding(FtSpacing.m))
                    }
                    val signed = !u.release.signature.isNullOrBlank()
                    if (desktop.installsUpdates && signed) InstallState(state, u, actions)
                    else RefusedUpdate(state, if (desktop.installsUpdates) WindowsUpdateVerifier.NOT_SIGNED else WindowsUpdateVerifier.NO_KEY)
                }
            }
        }
    }
}

@Composable
private fun InstallState(state: SettingsUiState, u: UpdateCheck.Available, actions: SettingsActions) {
    when (val i = state.install) {
        is UpdateProgress.Downloading -> {
            val fraction = i.fraction
            if (fraction != null) {
                LinearProgressIndicator(progress = { fraction }, Modifier.fillMaxWidth().height(6.dp).clip(FtShapes.pill), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight, drawStopIndicator = {})
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(FtShapes.pill), color = FtColors.Accent, trackColor = FtColors.SurfaceHighlight)
            }
            Text("Downloading… ${fraction?.let { "${(it * 100).toInt()}%" } ?: ""}".trim(), style = FtType.body)
        }
        is UpdateProgress.Ready -> {
            Text("Installing. $BRAND_NAME closes and opens again by itself in a moment.", style = FtType.body.copy(color = FtColors.Success))
            TextButton(onClick = { actions.onInstallUpdate(u.release) }) { Text("Start the installer again") }
        }
        is UpdateProgress.Failed -> if (i.refused) RefusedUpdate(state, i.message) else {
            Text(i.message, style = FtType.body.copy(color = FtColors.Error))
            Button(onClick = { actions.onInstallUpdate(u.release) }, colors = AccentButton, modifier = Modifier.testTag(SettingsTags.INSTALL_UPDATE)) { Text("Try again", color = FtColors.OnAccent) }
        }
        UpdateProgress.Idle -> {
            Text("$BRAND_NAME downloads the installer, checks it, installs it and restarts. It takes about a minute.", style = FtType.body)
            Button(onClick = { actions.onInstallUpdate(u.release) }, colors = AccentButton, modifier = Modifier.testTag(SettingsTags.INSTALL_UPDATE)) {
                Text("Install update", color = FtColors.OnAccent)
            }
        }
    }
}

/** Why an update isn't installed, with the project's own page (compiled in, never one the server names) as the way out. */
@Composable
private fun RefusedUpdate(state: SettingsUiState, message: String) {
    Text(message, style = FtType.body.copy(color = FtColors.Warning))
    state.releasesUrl?.let { LinkButton("Open the releases page", it, SettingsTags.RELEASES) }
}

@Composable
private fun LinkButton(text: String, url: String, tag: String) {
    val uris = LocalUriHandler.current
    OutlinedButton(onClick = { runCatching { uris.openUri(url) } }, modifier = Modifier.testTag(tag)) { Text(text) }
}

// ------------------------------------------------------------------ Server

@Composable
internal fun ServerSection(server: ServerSetupUiState, actions: ServerSetupActions) {
    val changed = (ServerAddress.parse(server.address) as? AddressResult.Valid)?.url != server.current
    val canSave = server.canConnect && changed
    SettingsCard(subtitle = "Changing the server signs you out: your account lives on the server.") {
        Column(Modifier.fillMaxWidth().padding(FtSpacing.l), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            ServerAddressField(server, actions, Modifier.fillMaxWidth(), canSubmit = canSave)
            ServerAddressProblem(server, actions)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = actions.onConnect, enabled = canSave, colors = AccentButton, modifier = Modifier.testTag(SettingsTags.SERVER_SAVE)) {
                    Text("Connect and sign out", color = androidx.compose.material3.LocalContentColor.current)
                }
                if (server.checking) {
                    Spacer(Modifier.width(FtSpacing.m))
                    CircularProgressIndicator(Modifier.size(20.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ About

@Composable
internal fun AboutSection(state: SettingsUiState, desktop: DesktopSettingsUi, actions: SettingsActions) {
    SettingsCard {
        Row(Modifier.fillMaxWidth().padding(FtSpacing.l), verticalAlignment = Alignment.CenterVertically) {
            FtLogo(FtLogoSize.header)
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text("Version ${state.appVersion}", style = FtType.bodyStrong)
                Text("Windows app", style = FtType.caption)
            }
        }
    }
    SettingsCard("This PC (sent to the server to pick a version)") {
        val p = state.deviceProfile
        if (p == null) {
            Text("Detecting…", style = FtType.body, modifier = Modifier.padding(FtSpacing.l))
        } else {
            profileRows(p).forEachIndexed { i, (k, v) ->
                if (i > 0) RowDivider()
                InfoRow(k, v)
            }
        }
    }
    SettingsCard("Player") {
        InfoRow("Video player", if (desktop.playerProblem == null) "libmpv, ready" else "Not available: ${desktop.playerProblem}")
        desktop.mpvDir?.let { RowDivider(); InfoRow("libmpv folder", it) }
        desktop.dataDir?.let { RowDivider(); InfoRow("Settings folder", it) }
    }
    SettingsCard("Licences and credits") {
        Column(Modifier.fillMaxWidth().padding(FtSpacing.l), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            Text(About.TMDB_ATTRIBUTION, style = FtType.body)
            Text(About.LICENCE, style = FtType.body)
            Text(
                "Includes mpv and FFmpeg (GPL-3.0), Eclipse Temurin's Java runtime (GPL-2.0 with the Classpath Exception), and " +
                    "Compose Multiplatform, Kotlin, OkHttp, Retrofit, Coil, ZXing and JNA (Apache-2.0).",
                style = FtType.body,
            )
            state.sourceUrl?.let { LinkButton("Source code", it, SettingsTags.SOURCE) }
        }
        desktop.licencesDir?.let { RowDivider(); InfoRow("Licence texts", it) }
    }
    if (state.demoAvailable) {
        SettingsCard("Developer") {
            SwitchRow("Demo mode", "Sample catalogue, no server. Switching signs you out.", state.settings.demoMode, SettingsTags.DEMO, onChange = actions.onDemoMode)
        }
    }
}

internal fun profileRows(p: DeviceProfile): List<Pair<String, String>> = listOf(
    "Device" to p.model,
    "Largest screen" to "${p.maxWidth} × ${p.maxHeight}",
    "Video" to p.videoCodecs.joinToString(", ") { it.uppercase() },
    "HDR" to (p.hdr.joinToString(", ") { hdrLabel(it) }.ifBlank { "None" } +
        (p.dolbyVisionProfiles.takeIf { it.isNotEmpty() }?.let { " (Dolby Vision profiles ${it.joinToString(", ")})" } ?: "")),
    "Audio" to p.audioDecode.joinToString(", ") { it.uppercase() },
    "Passthrough" to (p.audioPassthrough.joinToString(", ") { it.uppercase() }.ifBlank { "Off" }),
    "Containers" to p.containers.joinToString(", ") { it.uppercase() },
    "Quality" to p.quality.name.replace("DataSaver", "Data saver"),
)

private fun hdrLabel(h: String) = when (h) {
    "hdr10" -> "HDR10"
    "hdr10plus" -> "HDR10+"
    "hlg" -> "HLG"
    "dv" -> "Dolby Vision"
    else -> h
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l, vertical = 10.dp)) {
        Text(label, style = FtType.body, modifier = Modifier.width(180.dp))
        Text(value, style = FtType.bodyStrong, modifier = Modifier.weight(1f).widthIn(min = 0.dp))
    }
}
