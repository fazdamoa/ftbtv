package app.ftbtv.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.ui.components.WebImagesOnly
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.desktop.home.HomeContent
import app.ftbtv.desktop.login.LoginTags
import app.ftbtv.desktop.server.ServerSetupTags
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The whole stack in demo mode: real AppContainer/DataModule/ViewModels on FakeFtbtvApi, no server. */
@OptIn(ExperimentalTestApi::class)
class DemoEndToEndTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun container(debug: Boolean, server: String = "") = AppContainer(
        BuildInfo("app.ftbtv.desktop", 1, "0.1.0", debug = debug, serverUrl = server),
        dataDir = File(tmp.root, "data"),
        cacheDir = File(tmp.root, "cache"),
        windows = false,
    )

    @Test fun demoLogin_showsShellAndHomeRows() = runDesktopComposeUiTest(1280, 800) {
        val c = container(debug = true)
        setContent { WithTestLifecycle { FtDesktopApp(c) } }
        onNodeWithTag(ServerSetupTags.DEMO).performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasTestTag("home.rows")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Settings").assertExists() // nav rail
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("Continue watching", substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty() }
        // signed-in state persisted through the desktop token store
        assertTrue(File(tmp.root, "data/tokens.json").isFile)
        assertTrue(File(tmp.root, "data/settings.json").readText().contains("\"demoMode\": true"))
    }

    @Test fun releaseBuild_hasNoDemoButton() = runDesktopComposeUiTest(1280, 800) {
        val c = container(debug = false)
        setContent { WithTestLifecycle { FtDesktopApp(c) } }
        waitForIdle()
        onNodeWithTag(ServerSetupTags.CONNECT).assertExists()
        onNodeWithTag(ServerSetupTags.DEMO).assertDoesNotExist()
    }

    @Test fun bakedInServer_startsAtSignIn() = runDesktopComposeUiTest(1280, 800) {
        val c = container(debug = false, server = "https://media.example.com")
        setContent { WithTestLifecycle { FtDesktopApp(c) } }
        waitForIdle()
        onNodeWithText("Server: media.example.com").assertExists()
        onNodeWithTag(LoginTags.DEMO).assertDoesNotExist()
    }

    @Test fun imageLoader_opensOnlyWebAddresses() {
        assertTrue(WebImagesOnly in container(debug = false).newImageLoader().components.interceptors)
    }

    @Test fun screenshot_home() {
        val home = runBlocking { FakeFtbtvApi(latencyMs = 0).home() }
        Screenshots.capture("home") {
            app.ftbtv.desktop.shell.ShellFrame(selected = app.ftbtv.desktop.shell.Section.Home, onSection = {}) {
                HomeContent(HomeUiState(loading = false, hero = home.hero, rows = home.rows))
            }
        }
    }
}
