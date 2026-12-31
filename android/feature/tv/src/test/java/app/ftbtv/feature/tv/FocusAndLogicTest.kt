package app.ftbtv.feature.tv

import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Quality
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.feature.tv.account.QUALITIES
import app.ftbtv.feature.tv.account.cycle
import app.ftbtv.feature.tv.browse.shouldLoadMore
import app.ftbtv.feature.tv.detail.initials
import app.ftbtv.feature.tv.detail.resolutionLabel
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.focus.FocusMemory
import app.ftbtv.feature.tv.home.HeroRotation
import app.ftbtv.feature.tv.home.playsDirectly
import app.ftbtv.feature.tv.home.showName
import app.ftbtv.feature.tv.ui.PivotBringIntoViewSpec
import app.ftbtv.core.model.ItemKind
import app.ftbtv.feature.tv.player.Scrubber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusMemoryTest {
    @Test fun remembersLastFocusedKeyAndRestoresIt() {
        val m = FocusMemory()
        m.onFocused(FocusKeys.card("trendingMovies", "m603"))
        m.onFocused(FocusKeys.card("continue", "s1399:1:3"))
        assertEquals("card:continue/s1399:1:3", m.target({ true }, fallback = "btn:play"))
    }

    @Test fun fallsBackWhenRememberedElementIsGone() {
        val m = FocusMemory("card:continue/m603")
        assertEquals("btn:play", m.target({ it == "btn:play" }, fallback = "btn:play"))
        assertNull(m.target({ false }, fallback = "btn:play"))
        assertNull(FocusMemory().target({ true }, fallback = null))
    }

    @Test fun survivesSaveAndRestore() {
        val saved = with(FocusMemory.saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(FocusMemory("grid:m27205")) }!!
        assertEquals("grid:m27205", FocusMemory.saver.restore(saved)!!.lastKey)
        val empty = with(FocusMemory.saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(FocusMemory()) }!!
        assertNull(FocusMemory.saver.restore(empty)!!.lastKey)
    }

    @Test fun keysAreUniquePerRowAndParseBack() {
        val a = FocusKeys.card("watchlist", "m603")
        val b = FocusKeys.card("trendingMovies", "m603")
        assertTrue(a != b)
        assertEquals("watchlist", FocusKeys.rowOf(a))
        assertNull(FocusKeys.rowOf(FocusKeys.grid("m603")))
        assertNull(FocusKeys.rowOf(null))
    }
}

class HeroRotationTest {
    private fun card(id: String) = Card(id = id, title = id)

    @Test fun wrapsAround() {
        val r = HeroRotation(3)
        assertEquals(1, r.next(0))
        assertEquals(0, r.next(2))
        assertEquals(2, r.previous(0))
        assertEquals(0, HeroRotation(0).next(5))
    }

    @Test fun advancesOnlyWhenHeroIsActiveAndIdleLongEnough() {
        val r = HeroRotation(4, intervalMs = 8_000)
        assertTrue(r.shouldAdvance(heroActive = true, msSinceLastChangeOrInput = 8_000))
        assertFalse(r.shouldAdvance(heroActive = true, msSinceLastChangeOrInput = 7_999))
        assertFalse(r.shouldAdvance(heroActive = false, msSinceLastChangeOrInput = 60_000))
        assertFalse(HeroRotation(1).shouldAdvance(true, 60_000))
    }

    @Test fun focusedRowCardTakesOverTheHero() {
        val hero = listOf(card("h1"), card("h2"))
        assertEquals("h2", HeroRotation.displayed(hero, 1, card("c1"), focusInRows = false, fallback = null)?.id)
        assertEquals("c1", HeroRotation.displayed(hero, 1, card("c1"), focusInRows = true, fallback = null)?.id)
        assertEquals("h1", HeroRotation.displayed(hero, 7, null, focusInRows = true, fallback = null)?.id)
        assertEquals("f", HeroRotation.displayed(emptyList(), 0, null, focusInRows = false, fallback = card("f"))?.id)
    }

