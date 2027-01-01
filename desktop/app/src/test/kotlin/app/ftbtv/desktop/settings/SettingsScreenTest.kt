package app.ftbtv.desktop.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.SubtitleBackground
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitleEdge
import app.ftbtv.core.data.settings.SubtitlePosition
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.data.update.UpdateProgress
import app.ftbtv.core.data.update.WindowsUpdateVerifier
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.Quality
import app.ftbtv.core.model.User
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.core.ui.di.ProvideAppContainer
import app.ftbtv.core.ui.theme.FtTheme
import app.ftbtv.core.ui.vm.ApproveDeviceUiState
import app.ftbtv.core.ui.vm.InviteUi
import app.ftbtv.core.ui.vm.ListsUiState
import app.ftbtv.core.ui.vm.SettingsUiState
import app.ftbtv.core.ui.vm.UpdateCheck
import app.ftbtv.desktop.Screenshots
import app.ftbtv.desktop.WithTestLifecycle
import app.ftbtv.desktop.mpv.DesktopCapabilities
import app.ftbtv.desktop.mpv.DesktopDeviceProfileMapper
import app.ftbtv.desktop.window.DesktopPrefs
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.desktop.server.ServerSetupActions
import app.ftbtv.desktop.server.ServerSetupTags
import app.ftbtv.desktop.window.DesktopServices
import app.ftbtv.desktop.window.LocalDesktopServices
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalTestApi::class)
class SettingsScreenTest {
    @get:Rule val tmp = TemporaryFolder()

    private val release = AppRelease(
        2, "1.1.0", "https://media.example.com/app/ftbtv-setup-2.exe", "ab".repeat(32),
        notes = "• Picture-in-picture for the player\n• Faster start of 4K HDR streams\n• Fixes for subtitles timing",
        signature = "A".repeat(86) + "==",
    )

    private fun sample(
        update: UpdateCheck = UpdateCheck.Available(release),
        install: UpdateProgress = UpdateProgress.Downloading(release, 0.42f),
    ): SettingsUiState {
        val api = FakeFtbtvApi(latencyMs = 0)
        return SettingsUiState(
            settings = AppSettings(
                serverUrl = "https://media.example.com",
                quality = null, audioPassthrough = false, subtitlesEnabled = true, preferredAudioLanguage = "en",
                subtitleStyle = SubtitleStyle(size = SubtitleSize.Large, color = SubtitleColor.Yellow),
            ),
            user = User(1, "alex", isAdmin = true),
            sessions = runBlocking { api.sessions() }.map { if (it.current) it.copy(deviceName = "GAMING-PC (Windows)", deviceKind = app.ftbtv.core.model.DeviceKind.Web) else it },
            update = update,
            install = install,
            appVersion = "1.0.0 (1)",
            demoAvailable = true,
            deviceProfile = DesktopDeviceProfileMapper.map(DesktopCapabilities("Windows 11 PC", listOf(3840 to 2160, 1920 to 1080), audioPassthrough = false), null),
            onlineSubtitles = true,
            sourceUrl = "https://github.com/example/ftbtv",
            invite = InviteUi(busy = false, code = "K7QX-2M9P", expiresAt = "2027-01-05T12:00:00Z", installUrl = "https://media.example.com/install", serverAddress = "https://media.example.com"),
        )
    }

    private val desktop = DesktopSettingsUi(useMpvControls = false, mpvDir = "C:\\Users\\you\\AppData\\Local\\Programs\\ftbtv-app\\mpv", dataDir = "C:\\Users\\you\\AppData\\Roaming\\ftbtv-app",
        licencesDir = "C:\\Users\\you\\AppData\\Local\\Programs\\ftbtv-app\\licenses")

    private val connected = ServerSetupUiState(address = "media.example.com", current = "https://media.example.com")

    // ------------------------------------------------------------------ callbacks

    private val lists = runBlocking { FakeFtbtvApi(latencyMs = 0).searchLists("").items }.let { all ->
        ListsUiState(loading = false, mine = all.take(2), found = all.mapIndexed { i, l -> l.copy(added = i < 2) })
    }

    @Test fun lists_callTheActions() = runDesktopComposeUiTest(1280, 1400) {
        val calls = mutableListOf<String>()
        var state by mutableStateOf(lists)
        val actions = SettingsActions(lists = ListActions(
            onQuery = { state = state.copy(query = it) }, onAdd = { calls += "add:${it.id}" }, onAddLink = { calls += "link" },
            onRemove = { calls += "remove:${it.id}" }, onMove = { l, by -> calls += "move:${l.id}:$by" },
        ))
        setContent { FtTheme { SettingsContent(sample(), desktop, SettingsSection.Lists, actions, lists = state) } }
        val (a, b, c) = lists.found
        onNodeWithTag(SettingsTags.listUp(a.id)).assertIsNotEnabled()
        onNodeWithTag(SettingsTags.listUp(b.id)).performClick()
        onNodeWithTag(SettingsTags.listRemove(a.id)).performClick()
        onNodeWithTag(SettingsTags.listAdd(c.id)).performClick()
        onNodeWithTag(SettingsTags.LIST_FIELD).performTextInput("https://mdblist.com/lists/sam/best-of")
        onNodeWithTag(SettingsTags.LIST_ADD_LINK).performClick()
        assertEquals(listOf("move:${b.id}:-1", "remove:${a.id}", "add:${c.id}", "link"), calls)
    }

