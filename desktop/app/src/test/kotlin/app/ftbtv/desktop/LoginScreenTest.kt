package app.ftbtv.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.ftbtv.core.ui.theme.FtTheme
import app.ftbtv.core.ui.vm.LoginMode
import app.ftbtv.core.ui.vm.LoginUiState
import app.ftbtv.desktop.login.LoginContent
import app.ftbtv.desktop.login.LoginTags
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class LoginScreenTest {

    private val dev = LoginUiState(serverUrl = "https://media.example.com", demoAvailable = true)

    @Test fun screenshot_login() {
        val f = Screenshots.capture("login") { LoginContent(dev.copy(username = "alex")) }
        assertTrue(f.length() > 10_000)
    }

    @Test fun screenshot_register_withError() {
        Screenshots.capture("login_register_error") {
            LoginContent(
                dev.copy(mode = LoginMode.Register, inviteCode = "ABCD-EFGH", username = "newuser", password = "short", error = "That invite code isn't valid."),
                signedOutMessage = "Your session expired. Please sign in again.",
            )
        }
    }

    @Test fun semantics_submitNeedsUsernameAndPassword_demoOnlyInDevBuilds() = runDesktopComposeUiTest(1280, 800) {
        var state by mutableState(dev)
        var changeServer = false
        setContent {
            FtTheme {
                LoginContent(
                    state,
                    actions = app.ftbtv.desktop.login.LoginActions(
                        onUsername = { state = state.copy(username = it) },
                        onPassword = { state = state.copy(password = it) },
                        onChangeServer = { changeServer = true },
                    ),
                )
            }
        }
        onNodeWithTag(LoginTags.SUBMIT).assertIsNotEnabled()
        onNodeWithTag(LoginTags.USERNAME).performTextInput("alex")
        onNodeWithTag(LoginTags.PASSWORD).performTextInput("hunter2hunter2")
        onNodeWithTag(LoginTags.SUBMIT).assertIsEnabled()
        onNodeWithTag(LoginTags.DEMO).assertExists()
        onNodeWithText("Server: media.example.com").assertExists()
        onNodeWithTag(LoginTags.CHANGE_SERVER).performClick()
        assertTrue(changeServer)

        state = state.copy(demoAvailable = false)
        waitForIdle()
        onNodeWithTag(LoginTags.DEMO).assertDoesNotExist()
    }
}

/** Tiny local helper so the test can drive the stateless content like a ViewModel would. */
private fun <T> mutableState(initial: T) = androidx.compose.runtime.mutableStateOf(initial)