    @Test fun continueAndNextUpPlayDirectly() {
        assertTrue(playsDirectly("continue"))
        assertFalse(playsDirectly("nextUp")) // opens the show on that episode
        assertFalse(playsDirectly("watchlist"))
    }

    @Test fun episodeHeroShowsTheShowsName() {
        assertEquals("Game of Thrones", showName(Card("s1399:1:3", ItemKind.Episode, "Lord Snow", subtitle = "S1 · E3 · Game of Thrones")))
        assertEquals("Lord Snow", showName(Card("s1399:1:3", ItemKind.Episode, "Lord Snow", subtitle = "S1 · E3")))
        assertEquals("Dune", showName(Card("m1", ItemKind.Movie, "Dune", subtitle = "2021")))
    }

    /** Detail pages: a row below the fold comes up just far enough to show its labels, keeping the top on screen. */
    @Test fun pageScrollBringsLowerRowsUpJustEnough() {
        val spec = PivotBringIntoViewSpec(104f, onlyWhenNeeded = true, bottomMarginPx = 40f)
        assertEquals(0f, spec.calculateScrollDistance(300f, 90f, 540f), 0.01f) // fully visible: stay
        assertEquals(40f, spec.calculateScrollDistance(450f, 90f, 540f), 0.01f) // cut off: up by the overflow
        assertEquals(-154f, spec.calculateScrollDistance(-50f, 90f, 540f), 0.01f) // above: back to the pivot
    }
}

class ScrubberTest {
    @Test fun tapsMoveTenSeconds() {
        val s = Scrubber()
        assertEquals(70_000L, s.step(+1, 0, currentMs = 60_000, durationMs = 600_000))
        assertEquals(80_000L, s.step(+1, 0, currentMs = 60_000, durationMs = 600_000)) // accumulates from the pending target
        assertEquals(70_000L, s.step(-1, 0, currentMs = 60_000, durationMs = 600_000))
        assertEquals(70_000L, s.commit())
        assertFalse(s.isScrubbing)
        assertNull(s.commit())
    }

    @Test fun holdingAccelerates() {
        assertEquals(10_000L, Scrubber.stepMs(0))
        assertEquals(10_000L, Scrubber.stepMs(5))
        assertEquals(30_000L, Scrubber.stepMs(6))
        assertEquals(60_000L, Scrubber.stepMs(16))
        assertEquals(120_000L, Scrubber.stepMs(40))
        val s = Scrubber()
        var t = 0L
        repeat(20) { t = s.step(+1, it, currentMs = 0, durationMs = 10_000_000) }
        assertEquals(6 * 10_000L + 10 * 30_000L + 4 * 60_000L, t)
    }

    @Test fun clampsToStartAndBeforeTheEnd() {
        val s = Scrubber()
        assertEquals(0L, s.step(-1, 0, currentMs = 3_000, durationMs = 100_000))
        s.cancel()
        assertEquals(98_000L, s.step(+1, 40, currentMs = 90_000, durationMs = 100_000))
    }
}

class SmallLogicTest {
    @Test fun loadMoreNearTheEndOnly() {
        val list = PagedList(items = List(24) { it }, page = 1, totalPages = 3)
        assertFalse(shouldLoadMore(5, 24, list))
        assertTrue(shouldLoadMore(12, 24, list))
        assertFalse(shouldLoadMore(23, 24, list.copy(page = 3)))
        assertFalse(shouldLoadMore(23, 24, list.copy(loadingMore = true)))
        assertFalse(shouldLoadMore(23, 24, list.copy(error = "x")))
    }

    @Test fun cyclesSettingsOptions() {
        assertEquals(Quality.Best, cycle(QUALITIES, null))
        assertEquals(null, cycle(QUALITIES, Quality.DataSaver))
    }

    @Test fun formatting() {
        assertEquals("media.example.com/link", app.ftbtv.core.data.net.ServerAddress.display("https://media.example.com/link"))
        assertEquals("4K", resolutionLabel("2160p"))
        assertNull(resolutionLabel("unknown"))
        assertEquals("KR", initials("Keanu Reeves"))
        assertEquals("Z", initials("Zendaya"))
    }
}
