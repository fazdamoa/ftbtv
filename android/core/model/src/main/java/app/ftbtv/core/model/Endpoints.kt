package app.ftbtv.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/* Request/response bodies for the endpoints in docs/api.md. */

// ---- Auth ----

@Serializable
data class RegisterRequest(
    val inviteCode: String,
    val username: String,
    val password: String,
    val deviceName: String,
    val deviceKind: DeviceKind,
)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
    val deviceName: String,
    val deviceKind: DeviceKind,
)

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class DeviceStartRequest(val deviceName: String)

@Serializable
data class DeviceStartResponse(
    val deviceCode: String,
    /** "ABCD-1234" */
    val userCode: String,
    val verificationUrl: String,
    val verificationUrlComplete: String,
    /** seconds */
    val expiresIn: Int = 600,
    /** seconds */
    val interval: Int = 5,
)

@Serializable
data class DevicePollRequest(val deviceCode: String)

@Serializable
data class DeviceApproveRequest(val userCode: String)

@Serializable
data class InviteRequest(val expiresInDays: Int = 7)

@Serializable
data class InviteResponse(val code: String, val expiresAt: String? = null)

@Serializable
data class AdminUser(
    val id: Long,
    val username: String,
    val isAdmin: Boolean = false,
    val createdAt: String? = null,
    val lastSeenAt: String? = null,
    val disabled: Boolean = false,
)

@Serializable
data class AdminUserPatch(val disabled: Boolean? = null, val isAdmin: Boolean? = null)

// ---- Catalog ----

@Serializable
enum class RowStyle {
    @SerialName("poster") Poster,
    @SerialName("landscape") Landscape,
}

object RowIds {
    const val CONTINUE = "continue"
    const val NEXT_UP = "nextUp"
    const val RECENTLY_ADDED = "recentlyAdded"
    const val WATCHLIST = "watchlist"
    /** "Coming soon": next episodes of shows you watch/follow, with `airDate` in the future. */
    const val UPCOMING = "upcoming"
    /** My list: followed shows (subtitle "Next: S3 · E4" + airDate, "Ended", "Returning series"). */
    const val FOLLOWING = "following"
    /** My list: recently watched movies and shows. */
    const val HISTORY = "history"
    /** Rows chosen outside ftbtv: "picks:for-you", … */
    const val PICKS_PREFIX = "picks:"
    /** Made by the apps, not the server: the "What do you feel like watching?" buttons, and below it the open mood. */
    const val MOODS = "moods"
    const val MOOD_PREFIX = "mood:"
    const val TRENDING_MOVIES = "trendingMovies"
    const val TRENDING_SHOWS = "trendingShows"
    const val POPULAR_MOVIES = "popularMovies"
    const val POPULAR_SHOWS = "popularShows"
    const val TOP_RATED_MOVIES = "topRatedMovies"
    const val TOP_RATED_SHOWS = "topRatedShows"
}

@Serializable
data class Row(
    val id: String,
    val title: String,
    val style: RowStyle = RowStyle.Poster,
    val items: List<Card> = emptyList(),
    /** Path for "see all", e.g. "/v1/browse/movie?sort=trending". */
    val browse: String? = null,
)

@Serializable
data class HomeResponse(
    val hero: List<Card> = emptyList(),
    val rows: List<Row> = emptyList(),
)

@Serializable
data class Genre(val id: Int, val name: String)

@Serializable
data class GenresResponse(
    val movie: List<Genre> = emptyList(),
    val show: List<Genre> = emptyList(),
)

@Serializable
data class SeasonResponse(
    val season: SeasonDetail,
    val episodes: List<Episode> = emptyList(),
)

/** Path segment for `/v1/browse/{kind}` and `kind=` on `/v1/library`. */
enum class MediaType(val wire: String) { Movie("movie"), Show("show") }

enum class BrowseSort(val wire: String) { Popular("popular"), Trending("trending"), TopRated("topRated"), New("new") }

enum class LibrarySort(val wire: String) { Added("added"), Title("title"), Year("year") }

// ---- Playback ----

@Serializable
enum class PlayPurpose {
    @SerialName("local") Local,
    @SerialName("cast") Cast,
    /** Saving the file on the phone: the profile carries the download limits (resolution + maxSizeBytes). */
    @SerialName("download") Download,
}

@Serializable
data class PlayRequest(
    val itemId: String,
    val device: DeviceProfile,
    val purpose: PlayPurpose = PlayPurpose.Local,
    val sourceId: String? = null,
    val excludeSourceIds: List<String>? = null,
)

object MimeTypes {
    const val MKV = "video/x-matroska"
    const val MP4 = "video/mp4"
    const val WEBM = "video/webm"
    const val TS = "video/mp2t"

    /**
     * The type to give a downloaded file. Always one of these four, whatever the server says: Android opens a finished
     * download by this type, so a server that could name it freely could offer an app to install as an "episode".
     */
    fun forDownload(mimeType: String?, container: String?): String =
        when (mimeType?.substringBefore(';')?.trim()?.lowercase()) {
            MKV -> MKV
            MP4 -> MP4
            WEBM -> WEBM
            TS -> TS
            else -> when (container?.lowercase()) {
                "mp4" -> MP4
                "webm" -> WEBM
                "ts" -> TS
                else -> MKV
            }
        }

    /** File extension for a [forDownload] type. */
    fun extension(downloadType: String): String = when (downloadType) {
        MP4 -> "mp4"
        WEBM -> "webm"
        TS -> "ts"
        else -> "mkv"
    }
}

