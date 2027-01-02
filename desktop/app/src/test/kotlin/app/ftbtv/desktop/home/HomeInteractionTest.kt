package app.ftbtv.desktop.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import coil3.compose.LocalAsyncImagePreviewHandler
import app.ftbtv.core.ui.components.PreviewImages
import app.ftbtv.desktop.Screenshots
import app.ftbtv.desktop.shell.Section
import app.ftbtv.desktop.shell.ShellFrame
import java.io.File
import javax.imageio.ImageIO
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Mood
import app.ftbtv.core.model.Row
import app.ftbtv.core.model.RowIds
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtTheme
import app.ftbtv.desktop.components.SampleData
import app.ftbtv.desktop.shell.playRoute
import app.ftbtv.desktop.shell.seeAllRoute
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class HomeInteractionTest {
    private val home = SampleData.home

    @Test fun seeAll_navigatesToBrowseWithTheRowsPath() = runDesktopComposeUiTest(1280, 800) {
        var route: Route? = null
        setContent { FtTheme { HomeContent(home, onSeeAll = { route = seeAllRoute(it) }) } }
        onNodeWithTag("home.rows").performScrollToNode(hasTestTag("row:${RowIds.TRENDING_SHOWS}"))
        onNodeWithTag("row:${RowIds.TRENDING_SHOWS}.seeAll").performClick()
        assertEquals(Route.Browse("show", "/v1/browse/show?sort=trending", "Trending Shows"), route)
    }

    @Test fun continueWatchingCardPlays_posterCardOpensDetail() = runDesktopComposeUiTest(1280, 800) {
        val played = mutableListOf<Route>()
        val opened = mutableListOf<String>()
        setContent { FtTheme { HomeContent(home, onPlay = { played += playRoute(it.id) }, onOpen = { opened += it.id }) } }
        val cont = home.rows.first { it.id == RowIds.CONTINUE }.items.first()
        onNodeWithTag("home.rows").performScrollToNode(hasTestTag("row:${RowIds.CONTINUE}"))
        onNode(hasTestTag("card:${cont.id}") and hasAnyAncestor(hasTestTag("row:${RowIds.CONTINUE}"))).performClick()
        assertEquals(listOf<Route>(Route.Player(cont.id)), played)

        val poster = home.rows.first { it.id == RowIds.TRENDING_MOVIES }.items.first()
        onNodeWithTag("home.rows").performScrollToNode(hasTestTag("row:${RowIds.TRENDING_MOVIES}"))
        onNode(hasTestTag("card:${poster.id}") and hasAnyAncestor(hasTestTag("row:${RowIds.TRENDING_MOVIES}"))).performClick()
        assertEquals(listOf(poster.id), opened)
    }

    @Test fun heroPlayAndMoreInfo() = runDesktopComposeUiTest(1280, 800) {
        var played: Card? = null
        var opened: Card? = null
        setContent { FtTheme { HomeContent(home, onPlay = { played = it }, onOpen = { opened = it }) } }
        onNodeWithTag("hero.play").performClick()
        onNodeWithTag("hero.info").performClick()
        assertEquals(home.hero.first().id, played?.id)
        assertEquals(home.hero.first().id, opened?.id)
    }

    /** Hover: card lifts with the gold outline + play overlay, row arrows appear (written as home_hover.png). */
    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    @Test fun moodsAndNewPicks() = runDesktopComposeUiTest(1280, 800) {
        val picks = home.rows.first { it.id == "picks:for-you" }
        val asked = mutableListOf<String>()
        val state = home.copy(
            hero = emptyList(),
            rows = listOf(Row(RowIds.MOODS, "What do you feel like watching?"), Row("mood:horror", "Horror", items = picks.items.reversed()), picks),
            moods = listOf(Mood("action", "Action"), Mood("comedy", "Comedy"), Mood("horror", "Horror")), openMood = "horror", canRefreshPicks = true,
        )
        setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides PreviewImages.handler(File("build/screenshot-images")),
            ) {
                FtTheme { HomeContent(state, cardActions = HomeCardActions(onMood = { asked += it }, onNewPicks = { asked += "new" })) }
            }
        }
        onNodeWithText("Comedy").performClick()
        onNodeWithText("New picks").performClick()
        assertEquals(listOf("comedy", "new"), asked)
        Screenshots.dir.mkdirs()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(Screenshots.dir, "home_moods.png"))
    }

    @Test fun hoverHighlightsCardAndShowsRowArrows() = runDesktopComposeUiTest(1280, 800) {
        setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides PreviewImages.handler(File("build/screenshot-images")),
            ) {
                FtTheme {
                    ShellFrame(Section.Home, {}, SampleData.user) { HomeContent(home, details = SampleData.heroDetails) }
                }
            }
        }
        val hovered = home.rows.first { it.id == RowIds.RECENTLY_ADDED }.items[1]
        onNodeWithTag("home.rows").performScrollToNode(hasTestTag("row:${RowIds.RECENTLY_ADDED}"))
        val card = onNode(hasTestTag("card:${hovered.id}") and hasAnyAncestor(hasTestTag("row:${RowIds.RECENTLY_ADDED}")))
        card.performMouseInput { moveTo(center) }
        waitForIdle()
        val img = onRoot().captureToImage().toAwtImage()
        Screenshots.dir.mkdirs()
        ImageIO.write(img, "png", File(Screenshots.dir, "home_hover.png"))
        onAllNodesWithContentDescription("Scroll right").fetchSemanticsNodes().let { assertEquals(1, it.size) }
        onAllNodesWithContentDescription("Scroll left").fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    @Test fun seeAllRoute_typeFollowsTheRow() {
        val rows = home.rows.associateBy { it.id }
        assertEquals("movie", seeAllRoute(rows.getValue(RowIds.POPULAR_MOVIES)).type)
        assertEquals("show", seeAllRoute(rows.getValue(RowIds.TOP_RATED_SHOWS)).type)
        assertEquals("/v1/watchlist", seeAllRoute(rows.getValue(RowIds.WATCHLIST)).path)
    }
}
