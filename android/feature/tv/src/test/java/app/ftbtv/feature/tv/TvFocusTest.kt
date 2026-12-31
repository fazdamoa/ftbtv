package app.ftbtv.feature.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.ftbtv.feature.tv.home.HomeCardActions
import app.ftbtv.feature.tv.home.HomeContent
import app.ftbtv.feature.tv.shell.RailScaffold
import app.ftbtv.feature.tv.shell.TopDest
import app.ftbtv.feature.tv.ui.FtTvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** D-pad behaviour of Home inside the menu shell (Robolectric, no device). */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-night-xhdpi")
class TvFocusTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var railFocused = false

    private var home by mutableStateOf(TvSamples.home)
    private val stopped = mutableListOf<String>()

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                FtTvTheme {
                    val requesters = remember { TopDest.entries.associateWith { FocusRequester() } }
                    var top by remember { mutableStateOf(TopDest.Home) }
                    RailScaffold(top, { top = it }, requesters, { railFocused = it }) {
                        HomeContent(
                            home, {}, {}, {}, {},
                            cardActions = HomeCardActions(onStopWatching = { c ->
                                stopped += c.id
                                home = home.copy(rows = home.rows.map { r -> r.copy(items = r.items.filterNot { it.id == c.id }) })
                            }),
                        )
                    }
                }
            }
        }
        settle()
    }

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        rule.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    /** Text / content description of the focused element (cards show their title as text or description). */
    private fun focused(): String {
        val node = rule.onAllNodes(isFocused(), useUnmergedTree = false).fetchSemanticsNodes().single()
        val texts = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        return listOfNotNull(texts, desc).joinToString(" | ").ifEmpty { node.toString() }
    }

    /** Hold OK like a remote does: key down, auto-repeat downs flagged as a long press, then key up. */
    private fun holdOk() {
        val t = android.os.SystemClock.uptimeMillis()
        fun ev(action: Int, repeat: Int, flags: Int = 0) = androidx.compose.ui.input.key.KeyEvent(
            android.view.KeyEvent(t, t + repeat * 50L, action, android.view.KeyEvent.KEYCODE_DPAD_CENTER, repeat, 0, -1, 0, flags),
        )
        rule.onRoot().performKeyPress(ev(android.view.KeyEvent.ACTION_DOWN, 0))
        rule.onRoot().performKeyPress(ev(android.view.KeyEvent.ACTION_DOWN, 1, android.view.KeyEvent.FLAG_LONG_PRESS))
        rule.onRoot().performKeyPress(ev(android.view.KeyEvent.ACTION_DOWN, 2, android.view.KeyEvent.FLAG_LONG_PRESS))
        rule.onRoot().performKeyPress(ev(android.view.KeyEvent.ACTION_UP, 0)) // lands on the panel: must not pick anything
        settle()
    }

    /** Left until the menu opens; returns the element focused just before it. */
    private fun toMenu(): String {
        var last = focused()
        repeat(8) {
            if (!railFocused) {
                last = focused()
                press(Key.DirectionLeft)
            }
        }
        assertTrue("menu should have focus", railFocused)
        return last
    }

    private fun firstTitle(row: Int) = TvSamples.home.rows[row].items.first().title

    @Test fun rightFromMenuReturnsToTheSameCard() {
        press(Key.DirectionDown)
        press(Key.DirectionRight, 2)
        val was = toMenu()
        press(Key.DirectionRight)
        assertFalse(railFocused)
        assertEquals(was, focused())
    }

    @Test fun menuFromTheHeroAndBack() {
        val was = toMenu()
        press(Key.DirectionRight)
        assertFalse(railFocused)
        assertEquals(was, focused())
    }

    @Test fun choosingTheCurrentSectionReturnsToContent() {
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        val was = toMenu()
        press(Key.DirectionCenter)
        assertFalse(railFocused)
        assertEquals(was, focused())
    }

    @Test fun movingToAnotherRowLandsOnItsFirstCard() {
        press(Key.DirectionDown)
        press(Key.DirectionRight, 40) // all the way to "See all"
        press(Key.DirectionDown)
        assertTrue(focused(), focused().contains(firstTitle(1)))
        press(Key.DirectionUp) // back up: the first row has gone back to its start
        assertTrue(focused(), focused().contains(firstTitle(0)))
    }

    @Test fun holdOkOnContinueOpensOptionsAndFocusStaysInTheRow() {
        press(Key.DirectionDown) // first row: Continue watching
        val rows = home.rows
        assertEquals("continue", rows[0].id)
        val first = rows[0].items[0]
        holdOk()
        assertTrue(focused(), focused().contains("Mark as watched"))
        assertEquals(emptyList<String>(), stopped)
        press(Key.DirectionDown) // "Stop watching" / "Remove from Continue watching"
        press(Key.DirectionCenter)
        assertEquals(listOf(first.id), stopped)
        assertTrue(focused(), focused().contains(rows[0].items[1].title)) // the next card in the same row
    }

    @Test fun heroThenDownLandsOnFirstCard() {
        press(Key.DirectionDown)
        press(Key.DirectionRight, 3)
        press(Key.DirectionUp)
        press(Key.DirectionDown)
        assertTrue(focused(), focused().contains(firstTitle(0)))
    }
}