@Serializable
data class Playback(
    val status: String = "ready",
    val playSessionId: String,
    val streamUrl: String,
    val expiresAt: String? = null,
    /** One of [MimeTypes]. */
    val mimeType: String? = null,
    val source: SourceInfo,
    val resumePositionMs: Long = 0,
    val durationMs: Long? = null,
    val item: Card,
    val showLogo: String? = null,
    val next: Card? = null,
    /** Length of the end credits, from the end of the file; null = unknown. */
    val creditsMs: Long? = null,
)

/** 202 body of `POST /v1/play`. */
@Serializable
data class PlayPending(
    val status: String = "pending",
    val job: Job,
    val pollAfterMs: Long = 2000,
)

/** Result of `POST /v1/play`: either ready (200) or pending (202). Errors are thrown as ApiException. */
sealed interface PlayResult {
    data class Ready(val playback: Playback) : PlayResult
    data class Pending(val pending: PlayPending) : PlayResult
}

@Serializable
data class SourcesRequest(val device: DeviceProfile, val purpose: PlayPurpose = PlayPurpose.Local)

@Serializable
data class SourcesResponse(val sources: List<SourceInfo> = emptyList())

@Serializable
data class CreateRequestBody(val itemId: String)

@Serializable
enum class ProgressEvent {
    @SerialName("start") Start,
    @SerialName("tick") Tick,
    @SerialName("pause") Pause,
    @SerialName("stop") Stop,
    @SerialName("end") End,
}

@Serializable
data class ProgressRequest(
    val itemId: String,
    val playSessionId: String? = null,
    val positionMs: Long,
    val durationMs: Long,
    val event: ProgressEvent,
)

// ---- Subtitles (OpenSubtitles) ----

@Serializable
data class SubtitleStatus(val enabled: Boolean = false, val downloadsRemaining: Int? = null)

@Serializable
data class SubtitleSearchRequest(
    val itemId: String,
    val playSessionId: String? = null,
    /** ISO 639-1, e.g. ["en"]. */
    val languages: List<String> = emptyList(),
)

@Serializable
data class SubtitleResult(
    val subtitleId: String,
    val language: String,
    /** e.g. "English · hash match" */
    val label: String = "",
    val release: String? = null,
    val hashMatch: Boolean = false,
    val hearingImpaired: Boolean = false,
    val forced: Boolean = false,
    val downloads: Int = 0,
    val uploadedAt: String? = null,
)

@Serializable
data class SubtitleSearchResponse(val results: List<SubtitleResult> = emptyList())

@Serializable
data class SubtitleFetchRequest(val subtitleId: String, val itemId: String)

/** A downloaded subtitle; [url] is a signed `/sub/{token}` link (no auth header, valid 24 h). */
@Serializable
data class SubtitleFile(
    val url: String,
    val mimeType: String = SUBRIP_MIME,
    val language: String,
    val label: String = "",
) {
    companion object {
        const val SUBRIP_MIME = "application/x-subrip"
    }
}

// ---- App & misc ----

@Serializable
data class Health(val ok: Boolean = false, val version: String? = null)

@Serializable
data class AppRelease(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    /** Mandatory: an update without it is refused. */
    val sha256: String = "",
    val notes: String? = null,
    /** Windows only: the publisher's signature (docs/api.md). Android checks the APK's own signing certificate. */
    val signature: String? = null,
)

@Serializable
data class AppUpdateResponse(val latest: AppRelease? = null)

// ---- Moods and the agent (rows chosen outside ftbtv) ----

/** One answer to "What do you feel like watching?". */
@Serializable
data class Mood(val id: String, val name: String)

/** `GET /v1/moods`: those with titles; empty on a server without them. */
@Serializable
data class MoodsResponse(val moods: List<Mood> = emptyList())

/** `GET /v1/moods/{id}`. */
@Serializable
data class MoodResponse(val id: String, val name: String, val items: List<Card> = emptyList())

@Serializable
data class AgentRequest(val id: Long, val action: String, val status: String, val message: String? = null) {
    val unfinished get() = status == "queued" || status == "running"
    val done get() = status == "done"

    companion object {
        /** New titles for the `picks:<id>` rows. */
        const val REFRESH_PICKS = "refresh-picks"
    }
}

/** `GET /v1/agent`: what can be asked for now ([actions]), and the latest request for each. */
@Serializable
data class AgentResponse(val actions: List<String> = emptyList(), val requests: List<AgentRequest> = emptyList())

@Serializable
data class AskAgentRequest(val action: String)

// ---- Lists (MDBList) ----

/** A public list on mdblist.com. [added]: it's a row on this account's Home. */
@Serializable
data class MdbList(
    val id: Long,
    val name: String,
    val owner: String? = null,
    val items: Int = 0,
    /** "movie", "show", or null for both. */
    val mediaType: String? = null,
    val url: String? = null,
    val added: Boolean = false,
)

/** `GET /v1/lists`. [available] false: the server has no MDBList key. */
@Serializable
data class ListsResponse(val available: Boolean = false, val max: Int = 10, val lists: List<MdbList> = emptyList())

@Serializable
data class ListSearchResponse(val items: List<MdbList> = emptyList())

/** [list]: a list's id, or its address on mdblist.com. */
@Serializable
data class AddListRequest(val list: String)

@Serializable
data class ListOrderRequest(val ids: List<Long>)
