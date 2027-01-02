package app.ftbtv.core.data.api

import app.ftbtv.core.data.net.BaseUrlInterceptor
import app.ftbtv.core.model.AdminUser
import app.ftbtv.core.model.AdminUserPatch
import app.ftbtv.core.model.AppUpdateResponse
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.CreateRequestBody
import app.ftbtv.core.model.DeviceApproveRequest
import app.ftbtv.core.model.DevicePollRequest
import app.ftbtv.core.model.DeviceStartRequest
import app.ftbtv.core.model.DeviceStartResponse
import app.ftbtv.core.model.FtJson
import app.ftbtv.core.model.GenresResponse
import app.ftbtv.core.model.Health
import app.ftbtv.core.model.HomeResponse
import app.ftbtv.core.model.InviteRequest
import app.ftbtv.core.model.InviteResponse
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.PersonDetail
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.LoginRequest
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.Paged
import app.ftbtv.core.model.PlayPending
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.ProgressRequest
import app.ftbtv.core.model.RefreshRequest
import app.ftbtv.core.model.RegisterRequest
import app.ftbtv.core.model.SeasonResponse
import app.ftbtv.core.model.Session
import app.ftbtv.core.model.SourcesRequest
import app.ftbtv.core.model.SourcesResponse
import app.ftbtv.core.model.SubtitleFetchRequest
import app.ftbtv.core.model.SubtitleFile
import app.ftbtv.core.model.AddListRequest
import app.ftbtv.core.model.ListOrderRequest
import app.ftbtv.core.model.ListSearchResponse
import app.ftbtv.core.model.ListsResponse
import app.ftbtv.core.model.AgentRequest
import app.ftbtv.core.model.AgentResponse
import app.ftbtv.core.model.AskAgentRequest
import app.ftbtv.core.model.MoodResponse
import app.ftbtv.core.model.MoodsResponse
import app.ftbtv.core.model.MdbList
import app.ftbtv.core.model.SubtitleSearchRequest
import app.ftbtv.core.model.SubtitleSearchResponse
import app.ftbtv.core.model.SubtitleStatus
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User
import kotlinx.serialization.SerializationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url

/** Retrofit description of docs/api.md. Paths are relative; [BaseUrlInterceptor] points them at the configured server. */
internal interface FtbtvService {
    @POST("v1/auth/register") suspend fun register(@Body body: RegisterRequest): Tokens
    @POST("v1/auth/login") suspend fun login(@Body body: LoginRequest): Tokens
    @POST("v1/auth/refresh") suspend fun refresh(@Body body: RefreshRequest): Tokens
    @POST("v1/auth/logout") suspend fun logout(): Response<Unit>
    @POST("v1/auth/device/start") suspend fun deviceStart(@Body body: DeviceStartRequest): DeviceStartResponse
    @POST("v1/auth/device/poll") suspend fun devicePoll(@Body body: DevicePollRequest): Tokens
    @POST("v1/auth/device/approve") suspend fun deviceApprove(@Body body: DeviceApproveRequest): Response<Unit>
    @GET("v1/me") suspend fun me(): User
    @GET("v1/me/sessions") suspend fun sessions(): List<Session>
    @DELETE("v1/me/sessions/{id}") suspend fun revokeSession(@Path("id") id: String): Response<Unit>
    @POST("v1/admin/invites") suspend fun createInvite(@Body body: InviteRequest): InviteResponse
    @GET("v1/admin/users") suspend fun adminUsers(): List<AdminUser>
    @PATCH("v1/admin/users/{id}") suspend fun adminPatchUser(@Path("id") id: Long, @Body body: AdminUserPatch): User

    @GET("v1/home") suspend fun home(): HomeResponse
    @GET("v1/mylist") suspend fun myList(): HomeResponse
    @GET("v1/browse/{kind}") suspend fun browse(
        @Path("kind") kind: String,
        @Query("sort") sort: String,
        @Query("genre") genre: Int?,
        @Query("page") page: Int,
    ): Paged<Card>
    @GET("v1/genres") suspend fun genres(): GenresResponse
    @GET("v1/search") suspend fun search(@Query("q") q: String, @Query("page") page: Int): Paged<Card>
    @GET("v1/library") suspend fun library(@Query("kind") kind: String?, @Query("sort") sort: String, @Query("page") page: Int): Paged<Card>
    @GET("v1/items/{id}") suspend fun item(@Path("id") id: String): ItemDetail
    @GET("v1/people/{id}") suspend fun person(@Path("id") id: String): PersonDetail
    @GET("v1/items/{showId}/seasons/{n}") suspend fun season(@Path("showId") showId: String, @Path("n") n: Int): SeasonResponse
    @GET("v1/watchlist") suspend fun watchlist(@Query("page") page: Int): Paged<Card>
    @PUT("v1/watchlist/{id}") suspend fun addToWatchlist(@Path("id") id: String): Response<Unit>
    @DELETE("v1/watchlist/{id}") suspend fun removeFromWatchlist(@Path("id") id: String): Response<Unit>
    @PUT("v1/follows/{id}") suspend fun follow(@Path("id") id: String): Response<Unit>
    @DELETE("v1/follows/{id}") suspend fun unfollow(@Path("id") id: String): Response<Unit>
    @GET("v1/follows") suspend fun follows(): List<Card>
    @GET suspend fun pagedCards(@Url url: String, @Query("page") page: Int): Paged<Card>

