package app.ftbtv.core.ui.vm

import app.ftbtv.core.model.ItemKind
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.settings.SettingsStore
import app.ftbtv.core.data.settings.withRecentSearch
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Genre
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.Row
import app.ftbtv.core.model.AgentRequest
import app.ftbtv.core.model.AgentResponse
import app.ftbtv.core.model.Mood
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.RowIds
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ Home

@Immutable
data class HomeUiState(
    val loading: Boolean = true,
    val hero: List<Card> = emptyList(),
    val rows: List<Row> = emptyList(),
    val error: String? = null,
    /** A background refresh (pull-to-refresh / after a change) is running; keep showing content. */
    val refreshing: Boolean = false,
    /** One-shot message (e.g. a card action failed). */
    val message: String? = null,
    /** The buttons of the [RowIds.MOODS] row; the open one's titles are the row below it. */
    val moods: List<Mood> = emptyList(),
    val openMood: String? = null,
    /** New titles for the picks rows can be asked for. */
    val canRefreshPicks: Boolean = false,
    /** They were asked for and aren't there yet. */
    val choosingPicks: Boolean = false,
) {
    /** The row that gets the "New picks" button. */
    val firstPicksRow: String? get() = rows.firstOrNull { it.id.startsWith(RowIds.PICKS_PREFIX) }?.id
}

/** Puts the moods (and the open one's titles) above the first picks row, or else below Continue watching and Next up. */
internal fun withMoods(rows: List<Row>, show: Boolean, open: Row?): List<Row> {
    val plain = rows.filterNot { it.id == RowIds.MOODS || it.id.startsWith(RowIds.MOOD_PREFIX) }
    if (!show) return plain
    val picks = plain.indexOfFirst { it.id.startsWith(RowIds.PICKS_PREFIX) }
    val at = if (picks >= 0) picks else plain.count { it.id == RowIds.CONTINUE || it.id == RowIds.NEXT_UP }
    return plain.take(at) + listOfNotNull(Row(RowIds.MOODS, "What do you feel like watching?"), open) + plain.drop(at)
}

/** Rows you can take titles off ("Stop watching" / "Remove"): hold OK, long-press or right-click. */
fun Row.hasCardActions(): Boolean = id == RowIds.CONTINUE || id == RowIds.NEXT_UP || id == RowIds.UPCOMING

/** Of those, the rows whose cards can also be marked as watched (a Coming soon episode hasn't aired). */
fun Row.canMarkWatched(): Boolean = hasCardActions() && id != RowIds.UPCOMING

/** Label of the action that takes [card] off this row (the whole show, for an episode). */
fun Row.removeLabel(card: Card): String = when {
    id == RowIds.UPCOMING -> "Remove from Coming soon"
    card.kind == ItemKind.Episode -> "Stop watching this show"
    else -> "Remove from Continue watching"
}

/**
 * `GET /v1/home` (or another rows source: My list uses `GET /v1/mylist`). Reloads quietly whenever
 * watchlist/progress/watched change elsewhere.
 */
