package app.ftbtv.desktop.server

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.desktop.FtDesktopApp
import app.ftbtv.desktop.Screenshots
import app.ftbtv.desktop.WithTestLifecycle
import app.ftbtv.desktop.login.LoginTags
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The server address screen: first run and "Change server", against a real (local) HTTP server. */
@OptIn(ExperimentalTestApi::class)
class ServerSetupScreenTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun container(baked: String = "") = AppContainer(
        BuildInfo("app.ftbtv.desktop", 1, "1.0.0", debug = false, serverUrl = baked),
        dataDir = File(tmp.root, "data"), cacheDir = File(tmp.root, "cache"), windows = false,
    )

    private fun ftbtvServer() = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.path == "/healthz") MockResponse().setHeader("Content-Type", "application/json").setBody("""{"ok":true,"version":"1.0.0"}""")
                else MockResponse().setResponseCode(404)
        }
    }

    /** No scheme → https is tried, fails on a plain http server, and the http version is one click away. */
    @Test fun firstRun_localServerWithoutHttps_endsAtSignIn() = runDesktopComposeUiTest(1280, 800) {
        ftbtvServer().use { server ->
            val c = container()
            setContent { WithTestLifecycle { FtDesktopApp(c) } }
            onNodeWithTag(ServerSetupTags.CONNECT).assertIsNotEnabled()
            onNodeWithTag(ServerSetupTags.CANCEL).assertDoesNotExist()
            onNodeWithTag(ServerSetupTags.FIELD).assertIsFocused() // ready to type, showing the example address
            onNodeWithText("media.example.com", useUnmergedTree = true).assertExists()
            Screenshots.save("server_first_run_focused", onRoot().captureToImage())
            onNodeWithTag(ServerSetupTags.FIELD).performTextInput("localhost:${server.port}")
            onNodeWithTag(ServerSetupTags.CONNECT).assertIsEnabled().performClick()
            waitUntil(timeoutMillis = 20_000) { onAllNodes(hasTestTag(ServerSetupTags.USE_HTTP)).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag(ServerSetupTags.USE_HTTP).performClick()
            waitUntil(timeoutMillis = 20_000) { onAllNodes(hasText("Server: http://localhost:${server.port}")).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag(LoginTags.SUBMIT).assertExists()
            assertTrue(File(tmp.root, "data/settings.json").readText().contains("\"serverUrl\": \"http://localhost:${server.port}\""))
        }
    }

    @Test fun publicHttpAddress_isRefusedWithoutARequest() = runDesktopComposeUiTest(1280, 800) {
        val c = container()
        setContent { WithTestLifecycle { FtDesktopApp(c) } }
        onNodeWithTag(ServerSetupTags.FIELD).performTextInput("http://media.example.com")
        onNodeWithTag(ServerSetupTags.FIELD).performImeAction() // Enter
        waitForIdle()
        onNodeWithTag(ServerSetupTags.ERROR).assertTextContains("https://media.example.com", substring = true)
        onNodeWithTag(ServerSetupTags.USE_HTTP).assertDoesNotExist()
        assertEquals("", c.data.settingsStore.current.serverUrl)
    }

    @Test fun changeServer_fromSignIn_andCancel() = runDesktopComposeUiTest(1280, 800) {
        ftbtvServer().use { server ->
            val c = container(baked = "https://media.example.com")
            setContent { WithTestLifecycle { FtDesktopApp(c) } }
            onNodeWithTag(LoginTags.CHANGE_SERVER).performClick()
            onNodeWithTag(ServerSetupTags.FIELD).assertTextContains("media.example.com")
            onNodeWithTag(ServerSetupTags.CANCEL).performClick()
            onNodeWithTag(LoginTags.CHANGE_SERVER).performClick()
            onNodeWithTag(ServerSetupTags.FIELD).performTextClearance()
            onNodeWithTag(ServerSetupTags.FIELD).performTextInput("http://localhost:${server.port}/some/path")
            onNodeWithTag(ServerSetupTags.CONNECT).performClick()
            waitUntil(timeoutMillis = 20_000) { onAllNodes(hasText("Server: http://localhost:${server.port}")).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun screenshots() {
        Screenshots.capture("server_first_run") { ServerSetupContent(ServerSetupUiState()) }
        Screenshots.capture("server_checking") { ServerSetupContent(ServerSetupUiState(address = "media.example.com", checking = true)) }
        Screenshots.capture("server_error") {
            ServerSetupContent(
                ServerSetupUiState(
                    address = "192.168.1.10", httpSuggestion = "http://192.168.1.10:8000",
                    error = "Can't reach 192.168.1.10. Check the address and that the server is running, and that this device is on the same network.",
                ),
                onDemo = {},
            )
        }
        Screenshots.capture("server_change", width = 1100, height = 680) {
            ServerSetupContent(ServerSetupUiState(address = "media.example.com", current = "https://media.example.com"), onCancel = {})
        }
    }
}