    @GET("v1/moods") suspend fun moods(): MoodsResponse
    @GET("v1/moods/{id}") suspend fun mood(@Path("id") id: String): MoodResponse
    @GET("v1/agent") suspend fun agent(): AgentResponse
    @POST("v1/agent/requests") suspend fun askAgent(@Body body: AskAgentRequest): AgentRequest

    @GET("v1/lists") suspend fun lists(): ListsResponse
    @GET("v1/lists/search") suspend fun searchLists(@Query("q") q: String): ListSearchResponse
    @POST("v1/lists") suspend fun addList(@Body body: AddListRequest): MdbList
    @DELETE("v1/lists/{id}") suspend fun removeList(@Path("id") id: Long): Response<Unit>
    @PUT("v1/lists/order") suspend fun orderLists(@Body body: ListOrderRequest): Response<Unit>

    @POST("v1/play") suspend fun play(@Body body: PlayRequest): Response<ResponseBody>
    @POST("v1/prepare") suspend fun prepare(@Body body: PlayRequest): Response<Unit>
    @POST("v1/items/{id}/sources") suspend fun sources(@Path("id") id: String, @Body body: SourcesRequest): SourcesResponse
    @POST("v1/requests") suspend fun createRequest(@Body body: CreateRequestBody): Job
    @GET("v1/requests") suspend fun requests(): List<Job>
    @GET("v1/jobs/{id}") suspend fun job(@Path("id") id: String): Job
    @POST("v1/progress") suspend fun progress(@Body body: ProgressRequest): Response<Unit>
    @PUT("v1/watched/{id}") suspend fun setWatched(@Path("id") id: String): Response<Unit>
    @DELETE("v1/watched/{id}") suspend fun clearWatched(@Path("id") id: String): Response<Unit>
    @PUT("v1/dismissed/{id}") suspend fun dismiss(@Path("id") id: String): Response<Unit>
    @DELETE("v1/dismissed/{id}") suspend fun undismiss(@Path("id") id: String): Response<Unit>

    @GET("v1/subtitles/status") suspend fun subtitleStatus(): SubtitleStatus
    @POST("v1/subtitles/search") suspend fun searchSubtitles(@Body body: SubtitleSearchRequest): SubtitleSearchResponse
    @POST("v1/subtitles/fetch") suspend fun fetchSubtitle(@Body body: SubtitleFetchRequest): SubtitleFile

    @GET("healthz") suspend fun health(): Health
    @GET("v1/app/update") suspend fun appUpdate(@Query("versionCode") versionCode: Int): AppUpdateResponse
}

/**
 * Real-server implementation. Retrofit + OkHttp was chosen over Ktor because OkHttp is needed anyway for the
 * token [okhttp3.Authenticator], Media3's OkHttpDataSource and Coil, so all three share one connection pool and
 * one TLS/DNS setup; Retrofit adds ~100 KB on top.
 */
class RetrofitFtbtvApi(client: OkHttpClient) : FtbtvApi {

