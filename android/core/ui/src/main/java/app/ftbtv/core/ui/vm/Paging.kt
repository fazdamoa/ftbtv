package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.model.Paged
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Immutable state of an endless paged list (`{items, page, totalPages}` endpoints). */
@Immutable
data class PagedList<T>(
    val items: List<T> = emptyList(),
    val page: Int = 0,
    val totalPages: Int = 1,
    /** First page loading (show a full-screen spinner/skeleton). */
    val loading: Boolean = false,
    /** Next page loading (show a footer spinner). */
    val loadingMore: Boolean = false,
    val error: String? = null,
) {
    val endReached: Boolean get() = page >= totalPages
    val isEmpty: Boolean get() = items.isEmpty() && !loading && error == null
}

/**
 * Drives a [PagedList] for one query. Call [reset] when the query changes and [loadMore] when the user nears the end
 * (e.g. last 5 items visible). Duplicate ids across pages are dropped.
 */
class PagedLoader<T>(
    private val scope: CoroutineScope,
    private val idOf: (T) -> String,
) {
    private val _state = MutableStateFlow(PagedList<T>())
    val state: StateFlow<PagedList<T>> = _state.asStateFlow()
    private var job: Job? = null
    private var fetch: (suspend (page: Int) -> Paged<T>)? = null

    fun reset(fetch: suspend (page: Int) -> Paged<T>) {
        this.fetch = fetch
        job?.cancel()
        _state.value = PagedList(loading = true)
        load(1)
    }

    fun loadMore() {
        val s = _state.value
        if (fetch == null || s.loading || s.loadingMore || s.endReached || s.error != null) return
        _state.update { it.copy(loadingMore = true) }
        load(s.page + 1)
    }

    fun retry() {
        val s = _state.value
        _state.update { it.copy(error = null, loading = s.items.isEmpty(), loadingMore = s.items.isNotEmpty()) }
        load(s.page + 1)
    }

    fun clear() {
        job?.cancel()
        fetch = null
        _state.value = PagedList()
    }

    private fun load(page: Int) {
        val f = fetch ?: return
        job = scope.launch {
            try {
                val result = f(page)
                _state.update { s ->
                    val seen = s.items.mapTo(HashSet()) { idOf(it) }
                    val merged = if (page == 1) result.items else s.items + result.items.filter { idOf(it) !in seen }
                    PagedList(merged, result.page, result.totalPages)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loading = false, loadingMore = false, error = e.apiError.userMessage) }
            }
        }
    }
}
