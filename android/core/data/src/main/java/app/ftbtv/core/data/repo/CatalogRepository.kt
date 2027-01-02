package app.ftbtv.core.data.repo

import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.GenresResponse
import app.ftbtv.core.model.HomeResponse
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.PersonDetail
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.ListsResponse
import app.ftbtv.core.model.AgentRequest
import app.ftbtv.core.model.AgentResponse
import app.ftbtv.core.model.Mood
import app.ftbtv.core.model.MoodResponse
import app.ftbtv.core.model.MdbList
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.Paged
import app.ftbtv.core.model.SeasonResponse
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CatalogRepository(
    private val api: FtbtvApi,
    private val changes: DataChanges,
) {
    private val genresLock = Mutex()
    @Volatile private var genresCache: GenresResponse? = null

    suspend fun home(): HomeResponse = api.home()
    suspend fun myList(): HomeResponse = api.myList()
    suspend fun browse(type: MediaType, sort: BrowseSort, genre: Int?, page: Int): Paged<Card> = api.browse(type, sort, genre, page)
    suspend fun browsePath(path: String, page: Int): Paged<Card> = api.browsePath(path, page)
    suspend fun search(query: String, page: Int): Paged<Card> = api.search(query, page)
    suspend fun library(type: MediaType?, sort: LibrarySort, page: Int): Paged<Card> = api.library(type, sort, page)
    suspend fun item(id: String): ItemDetail = api.item(id)
    suspend fun person(id: String): PersonDetail = api.person(id)
    suspend fun season(showId: String, number: Int): SeasonResponse = api.season(showId, number)
    suspend fun watchlist(page: Int): Paged<Card> = api.watchlist(page)
    suspend fun follows(): List<Card> = api.follows()

    suspend fun moods(): List<Mood> = api.moods().moods
    suspend fun mood(id: String): MoodResponse = api.mood(id)
    suspend fun agent(): AgentResponse = api.agent()
    suspend fun askAgent(action: String): AgentRequest = api.askAgent(action)

    suspend fun lists(): ListsResponse = api.lists()
    suspend fun searchLists(query: String): List<MdbList> = api.searchLists(query).items
    suspend fun addList(list: String): MdbList = api.addList(list).also { changes.emit(DataChange.Lists) }
    suspend fun removeList(id: Long) {
        api.removeList(id)
        changes.emit(DataChange.Lists)
    }
    suspend fun orderLists(ids: List<Long>) {
        api.orderLists(ids)
        changes.emit(DataChange.Lists)
    }

    /** Cached for the process lifetime (genres don't change). */
    suspend fun genres(): GenresResponse = genresCache ?: genresLock.withLock {
        genresCache ?: api.genres().also { genresCache = it }
    }

    fun clearCaches() {
        genresCache = null
    }

    suspend fun setOnWatchlist(id: String, on: Boolean) {
        if (on) api.addToWatchlist(id) else api.removeFromWatchlist(id)
        changes.emit(DataChange.Watchlist(id, on))
    }

    suspend fun setFollowed(showId: String, followed: Boolean) {
        if (followed) api.follow(showId) else api.unfollow(showId)
        changes.emit(DataChange.Follow(showId, followed))
    }

    /** Show/season ids apply to all aired episodes (server side). */
    suspend fun setWatched(id: String, watched: Boolean) {
        if (watched) api.setWatched(id) else api.clearWatched(id)
        changes.emit(DataChange.Watched(id, watched))
    }

    /** "Stop watching" a movie or show (episode ids mean the show): off Continue watching / Next up until watched again. */
    suspend fun setDismissed(id: String, dismissed: Boolean) {
        if (dismissed) api.dismiss(id) else api.undismiss(id)
        changes.emit(DataChange.Dismissed(id, dismissed))
    }
}
