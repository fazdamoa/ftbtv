package app.ftbtv.desktop.shell

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.SearchUiState
import app.ftbtv.desktop.Screenshots
import app.ftbtv.desktop.browse.BrowseContent
import app.ftbtv.desktop.components.SampleData
import app.ftbtv.desktop.detail.DetailActions
import app.ftbtv.desktop.detail.DetailContent
import app.ftbtv.desktop.home.HomeContent
import app.ftbtv.desktop.requests.RequestsContent
import app.ftbtv.desktop.search.SearchContent
import org.junit.Test

/**
 * Screenshots of the browse screens (rail included) at 1280×800 and, for the main ones, 1920×1080 (the wide
 * sidebar): `app/build/screenshots/<name>.png`.
 */
class BrowseScreensScreenshotTest {
    private fun shot(name: String, section: Section?, wide: Boolean = false, content: @Composable () -> Unit) {
        val (w, h) = if (wide) 1920 to 1080 else 1280 to 800
        Screenshots.capture(name, w, h) { ShellFrame(section, {}, SampleData.user) { content() } }
    }

    private fun both(name: String, section: Section?, content: @Composable () -> Unit) {
        shot(name, section, content = content)
        shot("${name}_1920", section, wide = true, content = content)
    }

    @Test fun home() = both("home", Section.Home) {
        HomeContent(SampleData.home, details = SampleData.heroDetails)
    }

    @Test fun homeLoadingAndError() {
        shot("home_loading", Section.Home) { HomeContent(HomeUiState(loading = true)) }
        shot("home_error", Section.Home) { HomeContent(HomeUiState(loading = false, error = "Can't reach the server. Check your connection.")) }
    }

    @Test fun detailMovie() {
        val state = SampleData.detail("m603")
        val best = SampleData.sources("m603").sources.firstOrNull { it.playable }
        both("detail_movie", null) { DetailContent(state, DetailActions(onBack = {}), bestSource = best) }
    }

    @Test fun detailShow() {
        val state = SampleData.detail("s1399")
        both("detail_show", null) { DetailContent(state, DetailActions(onBack = {})) }
        // Scrolled down to the seasons tabs and episode list.
        both("detail_show_episodes", null) {
            DetailContent(state, DetailActions(onBack = {}), listState = rememberLazyListState(1))
        }
    }

    @Test fun detailEpisodeAndRequest() {
        shot("detail_episode", null) { DetailContent(SampleData.detail("s1399:1:3"), DetailActions(onBack = {})) }
        // Everything Everywhere All at Once: not in the library → Request.
        shot("detail_request", null) { DetailContent(SampleData.detail("m545611"), DetailActions(onBack = {})) }
    }

    @Test fun sourcesPanel() {
        val state = SampleData.detail("m603")
        val sources = SampleData.sources("m603")
        both("detail_sources", null) { DetailContent(state, DetailActions(onBack = {}), sources = sources) }
    }

    @Test fun reviewsPanel() {
        shot("detail_reviews", null) { DetailContent(SampleData.detail("m693134"), DetailActions(onBack = {}), initialReview = 1) }
    }

    @Test fun browse() {
        val state = SampleData.browse()
        both("browse", Section.Movies) { BrowseContent(state, {}, {}, {}, {}, {}) }
        shot("browse_see_all", null) {
            BrowseContent(SampleData.seeAll("/v1/browse/show?sort=trending", "Trending Shows"), {}, {}, {}, {}, {}, onBack = {})
        }
    }

    @Test fun search() {
        val state = SampleData.search("the")
        both("search", Section.Search) { SearchContent(state, SampleData.popular, {}, {}, {}, {}) }
        shot("search_empty", Section.Search) { SearchContent(SearchUiState(), SampleData.popular, {}, {}, {}, {}) }
        shot("search_no_results", Section.Search) {
            SearchContent(SearchUiState("zzxq", PagedList(page = 1, totalPages = 1)), SampleData.popular, {}, {}, {}, {})
        }
    }

    @Test fun myList() {
        val state = SampleData.myList()
        both("my_list", Section.MyList) { HomeContent(state, title = "My list") }
    }

    @Test fun requests() {
        val (state, titles) = SampleData.requests()
        both("requests", Section.Requests) { RequestsContent(state, titles, {}, {}) }
    }
}