    private val service: FtbtvService = Retrofit.Builder()
        .baseUrl(BaseUrlInterceptor.PLACEHOLDER_BASE)
        .client(client)
        .addConverterFactory(FtJson.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(FtbtvService::class.java)

    override suspend fun register(body: RegisterRequest) = call { service.register(body) }
    override suspend fun login(body: LoginRequest) = call { service.login(body) }
    override suspend fun refresh(refreshToken: String) = call { service.refresh(RefreshRequest(refreshToken)) }
    override suspend fun logout() = unit { service.logout() }
    override suspend fun deviceStart(deviceName: String) = call { service.deviceStart(DeviceStartRequest(deviceName)) }
    override suspend fun devicePoll(deviceCode: String) = call { service.devicePoll(DevicePollRequest(deviceCode)) }
    override suspend fun deviceApprove(userCode: String) = unit { service.deviceApprove(DeviceApproveRequest(userCode)) }
    override suspend fun me() = call { service.me() }
    override suspend fun sessions() = call { service.sessions() }
    override suspend fun revokeSession(sessionId: String) = unit { service.revokeSession(sessionId) }
    override suspend fun adminCreateInvite(expiresInDays: Int) = call { service.createInvite(InviteRequest(expiresInDays)) }
    override suspend fun adminUsers() = call { service.adminUsers() }
    override suspend fun adminPatchUser(id: Long, patch: AdminUserPatch) = call { service.adminPatchUser(id, patch) }

    override suspend fun home() = call { service.home() }
    override suspend fun myList() = call { service.myList() }
    override suspend fun browse(type: MediaType, sort: BrowseSort, genre: Int?, page: Int) =
        call { service.browse(type.wire, sort.wire, genre, page) }
    override suspend fun genres() = call { service.genres() }
    override suspend fun search(query: String, page: Int) = call { service.search(query, page) }
    override suspend fun library(type: MediaType?, sort: LibrarySort, page: Int) =
        call { service.library(type?.wire, sort.wire, page) }
    override suspend fun item(id: String) = call { service.item(id) }
    override suspend fun person(id: String) = call { service.person(id) }
    override suspend fun season(showId: String, number: Int) = call { service.season(showId, number) }
    override suspend fun watchlist(page: Int) = call { service.watchlist(page) }
    override suspend fun addToWatchlist(id: String) = unit { service.addToWatchlist(id) }
    override suspend fun removeFromWatchlist(id: String) = unit { service.removeFromWatchlist(id) }
    override suspend fun follow(showId: String) = unit { service.follow(showId) }
    override suspend fun unfollow(showId: String) = unit { service.unfollow(showId) }
    override suspend fun follows() = call { service.follows() }
    /** [path] comes from the server (a row's "See all"), so only a path on that server is accepted, never a full address. */
    override suspend fun browsePath(path: String, page: Int): Paged<Card> {
        if (!SERVER_PATH.containsMatchIn(path)) {
            throw ApiException(ApiError(ErrorType.Decoding, title = "The server sent a link this app won't open"))
        }
        return call { service.pagedCards(path.trimStart('/'), page) }
    }

    override suspend fun moods() = call { service.moods() }
    override suspend fun mood(id: String) = call { service.mood(id) }
    override suspend fun agent() = call { service.agent() }
    override suspend fun askAgent(action: String) = call { service.askAgent(AskAgentRequest(action)) }
    override suspend fun lists() = call { service.lists() }
    override suspend fun searchLists(query: String) = call { service.searchLists(query) }
    override suspend fun addList(list: String) = call { service.addList(AddListRequest(list)) }
    override suspend fun removeList(id: Long) = unit { service.removeList(id) }
    override suspend fun orderLists(ids: List<Long>) = unit { service.orderLists(ListOrderRequest(ids)) }

    override suspend fun play(body: PlayRequest): PlayResult = call {
        val response = service.play(body)
        val text = response.body()?.string()
        if (!response.isSuccessful || text == null) throw HttpException(response)
        when (response.code()) {
            202 -> PlayResult.Pending(FtJson.decodeFromString(PlayPending.serializer(), text))
            else -> PlayResult.Ready(FtJson.decodeFromString(Playback.serializer(), text))
        }
    }

    override suspend fun prepare(body: PlayRequest) = unit { service.prepare(body) }
    override suspend fun sources(itemId: String, body: SourcesRequest) = call { service.sources(itemId, body) }
    override suspend fun createRequest(itemId: String) = call { service.createRequest(CreateRequestBody(itemId)) }
    override suspend fun requests() = call { service.requests() }
    override suspend fun job(jobId: String) = call { service.job(jobId) }
    override suspend fun progress(body: ProgressRequest) = unit { service.progress(body) }
    override suspend fun setWatched(id: String) = unit { service.setWatched(id) }
    override suspend fun clearWatched(id: String) = unit { service.clearWatched(id) }
    override suspend fun dismiss(id: String) = unit { service.dismiss(id) }
    override suspend fun undismiss(id: String) = unit { service.undismiss(id) }

    override suspend fun subtitleStatus() = call { service.subtitleStatus() }
    override suspend fun searchSubtitles(body: SubtitleSearchRequest) = call { service.searchSubtitles(body) }
    override suspend fun fetchSubtitle(body: SubtitleFetchRequest) = call { service.fetchSubtitle(body) }

    override suspend fun health() = call { service.health() }
    override suspend fun appUpdate(versionCode: Int) = call { service.appUpdate(versionCode) }

    private companion object {
        val SERVER_PATH = Regex("^/?v1/")
    }

    private suspend inline fun unit(crossinline block: suspend () -> Response<Unit>) {
        call {
            val r = block()
            if (!r.isSuccessful) throw HttpException(r)
        }
    }

    private suspend inline fun <T> call(crossinline block: suspend () -> T): T = try {
        block()
    } catch (e: HttpException) {
        val response = e.response()
        val errorBody = response?.errorBody()
        val text = try { errorBody?.string() } catch (_: Exception) { null }
        throw ApiException(ProblemMapper.fromResponse(e.code(), errorBody?.contentType()?.toString(), text), e)
    } catch (e: ApiException) {
        throw e
    } catch (e: SerializationException) {
        throw ApiException(ProblemMapper.fromThrowable(e), e)
    } catch (e: java.io.IOException) {
        throw ApiException(ProblemMapper.fromThrowable(e), e)
    }
}
