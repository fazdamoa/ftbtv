package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.data.repo.DataChange
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Episode
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.model.Progress
import app.ftbtv.core.model.SeasonDetail
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.components.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the primary button does. Navigate to `Route.Player(itemId, startPositionMs = …)`. */
@Immutable
data class PlayAction(
    /** "Play", "Resume", "Play S1 · E4", "Resume S1 · E3". */
    val label: String,
    val itemId: String,
    /** Resume position, null = let the server decide (it returns resumePositionMs). */
    val progressPercent: Float? = null,
    /** e.g. "48m left". */
    val remaining: String? = null,
    /** Offer "Start over" next to Resume. */
    val canStartOver: Boolean = false,
)

@Immutable
data class SeasonUi(
    val loading: Boolean = true,
    val season: SeasonDetail? = null,
    val episodes: List<Episode> = emptyList(),
    val error: String? = null,
)

@Immutable
data class DetailUiState(
    val loading: Boolean = true,
    val item: ItemDetail? = null,
    val error: String? = null,
    val playAction: PlayAction? = null,
    /** Shows: selected season number (defaults to the next-up episode's season). */
    val selectedSeason: Int? = null,
    val seasons: Map<Int, SeasonUi> = emptyMap(),
    /** Latest request job started from this screen. */
    val requestJob: Job? = null,
    /** One-shot message (snackbar/toast); call [DetailViewModel.messageShown]. */
    val message: String? = null,
) {
    /** An episode that hasn't aired: "Airs Saturday" (shown instead of Play, Versions and Request). */
    val airs: String? get() = item?.let { DetailViewModel.airsLabel(it) }

    val currentSeason: SeasonUi? get() = selectedSeason?.let { seasons[it] }
}

/**
 * Movie, show or episode detail (`GET /v1/items/{id}`, seasons via `GET /v1/items/{showId}/seasons/{n}`) with
 * watchlist / follow / watched toggles (optimistic) and "Request".
 */
