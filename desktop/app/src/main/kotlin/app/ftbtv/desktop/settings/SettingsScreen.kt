package app.ftbtv.desktop.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.data.DesktopPaths
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.Quality
import app.ftbtv.core.ui.di.LocalAppContainer
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.listsViewModel
import app.ftbtv.core.ui.di.serverSetupViewModel
import app.ftbtv.core.ui.di.settingsViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.ListsUiState
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.core.ui.vm.ServerSetupViewModel
import app.ftbtv.core.ui.vm.SettingsUiState
import app.ftbtv.core.ui.vm.SettingsViewModel
import app.ftbtv.desktop.components.FtIcons
import app.ftbtv.desktop.player.PlayerIcons
import app.ftbtv.desktop.server.ServerSetupActions
import app.ftbtv.desktop.window.LocalDesktopServices

object SettingsTags {
    const val ROOT = "settings.root"
    fun section(s: SettingsSection) = "settings.section.${s.name}"
    const val SIGN_OUT = "settings.signOut"
    const val INVITE = "settings.invite"
    const val APPROVE_DEVICE = "settings.approveDevice"
    fun revoke(id: String) = "settings.revoke.$id"
    fun quality(q: Quality?) = "settings.quality.${q?.name ?: "Auto"}"
    const val AUTOPLAY = "settings.autoplay"
    const val PASSTHROUGH = "settings.passthrough"
    const val MPV_CONTROLS = "settings.mpvControls"
    const val AUDIO_LANGUAGE = "settings.audioLanguage"
    const val SUBTITLE_LANGUAGE = "settings.subtitleLanguage"
    const val SUBTITLES_ON = "settings.subtitlesOn"
    const val AUTO_DOWNLOAD = "settings.autoDownload"
    const val APPEARANCE = "settings.appearance"
    const val CHECK_UPDATE = "settings.checkUpdate"
    const val INSTALL_UPDATE = "settings.installUpdate"
    const val RELEASES = "settings.releases"
    const val SOURCE = "settings.source"
    const val SERVER_SAVE = "settings.serverSave"
    const val DEMO = "settings.demo"
    const val SUBTITLE_PREVIEW = "settings.subtitlePreview"
    const val SUBTITLE_OPTION = "settings.subtitleOption"
    const val LIST_FIELD = "lists.field"
    const val LIST_ADD_LINK = "lists.addLink"
    fun listAdd(id: Long) = "lists.add.$id"
    fun listRemove(id: Long) = "lists.remove.$id"
    fun listUp(id: Long) = "lists.up.$id"
    fun listDown(id: Long) = "lists.down.$id"
    const val APPROVE_CODE = "approve.code"
    const val APPROVE_SUBMIT = "approve.submit"
    const val APPROVE_DONE = "approve.done"
    const val APPROVE_ERROR = "approve.error"
}

enum class SettingsSection(val label: String, val icon: ImageVector) {
    Account("Account", Icons.Filled.Person),
    Devices("Devices", PlayerIcons.Tv),
    Playback("Playback", Icons.Filled.PlayArrow),
    Subtitles("Subtitles", PlayerIcons.Subtitles),
    Lists("Lists", FtIcons.Library),
    Updates("Updates", PlayerIcons.SystemUpdate),
    Server("Server", PlayerIcons.Dns),
    About("About", Icons.Filled.Info),
}

/** Desktop-only bits of the Settings screen (not in SettingsUiState). */
data class DesktopSettingsUi(
    val useMpvControls: Boolean = false,
    /** Null when libmpv loads, else why not. */
    val playerProblem: String? = null,
    val mpvDir: String? = null,
    val dataDir: String? = null,
    /** This build can check and install updates itself (a key was compiled in). */
    val installsUpdates: Boolean = true,
    /** Installed licence texts; null in dev runs. */
    val licencesDir: String? = null,
)