@OptIn(FlowPreview::class)
class HomeViewModel(
    private val catalog: CatalogRepository,
    changes: DataChanges,
    /** Home itself, with the moods and New picks; false for My list. */
    private val isHome: Boolean = true,
    private val source: suspend () -> app.ftbtv.core.model.HomeResponse = { catalog.home() },
) : ViewModel() {
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        load()
        changes.events.debounce(500).onEach { refresh() }.launchIn(viewModelScope)
    }

    fun refresh() = load(quiet = true)
    fun retry() = load()

    private val _details = MutableStateFlow<Map<String, ItemDetail>>(emptyMap())

    /** Full details of titles focused on the TV home (runtime, genres, age rating, cast, ratings), by item id. */
    val details: StateFlow<Map<String, ItemDetail>> = _details.asStateFlow()
    private val detailRequests = LinkedHashSet<String>()

    fun loadDetail(itemId: String) {
        if (itemId in _details.value || !detailRequests.add(itemId)) return
        viewModelScope.launch {
            runCatching { catalog.item(itemId) }.onSuccess { d ->
                // Keep the most recent ~80 (a long session of browsing shouldn't grow without bound).
                _details.update { (it + (itemId to d)).entries.toList().takeLast(80).associate { e -> e.key to e.value } }
            }
            detailRequests.remove(itemId)
        }
    }

    private fun load(quiet: Boolean = false) {
        job?.cancel()
        _state.update { if (quiet && it.rows.isNotEmpty()) it.copy(refreshing = true) else it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            try {
                val extras = if (isHome) async { extras() } else null
                val home = source()
                val x = extras?.await()
                _state.update { s ->
                    val open = x?.openRow
                    s.copy(
                        loading = false, refreshing = false, error = null, hero = home.hero,
                        rows = withMoods(home.rows, x?.moods?.isNotEmpty() == true, open),
                        moods = x?.moods.orEmpty(), openMood = open?.id?.removePrefix(RowIds.MOOD_PREFIX),
                        canRefreshPicks = x?.agent?.actions?.contains(AgentRequest.REFRESH_PICKS) == true,
                    )
                }
                if (x?.agent?.picks?.unfinished == true) followPicks()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loading = false, refreshing = false, error = if (it.rows.isEmpty()) e.apiError.userMessage else null) }
            }
        }
    }

    private class Extras(val moods: List<Mood>, val openRow: Row?, val agent: AgentResponse?)

    /** What Home can do without: an older server doesn't have it, and a slow answer mustn't hold up the rows. */
    private suspend fun extras(): Extras = coroutineScope {
        val moods = async { orNull { catalog.moods() } }
        val agent = async { orNull { catalog.agent() } }
        val open = _state.value.openMood?.let { id -> async { orNull { moodRow(id) } } }
        Extras(moods.await().orEmpty(), open?.await(), agent.await())
    }

    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        withTimeoutOrNull(EXTRAS_TIMEOUT_MS) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    private suspend fun moodRow(id: String): Row? =
        catalog.mood(id).let { m -> Row(RowIds.MOOD_PREFIX + m.id, m.name, items = m.items) }.takeIf { it.items.isNotEmpty() }

    private var moodJob: Job? = null

    /** Shows a mood's titles below the buttons; the open one again closes it. */
    fun toggleMood(id: String) {
        moodJob?.cancel()
        val open = if (_state.value.openMood == id) null else id
        _state.update { it.copy(openMood = open, rows = if (open == null) withMoods(it.rows, true, null) else it.rows) }
        if (open == null) return
        moodJob = viewModelScope.launch {
            try {
                val row = moodRow(id)
                _state.update {
                    it.copy(
                        rows = withMoods(it.rows, true, row), openMood = id.takeIf { row != null },
                        message = if (row == null) "You've seen all of these. There are new ones tomorrow." else it.message,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(openMood = null, rows = withMoods(it.rows, true, null), message = e.apiError.userMessage) }
            }
        }
    }

    private var picksJob: Job? = null

    /** "New picks": usually a set is ready and Home shows it at once; otherwise this waits for it. */
    fun newPicks() {
        if (_state.value.choosingPicks) return
        _state.update { it.copy(choosingPicks = true) }
        viewModelScope.launch {
            try {
                if (catalog.askAgent(AgentRequest.REFRESH_PICKS).done) picksArrived()
                else {
                    _state.update { it.copy(message = "Choosing new titles. This takes about a minute.") }
                    followPicks()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(choosingPicks = false, message = e.apiError.userMessage) }
            }
        }
    }

    private fun followPicks() {
        if (picksJob?.isActive == true) return
        _state.update { it.copy(choosingPicks = true) }
        picksJob = viewModelScope.launch {
            while (true) {
                delay(PICKS_POLL_MS)
                val agent = orNull { catalog.agent() } ?: continue // offline for a moment
                val r = agent.picks
                if (r?.unfinished == true) continue
                if (r?.done == true) picksArrived()
                else _state.update { it.copy(choosingPicks = false, message = r?.message ?: "That didn't work. Try again later.") }
                return@launch
            }
        }
    }

    private fun picksArrived() {
        _state.update { it.copy(choosingPicks = false, message = "New picks are here") }
        refresh()
    }

    private val AgentResponse.picks get() = requests.firstOrNull { it.action == AgentRequest.REFRESH_PICKS }

    private companion object {
        const val EXTRAS_TIMEOUT_MS = 4_000L
        const val PICKS_POLL_MS = 3_000L
    }

    /** Long-press on a Continue watching / Next up card: mark that episode or movie watched (Next up moves on). */
    fun markWatched(card: Card) = cardAction(card, wholeTitle = false) { catalog.setWatched(card.id, true) }

    /** "Stop watching": the movie or whole show leaves Continue watching, Next up and Coming soon until it's watched again. */
    fun stopWatching(card: Card) = cardAction(card, wholeTitle = true) { catalog.setDismissed(card.id, true) }

    fun messageShown() = _state.update { it.copy(message = null) }

    /** Takes the card off the personal rows at once; the change event then reloads Home with the server's view. */
    private fun cardAction(card: Card, wholeTitle: Boolean, block: suspend () -> Unit) {
        fun titleOf(id: String) = ItemIds.showIdOf(id) ?: id
        val gone: (Card) -> Boolean = if (wholeTitle) { c -> titleOf(c.id) == titleOf(card.id) } else { c -> c.id == card.id }
        val before = _state.value
        _state.update { s ->
            s.copy(rows = s.rows.map { r -> if (r.hasCardActions()) r.copy(items = r.items.filterNot(gone)) else r }.filter { it.items.isNotEmpty() || it.id == RowIds.MOODS })
        }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = before.copy(message = e.apiError.userMessage)
            }
        }
    }
}

// ------------------------------------------------------------------ Browse

@Immutable
data class BrowseUiState(
    val type: MediaType = MediaType.Movie,
    val sort: BrowseSort = BrowseSort.Popular,
    val genreId: Int? = null,
    /** Genres for [type]. */
    val genres: List<Genre> = emptyList(),
    /** Set when browsing a home row's "see all" path; filters are hidden then. */
    val fixedPath: String? = null,
    val title: String? = null,
    val list: PagedList<Card> = PagedList(),
)

