package app.ftbtv.desktop.components

import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.model.SourcesRequest
import app.ftbtv.core.model.User
import app.ftbtv.core.ui.vm.BrowseUiState
import app.ftbtv.core.ui.vm.DetailUiState
import app.ftbtv.core.ui.vm.DetailViewModel
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.RequestsUiState
import app.ftbtv.core.ui.vm.SearchUiState
import app.ftbtv.core.ui.vm.SeasonUi
import app.ftbtv.core.ui.vm.SourcesUiState
import kotlinx.coroutines.runBlocking
import java.time.Instant

/** UI states built from the demo FakeFtbtvApi (real TMDB ids/art), as the ViewModels would produce them. */
object SampleData {
    private val api = FakeFtbtvApi(latencyMs = 0)
    private fun <T> get(block: suspend FakeFtbtvApi.() -> T): T = runBlocking { api.block() }

    val user = User(1, "demo", isAdmin = true)

    val home: HomeUiState by lazy { get { home() }.let { HomeUiState(loading = false, hero = it.hero, rows = it.rows) } }

    /** Full details of the hero titles (as HomeViewModel.details holds them). */
    val heroDetails: Map<String, ItemDetail> by lazy { home.hero.associate { it.id to get { item(it.id) } } }

    fun detail(id: String): DetailUiState {
        val item = get { item(id) }
        val season = DetailViewModel.defaultSeason(item)
        val seasons = if (season != null) mapOf(season to get { season(id, season) }.let { SeasonUi(false, it.season, it.episodes) }) else emptyMap()
        return DetailUiState(loading = false, item = item, playAction = DetailViewModel.playActionFor(item), selectedSeason = season, seasons = seasons)
    }

    fun sources(id: String): SourcesUiState {
        val list = get { sources(id, SourcesRequest(DeviceProfile())) }.sources
        return SourcesUiState(false, list.sortedWith(compareByDescending<SourceInfo> { it.playable }.thenByDescending { it.rank }))
    }

    val genres by lazy { get { genres() } }

    fun browse(type: MediaType = MediaType.Movie): BrowseUiState {
        val page = get { browse(type, BrowseSort.Popular, null, 1) }
        return BrowseUiState(type, BrowseSort.Popular, null, if (type == MediaType.Movie) genres.movie else genres.show, list = PagedList(page.items, page.page, page.totalPages))
    }

    fun seeAll(path: String, title: String): BrowseUiState {
        val page = get { browsePath(path, 1) }
        return BrowseUiState(MediaType.Movie, fixedPath = path, title = title, list = PagedList(page.items, page.page, page.totalPages))
    }

    fun search(q: String): SearchUiState {
        val page = get { search(q, 1) }
        return SearchUiState(q, PagedList(page.items, page.page, page.totalPages))
    }

    val popular: PagedList<Card> by lazy { get { browsePath("/v1/browse/movie?sort=trending", 1) }.let { PagedList(it.items, it.page, it.totalPages) } }

    /** My list (Continue watching, Watchlist, Shows you follow, Recently watched). */
    fun myList(): HomeUiState = HomeUiState(loading = false, rows = get { myList() }.rows)

    /** The demo's seeded jobs plus a request that's downloading (42 %). */
    fun requests(): Pair<RequestsUiState, Map<String, Card>> {
        val now = Instant.now()
        val downloading = Job("job_dl", "m157336", JobKind.Request, JobStatus.Downloading, progress = 0.42f, createdAt = now.minusSeconds(600).toString())
        val searching = Job("job_search", "s94997:2:1", JobKind.Follow, JobStatus.Searching, createdAt = now.minusSeconds(60).toString())
        val jobs = listOf(downloading, searching) + get { requests() }
        val titles = jobs.associate { it.itemId to get { item(it.itemId) }.toCard() }
        return RequestsUiState(false, jobs) to titles
    }
}
