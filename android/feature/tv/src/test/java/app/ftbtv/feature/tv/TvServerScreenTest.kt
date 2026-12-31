package app.ftbtv.feature.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.feature.tv.login.ServerActions
import app.ftbtv.feature.tv.login.ServerContent
import app.ftbtv.feature.tv.ui.FtTvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The first screen people see on a TV, driven with remote keys only (Robolectric, no device). */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-night-xhdpi")
class TvServerScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var state by mutableStateOf(ServerSetupUiState())
    private var connects = 0
    private var https = 0

    private fun show(initial: ServerSetupUiState = ServerSetupUiState()) {
        state = initial
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        rule.setContent {
            FtTvTheme {
                ServerContent(
                    state,
                    ServerActions(
                        onAddress = { state = ServerSetupUiState(address = it, current = state.current) },
                        onConnect = { connects++; state = state.copy(checking = true) },
                        onUseHttp = { https++; state = state.copy(httpSuggestion = null, checking = true) },
                        onCancel = {},
                    ),
                )
            }
        }
        settle()
    }

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
    }

    private fun press(key: Key) {
        rule.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun focusedText(): String {
        val node = rule.onAllNodes(isFocused()).fetchSemanticsNodes().last()
        return node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty() +
            node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
    }

    @Test fun okOnTheFieldTypes_andGoConnects() {
        show()
        press(Key.DirectionCenter) // focus starts in the field: OK opens the keyboard
        val editor = rule.onNode(hasSetTextAction() and isFocused())
        assertEquals(ImeAction.Go, editor.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ImeAction))
        editor.performTextInput("media.example.com")
        editor.performImeAction()
        settle()
        assertEquals("media.example.com", state.address)
        assertEquals(1, connects)
        press(Key.DirectionDown) // back on the field, D-pad navigation works again
        assertTrue(focusedText(), focusedText().contains("Checking"))
    }

    @Test fun editingAPrefilledAddressStartsAtItsEnd() {
        show(ServerSetupUiState(address = "media.example.com", current = "https://media.example.com"))
        press(Key.DirectionCenter)
        val node = rule.onNode(hasSetTextAction() and isFocused())
        assertEquals(TextRange(17), node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange))
        node.performTextInput("x")
        assertEquals("media.example.comx", state.address)
    }

    @Test fun focusSurvivesTheHttpButtonGoingAway() {
        show(ServerSetupUiState(address = "nas", error = "Can't reach nas.", httpSuggestion = "http://nas:8000"))
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        assertTrue(focusedText(), focusedText().contains("Try http://nas:8000"))
        press(Key.DirectionCenter)
        assertEquals(1, https)
        assertEquals("something must stay focused", true, rule.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty())
        press(Key.DirectionDown)
        assertTrue(focusedText(), focusedText().contains("Checking"))
    }
}