    @Test fun playbackToggles_callTheActions() = runDesktopComposeUiTest(1280, 900) {
        val calls = mutableListOf<String>()
        val actions = SettingsActions(
            onQuality = { calls += "quality:$it" },
            onAutoplayNext = { calls += "autoplay:$it" },
            onAudioPassthrough = { calls += "passthrough:$it" },
            onUseMpvControls = { calls += "mpv:$it" },
        )
        setContent { FtTheme { SettingsContent(sample(), desktop, SettingsSection.Playback, actions) } }
        onNodeWithTag(SettingsTags.quality(Quality.Balanced)).performClick()
        onNodeWithTag(SettingsTags.AUTOPLAY).performClick()
        onNodeWithTag(SettingsTags.PASSTHROUGH).performClick()
        onNodeWithTag(SettingsTags.MPV_CONTROLS).performClick()
        assertEquals(listOf("quality:Balanced", "autoplay:false", "passthrough:true", "mpv:true"), calls)
    }

    @Test fun serverUrl_andUpdates() = runDesktopComposeUiTest(1280, 900) {
        val calls = mutableListOf<String>()
        var section by mutableStateOf(SettingsSection.Server)
        var server by mutableStateOf(connected)
        val actions = SettingsActions(server = ServerSetupActions(onAddress = { server = server.copy(address = it) }, onConnect = { calls += "server:${server.address}" }), onInstallUpdate = { calls += "install:${it.versionCode}" }, onCheckForUpdate = { calls += "check" })
        setContent { FtTheme { SettingsContent(sample(install = UpdateProgress.Idle), desktop, section, actions, server) } }
        onNodeWithTag(SettingsTags.SERVER_SAVE).assertIsNotEnabled()
        onNodeWithTag(ServerSetupTags.FIELD).performTextClearance()
        onNodeWithTag(ServerSetupTags.FIELD).performTextInput("http://192.168.1.20:8100")
        onNodeWithTag(SettingsTags.SERVER_SAVE).performClick()
        section = SettingsSection.Updates
        waitForIdle()
        onNodeWithTag(SettingsTags.CHECK_UPDATE).performClick()
        onNodeWithTag(SettingsTags.INSTALL_UPDATE).performClick()
        assertEquals(listOf("server:http://192.168.1.20:8100", "check", "install:2"), calls)
    }