/** Every Settings callback (one object so screenshots/tests can pass [SettingsActions.None]). */
data class SettingsActions(
    val onSection: (SettingsSection) -> Unit = {},
    val onSignOut: () -> Unit = {},
    val onCreateInvite: () -> Unit = {},
    val onDismissInvite: () -> Unit = {},
    val onRefreshSessions: () -> Unit = {},
    val onRevokeSession: (String) -> Unit = {},
    val onApproveDevice: () -> Unit = {},
    val onQuality: (Quality?) -> Unit = {},
    val onAutoplayNext: (Boolean) -> Unit = {},
    val onAudioPassthrough: (Boolean) -> Unit = {},
    val onUseMpvControls: (Boolean) -> Unit = {},
    val onAudioLanguage: (String?) -> Unit = {},
    val onSubtitleLanguage: (String?) -> Unit = {},
    val onSubtitlesEnabled: (Boolean) -> Unit = {},
    val onAutoDownloadSubtitles: (Boolean) -> Unit = {},
    val onSubtitleAppearance: () -> Unit = {},
    val onCheckForUpdate: () -> Unit = {},
    val onInstallUpdate: (AppRelease) -> Unit = {},
    val server: ServerSetupActions = ServerSetupActions.None,
    val lists: ListActions = ListActions(),
    val onDemoMode: (Boolean) -> Unit = {},
    val onMessageShown: () -> Unit = {},
) {
    companion object {
        val None = SettingsActions()
    }
}

/** Route.Settings: the shared SettingsViewModel plus the desktop prefs. */
@Composable
fun SettingsScreen(onSubtitleAppearance: () -> Unit, onApproveDevice: () -> Unit) {
    val vm = ftViewModel { settingsViewModel() }
    val state by vm.state.collectAsStateWithLifecycle()
    val serverVm = ftViewModel { serverSetupViewModel() }
    val server by serverVm.state.collectAsStateWithLifecycle()
    val services = LocalDesktopServices.current
    val prefs by services.prefs.state.collectAsState()
    var section by rememberSaveable { mutableStateOf(SettingsSection.Account) }
    // While Settings is on screen a finished update download starts the installer by itself.
    DisposableEffect(vm) {
        vm.setVisible(true)
        onDispose { vm.setVisible(false) }
    }
    val desktop = DesktopSettingsUi(
        useMpvControls = prefs.useMpvControls,
        playerProblem = remember { services.playerUnavailableReason() },
        mpvDir = services.mpvDir,
        dataDir = DesktopPaths.dataDir.path,
        installsUpdates = LocalAppContainer.current.data.updateVerifier.canVerify,
        licencesDir = DesktopPaths.home?.resolve("licenses")?.takeIf { it.isDirectory }?.path,
    )
    val actions = settingsActions(vm, serverVm, services.prefs::setUseMpvControls, { section = it }, onSubtitleAppearance, onApproveDevice)
    if (section == SettingsSection.Lists) {
        val listsVm = ftViewModel { listsViewModel() }
        val lists by listsVm.state.collectAsStateWithLifecycle()
        SettingsContent(state, desktop, section, actions.copy(lists = ListActions.of(listsVm)), server, lists)
    } else SettingsContent(state, desktop, section, actions, server)
}

