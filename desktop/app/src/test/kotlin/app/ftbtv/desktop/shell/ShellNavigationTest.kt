package app.ftbtv.desktop.shell

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.model.RowIds
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.desktop.FtDesktopApp
import app.ftbtv.desktop.WithTestLifecycle
import app.ftbtv.desktop.server.ServerSetupTags
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.swing.SwingUtilities

/** The real shell in demo mode (FakeFtbtvApi behind the real DataModule/ViewModels): navigation and Back. */
@OptIn(ExperimentalTestApi::class)
class ShellNavigationTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun container() = AppContainer(
        BuildInfo("app.ftbtv.desktop", 1, "0.1.0", debug = true),
        dataDir = File(tmp.root, "data"),
        cacheDir = File(tmp.root, "cache"),
        windows = false,
    )

    /**
     * Navigation moves NavBackStackEntry lifecycles, which must happen on the Main dispatcher's thread (the Swing EDT
     * here, as in the real window), so interactions that navigate run there.
     */
    private fun <T> edt(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun ComposeUiTest.waitForTag(tag: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.waitForNoTag(tag: String) =
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    private fun ComposeUiTest.signIn() {
        setContent { WithTestLifecycle { FtDesktopApp(container()) } }
        edt { onNodeWithTag(ServerSetupTags.DEMO).performClick() }
        waitForTag("home.rows")
    }

    private fun ComposeUiTest.press(key: Key) {
        onNodeWithTag("shell").requestFocus()
        edt { onNodeWithTag("shell").performKeyInput { pressKey(key) } }
        waitForIdle()
    }

    @Test fun seeAllOpensBrowseWithTheRowTitle_andBackReturnsHome() = runDesktopComposeUiTest(1280, 800) {
        signIn()
        val row = "row:${RowIds.TRENDING_MOVIES}"
        waitUntil(timeoutMillis = 10_000) {
            runCatching { onNodeWithTag("home.rows").performScrollToNode(hasTestTag(row)) }.isSuccess
        }
        edt { onNodeWithTag("$row.seeAll").performClick() }
        waitForTag("browse.back")
        onNodeWithTag("screen.title").assertTextEquals("Trending Movies")
        onNodeWithTag("rail.Home").assertExists()
        edt { onNodeWithTag("browse.back").performClick() }
        waitForTag("home.rows")
    }

    @Test fun escapeClosesTheSourcesPanelFirst_thenBackspacePops() = runDesktopComposeUiTest(1280, 800) {
        signIn()
        edt { onNodeWithTag("rail.Movies").performClick() }
        waitForTag("browse.grid")
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTagPrefix("card:") }
        edt { firstCard().performClick() }
        waitForTag("detail.sources")
        onNodeWithTag("detail.sources").performClick()
        waitForTag("sources.panel")

        press(Key.Escape)
        waitForNoTag("sources.panel")
        onNodeWithTag("detail").assertExists()

        press(Key.Backspace)
        waitForNoTag("detail")
        waitForTag("browse.grid")
    }

    @Test fun altLeftOnASectionGoesBackHome() = runDesktopComposeUiTest(1280, 800) {
        signIn()
        edt { onNodeWithTag("rail.MyList").performClick() }
        waitForTag("mylist.title")
        onNodeWithTag("shell").requestFocus()
        edt { onNodeWithTag("shell").performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionLeft) } } }
        waitForTag("home.rows")
        waitForNoTag("mylist.title")
    }

    private fun ComposeUiTest.onAllNodesWithTagPrefix(prefix: String): Boolean =
        onAllNodes(androidx.compose.ui.test.SemanticsMatcher("tag starts with $prefix") { n ->
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith(prefix) == true
        }).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.firstCard() =
        onAllNodes(androidx.compose.ui.test.SemanticsMatcher("a card") { n ->
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)?.startsWith("card:") == true
        }).onFirst()
}
