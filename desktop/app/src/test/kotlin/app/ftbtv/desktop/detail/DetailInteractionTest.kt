package app.ftbtv.desktop.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.ftbtv.core.model.Resolution
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtTheme
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.desktop.components.SampleData
import app.ftbtv.desktop.shell.playRoute
import app.ftbtv.desktop.shell.sourceRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DetailInteractionTest {
    @Test fun resumeAndStartOverBuildPlayerRoutes() = runDesktopComposeUiTest(1280, 800) {
        val routes = mutableListOf<Route>()
        setContent { FtTheme { DetailContent(SampleData.detail("m603"), DetailActions(onPlay = { id, start -> routes += playRoute(id, start) })) } }
        onNodeWithText("Resume").assertExists() // The Matrix is 35 % in
        onNodeWithTag("detail.play").performClick()
        onNodeWithTag("detail.startOver").performClick()
        assertEquals(listOf<Route>(Route.Player("m603"), Route.Player("m603", startPositionMs = 0L)), routes)
    }

    @Test fun showPlaysNextUpAndEpisodes() = runDesktopComposeUiTest(1280, 800) {
        val routes = mutableListOf<Route>()
        val watched = mutableListOf<Pair<String, Boolean>>()
        val state = SampleData.detail("s1396") // Breaking Bad: next up S2 · E5 (12 % in)
        val next = state.playAction!!.itemId
        setContent {
            FtTheme {
                DetailContent(state, DetailActions(onPlay = { id, start -> routes += playRoute(id, start) }, onSetWatched = { id, w -> watched += id to w }))
            }
        }
        onNodeWithTag("detail.play").performClick()
        assertEquals(Route.Player(next), routes.last())

        val other = state.currentSeason!!.episodes.first { it.id != next && it.aired }
        onNodeWithTag("detail.list").performScrollToNode(hasTestTag("detail.episodes"))
        onNodeWithTag("episode:${other.id}").performClick()
        assertEquals(Route.Player(other.id), routes.last())
        onNodeWithTag("episode.watched:${other.id}").performClick()
        assertEquals(other.id to (other.progress?.watched != true), watched.last())
    }

    @Test fun sourcesPanelPickNavigatesWithTheSourceId() = runDesktopComposeUiTest(1280, 800) {
        val sources = SourcesUiState(
            loading = false,
            sources = listOf(
                SourceInfo("best", "2160p · HDR10 · Atmos 7.1", releaseName = "The.Matrix.1999.2160p.UHD", resolution = Resolution.P2160, playable = true, cached = true),
                SourceInfo("dv", "2160p · DV · TrueHD 7.1", resolution = Resolution.P2160, playable = false, reason = "This PC can't play Dolby Vision profile 5"),
            ),
        )
        var picked: Route? = null
        var closed = false
        setContent {
            FtTheme {
                var open by remember { mutableStateOf(false) }
                DetailContent(
                    SampleData.detail("m603"),
                    DetailActions(
                        onSources = { open = true },
                        onCloseSources = { open = false; closed = true },
                        onPickSource = { picked = sourceRoute("m603", it) },
                    ),
                    sources = if (open) sources else null,
                )
            }
        }
        onNodeWithTag("sources.panel").assertDoesNotExist()
        onNodeWithTag("detail.sources").performClick()
        onNodeWithTag("sources.panel").assertExists()
        onNodeWithText("This PC can't play Dolby Vision profile 5").assertExists()
        onNodeWithTag("source:dv").performClick()
        assertNull("unplayable sources can't be picked", picked)
        onNodeWithTag("source:best").performClick()
        assertEquals(Route.Player("m603", sourceId = "best"), picked)
        assertFalse(closed)
    }

    @Test fun episodesHaveVersionsAndRatings() = runDesktopComposeUiTest(1280, 800) {
        val asked = mutableListOf<String>()
        val state = SampleData.detail("s1396")
        setContent { FtTheme { DetailContent(state, DetailActions(onEpisodeSources = { asked += it })) } }
        onNodeWithTag("detail.list").performScrollToNode(hasTestTag("detail.episodes"))
        onNodeWithTag("season.rating").assertExists()
        val ep = state.currentSeason!!.episodes.first { it.aired }
        onNodeWithTag("episode.versions:${ep.id}").performClick()
        assertEquals(listOf(ep.id), asked)
    }

    @Test fun requestOnlyWhenNotInLibrary() {
        assertTrue(canRequest(SampleData.detail("m545611")))
        assertFalse(canRequest(SampleData.detail("s1399")))
    }

    @Test fun castMemberOpensTheirPage() = runDesktopComposeUiTest(1280, 800) {
        val routes = mutableListOf<Route>()
        val state = SampleData.detail("m603")
        val keanu = state.item!!.cast.first()
        setContent {
            FtTheme { DetailContent(state, DetailActions(onPerson = { p -> routes += Route.Person(p.id!!, p.name, p.image) })) }
        }
        onNodeWithTag("detail.list").performScrollToNode(hasTestTag("detail.cast"))
        onNodeWithTag("cast:0").performClick()
        assertEquals(Route.Person(keanu.id!!, "Keanu Reeves", keanu.image), routes.single())
    }

    @Test fun personPageShowsBioAndFilmography() = runDesktopComposeUiTest(1280, 800) {
        val opened = mutableListOf<String>()
        val person = kotlinx.coroutines.runBlocking {
            val api = app.ftbtv.core.data.fake.FakeFtbtvApi(latencyMs = 0)
            api.person(api.item("m603").cast.first().id!!)
        }
        setContent {
            FtTheme { PersonContent(app.ftbtv.core.ui.vm.PersonUiState(false, person), null, null, { opened += it.id }, {}) }
        }
        onNodeWithTag("person.name").assertExists()
        onNodeWithText("Actor").assertExists()
        onNodeWithTag("person.bio").performClick()
        onNodeWithText("Show less").assertExists()
        onNodeWithTag("card:m603").performClick()
        assertEquals(listOf("m603"), opened)
    }

    @Test fun personScreenshot() {
        val api = app.ftbtv.core.data.fake.FakeFtbtvApi(latencyMs = 0)
        val person = kotlinx.coroutines.runBlocking {
            val matrix = api.item("m603")
            val roles = listOf("Neo", "John Wick", "Johnny Utah", "Jack Traven", "Kevin Lomax", "John Constantine")
            api.person(matrix.cast.first().id!!).copy(
                image = "https://image.tmdb.org/t/p/h632/8RZLOyYGsoRe9p44q3xin9QkMHv.jpg",
                biography = "Keanu Charles Reeves is a Canadian actor. Reeves is known for his roles in Bill & Ted's " +
                    "Excellent Adventure, Speed, Point Break, and The Matrix franchise as Neo. He has collaborated with " +
                    "major directors such as Stephen Frears, Gus Van Sant and Bernardo Bertolucci.",
                birthday = "1964-09-02", age = 62, placeOfBirth = "Beirut, Lebanon",
                credits = (listOf(matrix) + matrix.similar).distinctBy { it.id }.mapIndexed { i, c ->
                    app.ftbtv.core.model.Card(c.id, c.kind, c.title, "${roles[i % roles.size]} · ${c.year}", c.year, images = c.images)
                },
            )
        }
        app.ftbtv.desktop.Screenshots.capture("person") {
            PersonContent(app.ftbtv.core.ui.vm.PersonUiState(false, person), null, null, {}, {}, onBack = {})
        }
    }
}