class DetailViewModel(
    private val itemId: String,
    private val catalog: CatalogRepository,
    private val playback: PlaybackRepository,
    changes: DataChanges,
    /** Shows: select this season first (opened on an episode) instead of the next-up episode's. */
    private val initialSeason: Int? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(DetailUiState())
    val state: StateFlow<DetailUiState> = _state.asStateFlow()

    init {
        load()
        changes.events.onEach { c ->
            // Refresh after playback finishes/pauses (progress) or watched changes from other screens.
            if (c is DataChange.ProgressSaved || c is DataChange.Watched) load(quiet = true)
        }.launchIn(viewModelScope)
    }

    fun retry() = load()

    private fun load(quiet: Boolean = false) {
        if (!quiet) _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val item = catalog.item(itemId)
                val season = _state.value.selectedSeason ?: initialSeason?.takeIf { item.kind == ItemKind.Show } ?: defaultSeason(item)
                _state.update { it.copy(loading = false, item = item, playAction = playActionFor(item), selectedSeason = season) }
                if (season != null) loadSeason(season, force = quiet)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (!quiet) _state.update { it.copy(loading = false, error = e.apiError.userMessage) }
            }
        }
    }

    fun selectSeason(number: Int) {
        _state.update { it.copy(selectedSeason = number) }
        loadSeason(number)
    }

    private fun loadSeason(number: Int, force: Boolean = false) {
        val showId = showId() ?: return
        if (!force && _state.value.seasons[number]?.let { it.season != null } == true) return
        _state.update { it.copy(seasons = it.seasons + (number to (it.seasons[number]?.copy(loading = true) ?: SeasonUi()))) }
        viewModelScope.launch {
            val ui = try {
                val r = catalog.season(showId, number)
                SeasonUi(false, r.season, r.episodes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                SeasonUi(false, error = e.apiError.userMessage)
            }
            _state.update { it.copy(seasons = it.seasons + (number to ui)) }
        }
    }

    fun toggleWatchlist() {
        val item = _state.value.item ?: return
        val target = !item.onWatchlist
        mutate(
            optimistic = { it.copy(item = it.item?.copy(onWatchlist = target)) },
            rollback = { it.copy(item = it.item?.copy(onWatchlist = !target)) },
            message = if (target) "Added to watchlist" else "Removed from watchlist",
        ) { catalog.setOnWatchlist(item.id, target) }
    }

    fun toggleFollow() {
        val item = _state.value.item ?: return
        if (item.kind != ItemKind.Show) return
        val target = item.followed != true
        mutate(
            optimistic = { it.copy(item = it.item?.copy(followed = target)) },
            rollback = { it.copy(item = it.item?.copy(followed = !target)) },
            message = if (target) "Following: new episodes will be fetched automatically" else "Unfollowed",
        ) { catalog.setFollowed(item.id, target) }
    }

    /** Mark the item (movie/show/episode) itself watched or unwatched. A show counts as watched once all its aired episodes are. */
    fun toggleWatched() {
        val item = _state.value.item ?: return
        val watched = item.progress?.watched == true
        setWatched(item.id, !watched)
    }

    /** [id] can be the item, a season (`s1399:2`) or an episode. Reloads afterwards for accurate counts. */
    fun setWatched(id: String, watched: Boolean) {
        val before = _state.value
        mutate(
            optimistic = { s ->
                // The page's own title too: the button must flip at once, or a second press repeats the first.
                val item = s.item?.let { i ->
                    i.copy(
                        progress = if (i.id == id) watchedProgress(i.progress, watched) else i.progress.takeUnless { !watched && affects(i.id, id) },
                        seasons = i.seasons?.map { n -> if (!watched && (i.id == id || n.id == id)) n.copy(watchedCount = 0) else n },
                    )
                }
                s.copy(
                    item = item,
                    playAction = if (item != null && item.kind != ItemKind.Show) playActionFor(item) else s.playAction,
                    seasons = s.seasons.mapValues { (_, ui) ->
                        ui.copy(episodes = ui.episodes.map { e -> if (affects(id, e.id) && (e.aired || !watched)) e.copy(progress = watchedProgress(e.progress, watched)) else e })
                    },
                )
            },
            rollback = { it.copy(item = before.item, playAction = before.playAction, seasons = before.seasons) },
            message = null,
        ) {
            catalog.setWatched(id, watched)
            load(quiet = true)
        }
    }

    /** "Request" (uncached / no_source): download the best playable release in the background. */
    fun request() {
        viewModelScope.launch {
            try {
                val job = playback.createRequest(itemId)
                _state.update { it.copy(requestJob = job, message = "Requested. It'll appear in your library when ready.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(message = e.apiError.userMessage) }
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun mutate(
        optimistic: (DetailUiState) -> DetailUiState,
        rollback: (DetailUiState) -> DetailUiState,
        message: String?,
        block: suspend () -> Unit,
    ) {
        _state.update(optimistic)
        viewModelScope.launch {
            try {
                block()
                if (message != null) _state.update { it.copy(message = message) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { rollback(it).copy(message = e.apiError.userMessage) }
            }
        }
    }

    private fun showId(): String? = _state.value.item?.let { if (it.kind == ItemKind.Show) it.id else null }

    companion object {
        fun defaultSeason(item: ItemDetail): Int? {
            if (item.kind != ItemKind.Show) return null
            item.nextUp?.let { ItemIds.seasonEpisodeOf(it.id)?.first }?.let { return it }
            return item.seasons?.firstOrNull { it.number > 0 }?.number ?: item.seasons?.firstOrNull()?.number
        }

        /** "Airs tomorrow" / "Airs Saturday" / "Airs Sat 10 Jan" for an episode whose air date is in the future. */
        fun airsLabel(item: ItemDetail, today: java.time.LocalDate = java.time.LocalDate.now()): String? {
            if (item.kind != ItemKind.Episode) return null
            val date = item.releaseDate?.takeIf { it.length >= 10 && it.take(10) > today.toString() } ?: return null
            val day = Format.airDay(date, today) ?: return null
            return "Airs " + if (day == "Today" || day == "Tomorrow") day.lowercase() else day
        }

        fun playActionFor(item: ItemDetail): PlayAction? = when (item.kind) {
            ItemKind.Show -> item.nextUp?.let { actionFor(it, prefix = ItemIds.seasonEpisodeOf(it.id)?.let { (s, e) -> Format.episodeCode(s, e) }) }
            ItemKind.Movie -> actionFor(item.toCard(), prefix = null)
            ItemKind.Episode -> if (airsLabel(item) != null) null else actionFor(item.toCard(), prefix = null)
            ItemKind.Unknown -> null
        }

        private fun actionFor(card: Card, prefix: String?): PlayAction {
            val p = card.progress
            val resumable = p != null && !p.watched && p.positionMs > 0
            val verb = if (resumable) "Resume" else "Play"
            return PlayAction(
                label = listOfNotNull(verb, prefix).joinToString(" "),
                itemId = card.id,
                progressPercent = p?.takeIf { resumable }?.percent,
                remaining = p?.takeIf { resumable }?.let { Format.remaining(it.positionMs, it.durationMs) },
                canStartOver = resumable,
            )
        }

        internal fun affects(id: String, episodeId: String): Boolean =
            id == episodeId || episodeId.startsWith("$id:")

        private fun watchedProgress(p: Progress?, watched: Boolean): Progress? =
            if (watched) Progress(p?.durationMs ?: 0, p?.durationMs ?: 0, true, 100f, p?.updatedAt) else null
    }
}

// ------------------------------------------------------------------ Sources ("Versions")

@Immutable
data class SourcesUiState(val loading: Boolean = true, val sources: List<SourceInfo> = emptyList(), val error: String? = null)

/**
 * "Versions" sheet: `POST /v1/items/{id}/sources` (can take a few seconds). Picking one → navigate to
 * `Route.Player(itemId, sourceId = source.sourceId)`.
 */
class SourcesViewModel(
    private val itemId: String,
    private val playback: PlaybackRepository,
    private val deviceProfile: suspend () -> DeviceProfile,
    private val purpose: PlayPurpose = PlayPurpose.Local,
) : ViewModel() {
    private val _state = MutableStateFlow(SourcesUiState())
    val state: StateFlow<SourcesUiState> = _state.asStateFlow()

    init { load() }

    fun retry() = load()

    private fun load() {
        _state.value = SourcesUiState(loading = true)
        viewModelScope.launch {
            try {
                val list = playback.sources(itemId, deviceProfile(), purpose)
                _state.value = SourcesUiState(false, list.sortedWith(compareByDescending<SourceInfo> { it.playable }.thenByDescending { it.rank }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = SourcesUiState(false, error = e.apiError.userMessage)
            }
        }
    }
}