/** `GET /v1/browse/{type}?sort&genre&page` or a row's `browse` path. */
class BrowseViewModel(
    private val catalog: CatalogRepository,
    initialType: MediaType = MediaType.Movie,
    path: String? = null,
    title: String? = null,
) : ViewModel() {
    private val loader = PagedLoader<Card>(viewModelScope) { it.id }
    private val filters = MutableStateFlow(BrowseUiState(type = initialType, fixedPath = path, title = title))

    val state: StateFlow<BrowseUiState> = combine(filters, loader.state) { f, l -> f.copy(list = l) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, filters.value)

    init {
        reload()
        if (path == null) loadGenres()
    }

    fun setType(type: MediaType) {
        if (type == filters.value.type) return
        filters.update { it.copy(type = type, genreId = null, genres = emptyList()) }
        loadGenres(); reload()
    }

    fun setSort(sort: BrowseSort) { filters.update { it.copy(sort = sort) }; reload() }
    fun setGenre(genreId: Int?) { filters.update { it.copy(genreId = genreId) }; reload() }
    fun loadMore() = loader.loadMore()
    fun retry() = loader.retry()

    private fun reload() {
        val f = filters.value
        if (f.fixedPath != null) loader.reset { page -> catalog.browsePath(f.fixedPath, page) }
        else loader.reset { page -> catalog.browse(f.type, f.sort, f.genreId, page) }
    }

    private fun loadGenres() {
        viewModelScope.launch {
            runCatching { catalog.genres() }.onSuccess { g ->
                filters.update { it.copy(genres = if (it.type == MediaType.Movie) g.movie else g.show) }
            }
        }
    }
}

// ------------------------------------------------------------------ Search

@Immutable
data class SearchUiState(
    val query: String = "",
    val results: PagedList<Card> = PagedList(),
    /** Recent searches (newest first), shown while the query is empty. */
    val recent: List<String> = emptyList(),
)

/**
 * Debounced (350 ms) `GET /v1/search`. Queries shorter than 2 characters clear the results. With [settings], keeps
 * recent searches: call [rememberQuery] when a result is opened.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(
    private val catalog: CatalogRepository,
    debounceMs: Long = 350,
    private val settings: SettingsStore? = null,
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val loader = PagedLoader<Card>(viewModelScope) { it.id }
    private val recent = settings?.settings?.map { it.recentSearches } ?: kotlinx.coroutines.flow.flowOf(emptyList())

    val state: StateFlow<SearchUiState> = combine(query, loader.state, recent) { q, r, rec -> SearchUiState(q, r, rec) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SearchUiState(recent = settings?.current?.recentSearches.orEmpty()))

    /** Record the current query (or [q]) as a recent search; queries under 2 characters are ignored. */
    fun rememberQuery(q: String = query.value) {
        val store = settings ?: return
        if (q.trim().length < 2) return
        viewModelScope.launch { store.update { it.copy(recentSearches = withRecentSearch(it.recentSearches, q)) } }
    }

    fun removeRecent(q: String) {
        val store = settings ?: return
        viewModelScope.launch { store.update { s -> s.copy(recentSearches = s.recentSearches.filterNot { it == q }) } }
    }

    fun clearRecent() {
        val store = settings ?: return
        viewModelScope.launch { store.update { it.copy(recentSearches = emptyList()) } }
    }

    init {
        query.map { it.trim() }.debounce(debounceMs).distinctUntilChanged().onEach { q ->
            if (q.length < 2) loader.clear() else loader.reset { page -> catalog.search(q, page) }
        }.launchIn(viewModelScope)
    }

    fun onQuery(q: String) { query.value = q }
    fun loadMore() = loader.loadMore()
    fun retry() = loader.retry()
}

// ------------------------------------------------------------------ Library

@Immutable
data class LibraryUiState(val type: MediaType? = null, val sort: LibrarySort = LibrarySort.Added, val list: PagedList<Card> = PagedList())

/** `GET /v1/library?kind&sort&page`. */
class LibraryViewModel(private val catalog: CatalogRepository, initialType: MediaType? = null) : ViewModel() {
    private val loader = PagedLoader<Card>(viewModelScope) { it.id }
    private val filters = MutableStateFlow(LibraryUiState(type = initialType))

    val state: StateFlow<LibraryUiState> = combine(filters, loader.state) { f, l -> f.copy(list = l) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, filters.value)

    init {
        reload()
    }

    fun setType(type: MediaType?) { filters.update { it.copy(type = type) }; reload() }
    fun setSort(sort: LibrarySort) { filters.update { it.copy(sort = sort) }; reload() }
    fun loadMore() = loader.loadMore()
    fun retry() = loader.retry()
    fun refresh() = reload()

    private fun reload() {
        val f = filters.value
        loader.reset { page -> catalog.library(f.type, f.sort, page) }
    }
}
