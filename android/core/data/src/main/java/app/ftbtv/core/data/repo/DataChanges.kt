package app.ftbtv.core.data.repo

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Something the user changed; screens showing that data (home rows, detail) refresh when they see one. */
sealed interface DataChange {
    data class Watchlist(val itemId: String, val onWatchlist: Boolean) : DataChange
    data class Follow(val showId: String, val followed: Boolean) : DataChange
    data class Watched(val itemId: String, val watched: Boolean) : DataChange
    data class Dismissed(val itemId: String, val dismissed: Boolean) : DataChange
    data class ProgressSaved(val itemId: String) : DataChange
    /** A list from MDBList was added, removed or moved: Home's rows change. */
    data object Lists : DataChange
    data class RequestCreated(val itemId: String) : DataChange
}

class DataChanges {
    private val flow = MutableSharedFlow<DataChange>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<DataChange> = flow.asSharedFlow()
    fun emit(change: DataChange) {
        flow.tryEmit(change)
    }
}
