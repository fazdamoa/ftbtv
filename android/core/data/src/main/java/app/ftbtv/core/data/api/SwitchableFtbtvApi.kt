package app.ftbtv.core.data.api

import app.ftbtv.core.model.AdminUserPatch
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.LoginRequest
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.ProgressRequest
import app.ftbtv.core.model.RegisterRequest
import app.ftbtv.core.model.SourcesRequest
import app.ftbtv.core.model.SubtitleFetchRequest
import app.ftbtv.core.model.SubtitleSearchRequest

/** Routes each call to the fake (demo mode) or the real server, decided per call so toggling needs no restart. */
class SwitchableFtbtvApi(
    private val real: FtbtvApi,
    private val fake: FtbtvApi,
    private val useFake: () -> Boolean,
) : FtbtvApi {
    private val a: FtbtvApi get() = if (useFake()) fake else real

    override suspend fun register(body: RegisterRequest) = a.register(body)
    override suspend fun login(body: LoginRequest) = a.login(body)
    override suspend fun refresh(refreshToken: String) = a.refresh(refreshToken)
    override suspend fun logout() = a.logout()
    override suspend fun deviceStart(deviceName: String) = a.deviceStart(deviceName)
    override suspend fun devicePoll(deviceCode: String) = a.devicePoll(deviceCode)
    override suspend fun deviceApprove(userCode: String) = a.deviceApprove(userCode)
    override suspend fun me() = a.me()
    override suspend fun sessions() = a.sessions()
    override suspend fun revokeSession(sessionId: String) = a.revokeSession(sessionId)
    override suspend fun adminCreateInvite(expiresInDays: Int) = a.adminCreateInvite(expiresInDays)
    override suspend fun adminUsers() = a.adminUsers()
    override suspend fun adminPatchUser(id: Long, patch: AdminUserPatch) = a.adminPatchUser(id, patch)
    override suspend fun home() = a.home()
    override suspend fun myList() = a.myList()
    override suspend fun browse(type: MediaType, sort: BrowseSort, genre: Int?, page: Int) = a.browse(type, sort, genre, page)
    override suspend fun genres() = a.genres()
    override suspend fun search(query: String, page: Int) = a.search(query, page)
    override suspend fun library(type: MediaType?, sort: LibrarySort, page: Int) = a.library(type, sort, page)
    override suspend fun item(id: String) = a.item(id)
    override suspend fun person(id: String) = a.person(id)
    override suspend fun season(showId: String, number: Int) = a.season(showId, number)
    override suspend fun watchlist(page: Int) = a.watchlist(page)
    override suspend fun addToWatchlist(id: String) = a.addToWatchlist(id)
    override suspend fun removeFromWatchlist(id: String) = a.removeFromWatchlist(id)
    override suspend fun follow(showId: String) = a.follow(showId)
    override suspend fun unfollow(showId: String) = a.unfollow(showId)
    override suspend fun follows() = a.follows()
    override suspend fun browsePath(path: String, page: Int) = a.browsePath(path, page)
    override suspend fun moods() = a.moods()
    override suspend fun mood(id: String) = a.mood(id)
    override suspend fun agent() = a.agent()
    override suspend fun askAgent(action: String) = a.askAgent(action)
    override suspend fun lists() = a.lists()
    override suspend fun searchLists(query: String) = a.searchLists(query)
    override suspend fun addList(list: String) = a.addList(list)
    override suspend fun removeList(id: Long) = a.removeList(id)
    override suspend fun orderLists(ids: List<Long>) = a.orderLists(ids)
    override suspend fun play(body: PlayRequest) = a.play(body)
    override suspend fun prepare(body: PlayRequest) = a.prepare(body)
    override suspend fun sources(itemId: String, body: SourcesRequest) = a.sources(itemId, body)
    override suspend fun createRequest(itemId: String) = a.createRequest(itemId)
    override suspend fun requests() = a.requests()
    override suspend fun job(jobId: String) = a.job(jobId)
    override suspend fun progress(body: ProgressRequest) = a.progress(body)
    override suspend fun setWatched(id: String) = a.setWatched(id)
    override suspend fun clearWatched(id: String) = a.clearWatched(id)
    override suspend fun dismiss(id: String) = a.dismiss(id)
    override suspend fun undismiss(id: String) = a.undismiss(id)
    override suspend fun subtitleStatus() = a.subtitleStatus()
    override suspend fun searchSubtitles(body: SubtitleSearchRequest) = a.searchSubtitles(body)
    override suspend fun fetchSubtitle(body: SubtitleFetchRequest) = a.fetchSubtitle(body)
    override suspend fun health() = a.health()
    override suspend fun appUpdate(versionCode: Int) = a.appUpdate(versionCode)
}