    @Test fun updatesThatCantBeChecked_offerOnlyTheReleasesPage() = runDesktopComposeUiTest(1280, 900) {
        val releases = "https://github.com/example/ftbtv/releases"
        val opened = mutableListOf<String>()
        var state by mutableStateOf(sample(install = UpdateProgress.Idle).copy(releasesUrl = releases))
        var ui by mutableStateOf(desktop.copy(installsUpdates = false))
        setContent {
            CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { opened += uri } }) {
                FtTheme { SettingsContent(state, ui, SettingsSection.Updates, SettingsActions.None) }
            }
        }
        fun assertOnlyReleases() {
            waitForIdle()
            onNodeWithTag(SettingsTags.INSTALL_UPDATE).assertDoesNotExist()
            onNodeWithTag(SettingsTags.RELEASES).performClick()
        }
        assertOnlyReleases() // no key compiled in
        ui = desktop
        state = state.copy(update = UpdateCheck.Available(release.copy(signature = null)))
        assertOnlyReleases() // the server has no signature for it
        state = state.copy(update = UpdateCheck.Available(release), install = UpdateProgress.Failed(release, "This update wasn't made by the publisher.", refused = true))
        assertOnlyReleases() // refused after the download
        assertEquals(listOf(releases, releases, releases), opened)
        state = state.copy(releasesUrl = null) // nothing compiled in: no link at all, and never the server's
        waitForIdle()
        onNodeWithTag(SettingsTags.RELEASES).assertDoesNotExist()
    }

    // ------------------------------------------------------------------ stateful: toggles persist

    @Test fun settingsScreen_togglesPersist() = runDesktopComposeUiTest(1280, 900) {
        val dataDir = File(tmp.root, "data")
        val c = AppContainer(
            BuildInfo("app.ftbtv.desktop", 1, "0.1.0", debug = true),
            dataDir = dataDir, cacheDir = File(tmp.root, "cache"), windows = false,
        )
        runBlocking { c.data.settingsStore.update { it.copy(demoMode = true) } }
        val prefs = DesktopPrefs.inDir(dataDir)
        val services = DesktopServices(prefs = prefs)
        setContent {
            WithTestLifecycle {
                ProvideAppContainer(c) {
                    CompositionLocalProvider(LocalDesktopServices provides services) {
                        FtTheme { SettingsScreen(onSubtitleAppearance = {}, onApproveDevice = {}) }
                    }
                }
            }
        }
        onNodeWithTag(SettingsTags.section(SettingsSection.Playback)).performClick()
        waitForIdle()
        assertEquals(false, c.data.settingsStore.current.audioPassthrough) // desktop default
        onNodeWithTag(SettingsTags.PASSTHROUGH).performClick()
        onNodeWithTag(SettingsTags.MPV_CONTROLS).performClick()
        onNodeWithTag(SettingsTags.quality(Quality.DataSaver)).performClick()
        onNodeWithTag(SettingsTags.AUTOPLAY).performClick()
        waitUntil(timeoutMillis = 5_000) { c.data.settingsStore.current.audioPassthrough && !c.data.settingsStore.current.autoplayNext }

        val json = File(dataDir, "settings.json").readText()
        assertTrue(json, json.contains("\"audioPassthrough\": true"))
        assertTrue(json, json.contains("\"quality\": \"DataSaver\"") || json.contains("DataSaver") || json.contains("dataSaver"))
        assertTrue(json, json.contains("\"autoplayNext\": false"))
        assertTrue(File(dataDir, DesktopPrefs.FILE_NAME).readText().contains("useMpvControls=true"))
        // and they come back on the next start
        assertEquals(true, DesktopPrefs.inDir(dataDir).current.useMpvControls)

        onNodeWithTag(SettingsTags.section(SettingsSection.Subtitles)).performClick()
        waitForIdle()
        onNodeWithTag(SettingsTags.SUBTITLES_ON).performClick()
        waitUntil(timeoutMillis = 5_000) { c.data.settingsStore.current.subtitlesEnabled }
        onNodeWithTag(SettingsTags.section(SettingsSection.Devices)).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(SettingsTags.revoke("sess_tv"))).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag(SettingsTags.revoke("sess_tv")).performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodes(hasTestTag(SettingsTags.revoke("sess_tv"))).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun desktopPrefs_roundTripAndBadFile() {
        val f = File(tmp.root, "desktop.properties")
        val p = DesktopPrefs(f)
        assertEquals(DesktopPrefs.Values(), p.current)
        p.setUseMpvControls(true)
        p.setVolume(140)
        assertEquals(DesktopPrefs.Values(useMpvControls = true, volume = 100), DesktopPrefs(f).current)
        f.writeText("useMpvControls=maybe\nvolume=abc")
        assertEquals(DesktopPrefs.Values(), DesktopPrefs(f).current)
    }

    @Test fun approveDevice_callbacks() = runDesktopComposeUiTest(1280, 800) {
        val calls = mutableListOf<String>()
        setContent { FtTheme { ApproveDeviceContent(ApproveDeviceUiState(code = "DEMO-1234"), onCode = { calls += "code:$it" }, onApprove = { calls += "approve" }, onBack = {}) } }
        onNodeWithTag(SettingsTags.APPROVE_SUBMIT).performClick()
        assertEquals(listOf("approve"), calls)
    }

    // ------------------------------------------------------------------ screenshots

    @Test fun screenshots() {
        val s = sample()
        SettingsSection.entries.forEach { section ->
            val state = when (section) {
                SettingsSection.Updates -> s
                else -> s.copy(invite = if (section == SettingsSection.Account) s.invite else null)
            }
            Screenshots.capture("settings_${section.name.lowercase()}", height = 900) { SettingsContent(state, desktop, section, SettingsActions.None, connected, lists) }
        }
        Screenshots.capture("settings_updates_ready_to_install", height = 900) {
            SettingsContent(sample(install = UpdateProgress.Idle), desktop.copy(useMpvControls = true), SettingsSection.Updates, SettingsActions.None)
        }
        Screenshots.capture("settings_updates_refused", height = 900) {
            val failed = UpdateProgress.Failed(release, WindowsUpdateVerifier.NOT_GENUINE, refused = true)
            SettingsContent(sample(install = failed).copy(releasesUrl = "https://github.com/example/ftbtv/releases"), desktop, SettingsSection.Updates, SettingsActions.None)
        }
        Screenshots.capture("settings_server_error", height = 900) {
            SettingsContent(
                s, desktop, SettingsSection.Server, SettingsActions.None,
                connected.copy(address = "nas", error = "Can't find nas. Check the spelling, and that this device is online.", httpSuggestion = "http://nas:8000"),
            )
        }
        Screenshots.capture("subtitle_appearance") {
            SubtitleAppearanceContent(SubtitleStyle(size = SubtitleSize.Large, color = SubtitleColor.Yellow, edge = SubtitleEdge.Outline), onChange = {}, onBack = {})
        }
        Screenshots.capture("subtitle_appearance_box") {
            SubtitleAppearanceContent(
                SubtitleStyle(size = SubtitleSize.Medium, background = SubtitleBackground.SemiTransparent, position = SubtitlePosition.High, bold = true),
                onChange = {}, onBack = {},
            )
        }
        Screenshots.capture("approve_device") { ApproveDeviceContent(ApproveDeviceUiState(code = "DEMO-1234"), {}, {}, {}) }
        Screenshots.capture("approve_device_done") { ApproveDeviceContent(ApproveDeviceUiState(code = "DEMO-1234", done = true), {}, {}, {}) }
    }
}
