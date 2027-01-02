package app.ftbtv.feature.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.ftbtv.feature.tv.ui.FtTvTheme
import app.ftbtv.core.model.Mood
import app.ftbtv.core.model.Row
import app.ftbtv.core.model.RowIds
import app.ftbtv.feature.tv.home.HomeCardActions
import app.ftbtv.feature.tv.home.HomeContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "What do you feel like watching?" and New picks on Home, with only the remote. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-night-xhdpi")
class TvMoodsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val titles = TvSamples.home.rows.first { it.id == "picks:for-you" }
    private val moodsRow = Row(RowIds.MOODS, "What do you feel like watching?")
    private val horror = Row("mood:horror", "Horror", items = titles.items.reversed())
    private var state by mutableStateOf(
        TvSamples.home.copy(
            rows = listOf(moodsRow, titles), moods = listOf(Mood("action", "Action"), Mood("comedy", "Comedy"), Mood("horror", "Horror")), canRefreshPicks = true,
        ),
    )
    private var asked = 0
    private val opened = mutableListOf<String>()

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        // The scroll behaviour of a real TV: see TvScrollTest
        org.robolectric.Shadows.shadowOf(rule.activity.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK, true)
        val actions = HomeCardActions(
            onMood = { id ->
                val open = id.takeIf { it != state.openMood }
                state = state.copy(openMood = open, rows = listOfNotNull(moodsRow, horror.takeIf { open != null }, titles))
            },
            onNewPicks = { asked++; state = state.copy(choosingPicks = true) },
        )
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                FtTvTheme { HomeContent(state, { opened += it.id }, {}, {}, {}, cardActions = actions) }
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

    /** The focused element's text, or its description (posters have no text). */
    private fun focused(): String = rule.onAllNodes(isFocused()).fetchSemanticsNodes().single().config.let { c ->
        c.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }?.ifEmpty { null }
            ?: c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
    }

    @Test fun openAMoodAndWatchSomethingFromIt() {
        press(Key.DirectionDown) // from the hero
        assertEquals("Action", focused())
        press(Key.DirectionRight, 2)
        press(Key.DirectionCenter)
        assertEquals("Horror", focused()) // stays on the button
        press(Key.DirectionDown)
        assertTrue(focused(), focused().contains(horror.items[0].title))
        press(Key.DirectionCenter)
        assertEquals(listOf(horror.items[0].id), opened)
        press(Key.DirectionUp)
        assertEquals("Horror", focused()) // back to the open one, not the first
        press(Key.DirectionCenter) // closes it
        press(Key.DirectionDown)
        assertTrue(focused(), focused().contains(titles.items[0].title))
        press(Key.DirectionUp, 2)
        assertEquals("Resume", focused()) // the hero
    }

    @Test fun newPicksIsLeftOfTheMoods() {
        press(Key.DirectionDown)
        press(Key.DirectionLeft)
        assertEquals("New picks", focused())
        press(Key.DirectionCenter)
        assertEquals(1, asked)
        assertEquals("Choosing…", focused()) // keeps focus while it's working
    }
}
