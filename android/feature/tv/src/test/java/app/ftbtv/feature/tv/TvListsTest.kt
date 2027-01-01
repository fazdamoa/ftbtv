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
import app.ftbtv.core.model.MdbList
import app.ftbtv.core.ui.vm.ListsUiState
import app.ftbtv.feature.tv.account.ListsActions
import app.ftbtv.feature.tv.account.ListsContent
import app.ftbtv.feature.tv.ui.FtTvTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings → Lists with only the remote (Robolectric, no device). */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-night-xhdpi")
class TvListsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val all = TvSamples.lists
    private var state by mutableStateOf(ListsUiState(loading = false, mine = all.take(2), found = all.mapIndexed { i, l -> l.copy(added = i < 2) }))

    private fun ids() = state.mine.map { it.id }

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val actions = ListsActions(
            onAdd = { l -> state = state.copy(mine = state.mine + l) },
            onRemove = { l -> state = state.copy(mine = state.mine.filterNot { it.id == l.id }) },
            onMove = { l, by ->
                val i = state.mine.indexOf(l)
                if (i + by in state.mine.indices) state = state.copy(mine = state.mine.toMutableList<MdbList>().apply { add(i + by, removeAt(i)) })
            },
        )
        rule.setContent { CompositionLocalProvider(LocalInspectionMode provides true) { FtTvTheme { ListsContent(state, actions) } } }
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

    private fun focused(): String =
        rule.onAllNodes(isFocused()).fetchSemanticsNodes().single().config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

    @Test fun moveAndRemove() {
        press(Key.DirectionUp) // from the search field to the last of your lists
        assertTrue(focused(), focused().contains(all[1].name))
        press(Key.DirectionCenter)
        assertEquals("Move up", focused())
        press(Key.DirectionCenter, 2) // the second press has nowhere to go
        assertEquals(listOf(all[1].id, all[0].id), ids())
        press(Key.DirectionDown, 2)
        assertEquals("Remove from Home", focused())
        press(Key.DirectionCenter)
        assertEquals(listOf(all[0].id), ids())
        assertTrue(focused(), focused().contains(all[0].name)) // the list that's left
        press(Key.DirectionCenter) // with one list there's nothing to move
        assertEquals("Remove from Home", focused())
        press(Key.DirectionCenter)
        assertEquals(emptyList<Long>(), ids())
        press(Key.DirectionDown) // focus wasn't lost: the first result
        assertTrue(focused(), focused().contains(all[0].name))
    }

    @Test fun addFromTheResults() {
        press(Key.DirectionDown, 3)
        assertTrue(focused(), focused().contains(all[2].name))
        press(Key.DirectionCenter)
        assertEquals(all.take(3).map { it.id }, ids())
        press(Key.DirectionUp)
        press(Key.DirectionCenter) // already on Home: nothing happens
        assertEquals(3, ids().size)
    }
}
