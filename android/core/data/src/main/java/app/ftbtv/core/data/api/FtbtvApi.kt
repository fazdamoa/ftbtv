package app.ftbtv.core.data.api

import app.ftbtv.core.model.AdminUser
import app.ftbtv.core.model.AdminUserPatch
import app.ftbtv.core.model.AppUpdateResponse
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.DeviceStartResponse
import app.ftbtv.core.model.GenresResponse
import app.ftbtv.core.model.Health
import app.ftbtv.core.model.HomeResponse
import app.ftbtv.core.model.InviteResponse
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.PersonDetail
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.LoginRequest
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.Paged
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.ProgressRequest
import app.ftbtv.core.model.RegisterRequest
import app.ftbtv.core.model.SeasonResponse
import app.ftbtv.core.model.Session
import app.ftbtv.core.model.SourcesRequest
import app.ftbtv.core.model.SourcesResponse
import app.ftbtv.core.model.SubtitleFetchRequest
import app.ftbtv.core.model.SubtitleFile
import app.ftbtv.core.model.ListSearchResponse
import app.ftbtv.core.model.ListsResponse
import app.ftbtv.core.model.AgentRequest
import app.ftbtv.core.model.AgentResponse
import app.ftbtv.core.model.MoodResponse
import app.ftbtv.core.model.MoodsResponse
import app.ftbtv.core.model.MdbList
import app.ftbtv.core.model.SubtitleSearchRequest
import app.ftbtv.core.model.SubtitleSearchResponse
import app.ftbtv.core.model.SubtitleStatus
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User

/**
 * Every endpoint in docs/api.md. All functions throw [ApiException] on failure.
 * Implementations: [RetrofitFtbtvApi] (real server) and `FakeFtbtvApi` (demo mode / tests).
 */
interface FtbtvApi {
    // ---- Auth ----
    suspend fun register(body: RegisterRequest): Tokens
    suspend fun login(body: LoginRequest): Tokens
    suspend fun refresh(refreshToken: String): Tokens
    suspend fun logout()
    suspend fun deviceStart(deviceName: String): DeviceStartResponse

    /** Returns tokens once approved; throws [ApiException] with `authorization_pending`/`slow_down`/`expired_token`/`access_denied`. */
    suspend fun devicePoll(deviceCode: String): Tokens
    suspend fun deviceApprove(userCode: String)
    suspend fun me(): User
    suspend fun sessions(): List<Session>
    suspend fun revokeSession(sessionId: String)
    suspend fun adminCreateInvite(expiresInDays: Int = 7): InviteResponse
    suspend fun adminUsers(): List<AdminUser>
    suspend fun adminPatchUser(id: Long, patch: AdminUserPatch): User

    // ---- Catalog ----
    suspend fun home(): HomeResponse
    /** `GET /v1/mylist`: Continue watching, Watchlist, Shows you follow, Recently watched (rows only, no hero). */
    suspend fun myList(): HomeResponse
    suspend fun browse(type: MediaType, sort: BrowseSort = BrowseSort.Popular, genre: Int? = null, page: Int = 1): Paged<Card>
    suspend fun genres(): GenresResponse
    suspend fun search(query: String, page: Int = 1): Paged<Card>
    suspend fun library(type: MediaType? = null, sort: LibrarySort = LibrarySort.Added, page: Int = 1): Paged<Card>
    suspend fun item(id: String): ItemDetail
    suspend fun person(id: String): PersonDetail
    suspend fun season(showId: String, number: Int): SeasonResponse
    suspend fun watchlist(page: Int = 1): Paged<Card>
    suspend fun addToWatchlist(id: String)
    suspend fun removeFromWatchlist(id: String)
    suspend fun follow(showId: String)
    suspend fun unfollow(showId: String)
    suspend fun follows(): List<Card>

    /** Fetches a home-row "see all" path (e.g. `/v1/browse/movie?sort=trending`) as a paged card list. */
    suspend fun browsePath(path: String, page: Int = 1): Paged<Card>

    // ---- Moods and the agent ----
    suspend fun moods(): MoodsResponse
    suspend fun mood(id: String): MoodResponse
    suspend fun agent(): AgentResponse
    /** Already `done` when what was asked for was ready. */
    suspend fun askAgent(action: String): AgentRequest

    // ---- Lists (MDBList) ----
    suspend fun lists(): ListsResponse
    /** Popular lists for an empty [query]. */
    suspend fun searchLists(query: String): ListSearchResponse
    suspend fun addList(list: String): MdbList
    suspend fun removeList(id: Long)
    suspend fun orderLists(ids: List<Long>)

    // ---- Playback ----
    suspend fun play(body: PlayRequest): PlayResult
    /** `POST /v1/prepare`: warm up an item (source + CDN link) so a later [play] answers at once. Best effort. */
    suspend fun prepare(body: PlayRequest) {}
    suspend fun sources(itemId: String, body: SourcesRequest): SourcesResponse
    suspend fun createRequest(itemId: String): Job
    suspend fun requests(): List<Job>
    suspend fun job(jobId: String): Job
    suspend fun progress(body: ProgressRequest)
    suspend fun setWatched(id: String)
    suspend fun clearWatched(id: String)
    /** "Stop watching": off Continue watching / Next up until watched again (an episode id means its show). */
    suspend fun dismiss(id: String)
    suspend fun undismiss(id: String)

    // ---- Subtitles (OpenSubtitles) ----
    suspend fun subtitleStatus(): SubtitleStatus
    /** Throws `subtitles_unavailable` (503) when OpenSubtitles isn't configured. */
    suspend fun searchSubtitles(body: SubtitleSearchRequest): SubtitleSearchResponse
    /** Counts against the daily quota once (then cached server-side). The returned `url` is `/sub/{token}`, loaded by the player. */
    suspend fun fetchSubtitle(body: SubtitleFetchRequest): SubtitleFile

    // ---- App & misc ----
    suspend fun health(): Health
    suspend fun appUpdate(versionCode: Int): AppUpdateResponse
}