internal fun settingsActions(
    vm: SettingsViewModel,
    serverVm: ServerSetupViewModel,
    onUseMpvControls: (Boolean) -> Unit,
    onSection: (SettingsSection) -> Unit,
    onSubtitleAppearance: () -> Unit,
    onApproveDevice: () -> Unit,
) = SettingsActions(
    onSection = onSection,
    onSignOut = vm::signOut,
    onCreateInvite = vm::createInvite,
    onDismissInvite = vm::dismissInvite,
    onRefreshSessions = vm::loadSessions,
    onRevokeSession = vm::revokeSession,
    onApproveDevice = onApproveDevice,
    onQuality = vm::setQuality,
    onAutoplayNext = vm::setAutoplayNext,
    onAudioPassthrough = vm::setAudioPassthrough,
    onUseMpvControls = onUseMpvControls,
    onAudioLanguage = vm::setPreferredAudioLanguage,
    onSubtitleLanguage = vm::setPreferredSubtitleLanguage,
    onSubtitlesEnabled = vm::setSubtitlesEnabled,
    onAutoDownloadSubtitles = vm::setAutoDownloadSubtitles,
    onSubtitleAppearance = onSubtitleAppearance,
    onCheckForUpdate = vm::checkForUpdate,
    onInstallUpdate = vm::installUpdate,
    server = ServerSetupActions.of(serverVm),
    onDemoMode = vm::setDemoMode,
    onMessageShown = vm::messageShown,
)

/** Two panes: the section list on the left, the selected section on the right. */
@Composable
fun SettingsContent(
    state: SettingsUiState,
    desktop: DesktopSettingsUi,
    section: SettingsSection,
    actions: SettingsActions,
    server: ServerSetupUiState = ServerSetupUiState(),
    lists: ListsUiState = ListsUiState(),
) {
    Row(Modifier.fillMaxSize().background(FtColors.Background).testTag(SettingsTags.ROOT)) {
        Column(Modifier.width(232.dp).fillMaxHeight().padding(vertical = FtSpacing.xl, horizontal = FtSpacing.m)) {
            Text("Settings", style = FtType.headline, modifier = Modifier.padding(start = FtSpacing.m, bottom = FtSpacing.l))
            SettingsSection.entries.forEach { s ->
                val selected = s == section
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(FtShapes.card)
                        .background(if (selected) FtColors.SurfaceHighlight else FtColors.Background)
                        .clickable { actions.onSection(s) }
                        .padding(horizontal = FtSpacing.m, vertical = 10.dp)
                        .testTag(SettingsTags.section(s)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(s.icon, null, Modifier.size(20.dp), tint = if (selected) FtColors.Accent else FtColors.TextSecondary)
                    Spacer(Modifier.width(FtSpacing.m))
                    Text(s.label, style = FtType.bodyStrong.copy(color = if (selected) FtColors.TextPrimary else FtColors.TextSecondary))
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = FtSpacing.xxl, vertical = FtSpacing.xl),
            ) {
                Column(Modifier.widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.xl)) {
                    Text(section.label, style = FtType.display)
                    state.message?.let { MessageBanner(it, actions.onMessageShown) }
                    when (section) {
                        SettingsSection.Account -> AccountSection(state, actions)
                        SettingsSection.Devices -> DevicesSection(state, actions)
                        SettingsSection.Playback -> PlaybackSection(state, desktop, actions)
                        SettingsSection.Subtitles -> SubtitlesSection(state, actions)
                        SettingsSection.Lists -> ListsSection(lists, actions.lists)
                        SettingsSection.Updates -> UpdatesSection(state, desktop, actions)
                        SettingsSection.Server -> ServerSection(server, actions.server)
                        SettingsSection.About -> AboutSection(state, desktop, actions)
                    }
                    Spacer(Modifier.height(FtSpacing.xl))
                }
            }
        }
    }
}

@Composable
internal fun MessageBanner(message: String, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(FtShapes.card).background(FtColors.SurfaceRaised).padding(start = FtSpacing.l, end = FtSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, style = FtType.body.copy(color = FtColors.Warning), modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Dismiss", tint = FtColors.TextSecondary) }
    }
}

/** Title row with a back arrow (sub-pages: subtitle appearance, approve a TV). */
@Composable
internal fun PageHeader(title: String, subtitle: String?, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("page.back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = FtColors.TextPrimary) }
        Spacer(Modifier.width(FtSpacing.s))
        Column {
            Text(title, style = FtType.display)
            subtitle?.let { Text(it, style = FtType.body) }
        }
    }
}
