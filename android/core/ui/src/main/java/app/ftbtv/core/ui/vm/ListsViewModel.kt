package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.model.MdbList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

@Immutable
data class ListsUiState(
    val loading: Boolean = true,
    /** The server has an MDBList key. Without one there's nothing to search or add. */
    val available: Boolean = true,
    val max: Int = 10,
    /** On Home, in this order. */
    val mine: List<MdbList> = emptyList(),
    val error: String? = null,
    val query: String = "",
    /** Search results, or popular lists while [query] is empty. */
    val found: List<MdbList> = emptyList(),
    val searching: Boolean = false,
    val searchError: String? = null,
    /** Lists being added or removed; [LINK] for a pasted address. */
    val busy: Set<Long> = emptySet(),
    /** One-shot message; call [ListsViewModel.messageShown]. */
    val message: String? = null,
) {
    /** [query] is a list's address or id: offer to add it instead of searching for it. */
    val isLink: Boolean get() = ListsViewModel.isLink(query)
    val full: Boolean get() = mine.size >= max

    companion object {
        const val LINK = -1L
    }
}

/** "Movies · 250 titles · by sam" */
fun MdbList.summary(): String = listOfNotNull(
    when (mediaType) { "movie" -> "Movies"; "show" -> "Shows"; else -> "Movies and shows" },
    if (items == 1) "1 title" else String.format(Locale.US, "%,d titles", items),
    owner?.let { "by $it" },
).joinToString("  ·  ")

/** Settings → Lists: public MDBList lists as rows on Home. */
class ListsViewModel(private val catalog: CatalogRepository, private val debounceMs: Long = 500) : ViewModel() {
    private val _state = MutableStateFlow(ListsUiState())
    val state: StateFlow<ListsUiState> = _state.asStateFlow()
    private var search: Job? = null
    private val ordering = Mutex()
    private var savedOrder: List<Long> = emptyList()

    init {
        load()
    }

    fun retry() = load()

    private fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            attempt({ m -> _state.update { it.copy(loading = false, error = m) } }) {
                val r = catalog.lists()
                savedOrder = r.lists.map { it.id }
                _state.update { it.copy(loading = false, available = r.available, max = r.max, mine = r.lists) }
                if (r.available) find(0)
            }
        }
    }

    fun onQuery(q: String) {
        if (q == _state.value.query) return
        _state.update { it.copy(query = q, searchError = null) }
        find(debounceMs)
    }

    fun retrySearch() = find(0)

    private fun find(wait: Long) {
        search?.cancel()
        val q = _state.value.query.trim()
        if (isLink(q)) {
            _state.update { it.copy(searching = false, found = emptyList()) }
            return
        }
        if (q.length == 1) return // keep what's shown until there's something to search for
        _state.update { it.copy(searching = true, searchError = null) }
        search = viewModelScope.launch {
            delay(wait)
            attempt({ m -> _state.update { it.copy(searching = false, found = emptyList(), searchError = m) } }) {
                val found = catalog.searchLists(q)
                _state.update { it.copy(searching = false, found = found) }
            }
        }
    }

    fun add(list: MdbList) = add(list.id, list.id.toString())

    /** Add the address in the search field. */
    fun addLink() = add(ListsUiState.LINK, _state.value.query.trim())

    private fun add(key: Long, ref: String) {
        if (key in _state.value.busy) return
        working(key) {
            val added = catalog.addList(ref)
            _state.update { s ->
                val known = s.mine.any { it.id == added.id }
                s.copy(
                    mine = if (known) s.mine else s.mine + added,
                    found = s.found.map { if (it.id == added.id) it.copy(added = true) else it },
                    message = if (known) "${added.name} is already on your Home" else "${added.name} is on your Home",
                )
            }
            savedOrder = savedOrder - added.id + added.id
            if (key == ListsUiState.LINK) onQuery("")
        }
    }

    fun remove(list: MdbList) {
        if (list.id in _state.value.busy) return
        working(list.id) {
            catalog.removeList(list.id)
            savedOrder = savedOrder - list.id
            _state.update { s ->
                s.copy(mine = s.mine.filterNot { it.id == list.id }, found = s.found.map { if (it.id == list.id) it.copy(added = false) else it })
            }
        }
    }

    /** [by] -1 = up, +1 = down. Shown at once, saved behind it. */
    fun move(list: MdbList, by: Int) {
        val mine = _state.value.mine
        val from = mine.indexOfFirst { it.id == list.id }
        val to = from + by
        if (from < 0 || to !in mine.indices) return
        _state.update { it.copy(mine = mine.toMutableList().apply { add(to, removeAt(from)) }) }
        viewModelScope.launch {
            ordering.withLock { // one at a time; the last one sends the final order
                val ids = _state.value.mine.map { it.id }
                if (ids == savedOrder) return@withLock
                attempt({ m -> _state.update { it.copy(message = m) } }) {
                    catalog.orderLists(ids)
                    savedOrder = ids
                }
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun working(key: Long, block: suspend () -> Unit) {
        _state.update { it.copy(busy = it.busy + key) }
        viewModelScope.launch {
            attempt({ m -> _state.update { it.copy(message = m) } }, block)
            _state.update { it.copy(busy = it.busy - key) }
        }
    }

    private suspend fun attempt(onError: (String) -> Unit, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onError(e.apiError.userMessage)
        }
    }

    companion object {
        private val ID = Regex("[1-9][0-9]{3,9}")

        /** An address, or a number of 4 digits or more, unless it reads as a year ("1999" is something to search for). */
        fun isLink(text: String): Boolean {
            val t = text.trim()
            return t.contains("mdblist.com/", ignoreCase = true) || (ID.matches(t) && !(t.length == 4 && t.toInt() in 1900..2099))
        }
    }
}
