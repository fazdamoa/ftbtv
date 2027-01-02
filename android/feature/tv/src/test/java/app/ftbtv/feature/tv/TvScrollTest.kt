package app.ftbtv.feature.tv

import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.ftbtv.feature.tv.detail.DetailActions
import app.ftbtv.feature.tv.detail.DetailContent
import app.ftbtv.feature.tv.detail.TvPersonContent
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.ui.FtTvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Going down a page and back up again brings back the top of the page (Robolectric, no device). */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-night-xhdpi")
class TvScrollTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        // Compose scrolls differently on a real TV: it parks the focused element 30% down the list.
        shadowOf(rule.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
    }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent { CompositionLocalProvider(LocalInspectionMode provides true) { FtTvTheme(content) } }
        settle()
    }

    private fun settle() {
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        rule.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun focused(): String {
        val c = rule.onAllNodes(isFocused()).fetchSemanticsNodes().single().config
        return listOfNotNull(
            c.getOrNull(SemanticsProperties.Text)?.joinToString { it.text },
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
        ).joinToString(" | ")
    }

    /** Distance of [text] from the top of the screen, null when it isn't composed. */
    private fun top(text: String): Float? =
        rule.onAllNodesWithText(text).fetchSemanticsNodes().minOfOrNull { it.positionInRoot.y }

    private fun upUntil(text: String) {
        repeat(12) { if (!focused().contains(text)) press(Key.DirectionUp) }
        assertTrue("expected focus on $text, was ${focused()}", focused().contains(text))
    }

    @Test fun personPageShowsThePhotoAtFirstAndAgainAfterScrolling() {
        show { TvPersonContent(TvSamples.person, null, null, {}, {}) }
        val name = TvSamples.person.person!!.name
        val first = focused()
        val start = top(name)
        assertTrue("the header is on screen at first: $start", start != null && start >= 0f)
        press(Key.DirectionDown, 3)
        assertTrue("scrolled away", top(name).let { it == null || it < 0f })
        val card = rule.onAllNodes(isFocused()).fetchSemanticsNodes().single().boundsInRoot
        assertTrue("the focused card is on screen: $card", card.top >= 0f && card.height > 300f)
        upUntil(first.substringBefore(" | "))
        assertEquals(start, top(name))
    }

    @Test fun showPageComesBackToTheTop() {
        show { DetailContent(TvSamples.show, DetailActions()) }
        val overview = TvSamples.show.item!!.overview!!
        val start = top(overview)!!
        press(Key.DirectionDown, 6)
        assertTrue("scrolled away", top(overview).let { it == null || it < 0f })
        upUntil("Resume")
        assertEquals(start, top(overview))
    }

    @Test fun episodesSitInTheSamePlaceFromAboveAndBelow() {
        show { DetailContent(TvSamples.show, DetailActions(), initialFocusKey = FocusKeys.episode("s1399:1:3")) }
        val fromAbove = top("Episodes")
        press(Key.DirectionDown, 2) // the episode's buttons, then the cast
        press(Key.DirectionUp, 2)
        assertEquals(fromAbove, top("Episodes"))
    }

    @Test fun comingBackUpLandsOnTheEpisodeYouLeft() {
        show { DetailContent(TvSamples.show, DetailActions(), initialFocusKey = FocusKeys.episode("s1399:1:3")) }
        press(Key.DirectionRight, 2)
        val was = focused()
        press(Key.DirectionDown, 2)
        press(Key.DirectionUp, 2)
        assertEquals(was, focused())
        press(Key.DirectionUp)
        assertTrue(focused(), focused().contains("Season 1"))
        press(Key.DirectionUp)
        assertTrue(focused(), focused().contains("Resume"))
    }

    private fun assertFocusOnScreen() {
        val screen = rule.onRoot().fetchSemanticsNode().size
        val n = rule.onAllNodes(isFocused()).fetchSemanticsNodes().single()
        val p = n.positionInRoot
        assertTrue(
            "${focused()} at $p, ${n.size} on $screen",
            p.x >= 0 && p.y >= 0 && p.x + n.size.width <= screen.width && p.y + n.size.height <= screen.height,
        )
    }

    @Test fun everySectionComesIntoView() {
        for (state in listOf(TvSamples.show, TvSamples.movie)) {
            page = { DetailContent(state, DetailActions()) }
            if (state === TvSamples.show) show { page() } else settle()
            repeat(8) { press(Key.DirectionDown); assertFocusOnScreen() }
            repeat(8) { press(Key.DirectionUp); assertFocusOnScreen() }
        }
    }

    private var page by mutableStateOf<@Composable () -> Unit>({})

    @Test fun castAndSeasonsFollowTheFocusSideways() {
        val item = TvSamples.show.item!!
        val many = TvSamples.show.copy(
            item = item.copy(
                cast = List(20) { item.cast.first().copy(id = "p$it", name = "Person $it", image = null) },
                seasons = List(20) { item.seasons!!.first().copy(id = "s1399:${it + 1}", number = it + 1) },
            ),
        )
        show { DetailContent(many, DetailActions()) }
        press(Key.DirectionDown) // seasons
        repeat(19) { press(Key.DirectionRight); assertFocusOnScreen() }
        assertTrue(focused(), focused().contains("Season 20"))
        press(Key.DirectionDown, 3) // episodes, their buttons, cast
        repeat(19) { press(Key.DirectionRight); assertFocusOnScreen() }
        assertTrue(rule.onAllNodesWithText("Person 19").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun episodeButtonsWorkOnTheEpisodeAbove() {
        val versions = mutableListOf<String>()
        val watched = mutableListOf<Pair<String, Boolean>>()
        show {
            DetailContent(
                TvSamples.show, DetailActions(onEpisodeVersions = { versions += it }, onSetWatched = { id, w -> watched += id to w }),
                initialFocusKey = FocusKeys.episode("s1399:1:4"),
            )
        }
        press(Key.DirectionDown)
        assertTrue(focused(), focused().contains("Versions"))
        press(Key.DirectionCenter)
        assertEquals(listOf("s1399:1:4"), versions)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertEquals(listOf("s1399:1:4" to true, "s1399:1" to true), watched)
    }

    @Test fun moviePageComesBackToTheTop() {
        show { DetailContent(TvSamples.movie, DetailActions()) }
        val overview = TvSamples.movie.item!!.overview!!
        val start = top(overview)!!
        press(Key.DirectionDown, 3)
        upUntil("Resume")
        assertEquals(start, top(overview))
    }
}
