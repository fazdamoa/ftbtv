package app.ftbtv.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * DTOs for docs/api.md §Types. Field names are the contract's camelCase names. Every enum has an `Unknown`
 * entry that unknown wire values coerce to (FtJson.coerceInputValues), so a newer server can't crash the app.
 */

@Serializable
data class Images(
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    val still: String? = null,
)

@Serializable
data class Progress(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val watched: Boolean = false,
    /** 0..100 */
    val percent: Float = 0f,
    val updatedAt: String? = null,
)

@Serializable
enum class ItemKind {
    @SerialName("movie") Movie,
    @SerialName("show") Show,
    @SerialName("episode") Episode,
    Unknown,
}

/** Common read-only view of [Card] and [ItemDetail]. */
interface CardFields {
    val id: String
    val kind: ItemKind
    val title: String
    val subtitle: String?
    val year: Int?
    val overview: String?
    val rating: Double?
    val images: Images
    val progress: Progress?
    val inLibrary: Boolean
    val onWatchlist: Boolean
}

@Serializable
data class Card(
    override val id: String,
    override val kind: ItemKind = ItemKind.Unknown,
    override val title: String,
    override val subtitle: String? = null,
    override val year: Int? = null,
    override val overview: String? = null,
    override val rating: Double? = null,
    override val images: Images = Images(),
    override val progress: Progress? = null,
    override val inLibrary: Boolean = false,
    override val onWatchlist: Boolean = false,
    /** Episodes: "YYYY-MM-DD". Coming soon cards show it as the air date. */
    val airDate: String? = null,
    /** Next up: aired in the last 7 days (NEW badge). */
    val isNew: Boolean = false,
) : CardFields

@Serializable
data class Person(
    val name: String,
    val character: String? = null,
    val image: String? = null,
    /** "p6384"; open with `GET /v1/people/{id}`. Null from older servers. */
    val id: String? = null,
)

/** `GET /v1/people/{id}`: a cast or crew member's bio and filmography. */
@Serializable
data class PersonDetail(
    val id: String,
    val name: String,
    val image: String? = null,
    val biography: String? = null,
    /** ISO date, e.g. "1964-09-02". */
    val birthday: String? = null,
    val deathday: String? = null,
    /** Age today, or at death. */
    val age: Int? = null,
    val placeOfBirth: String? = null,
    /** "Acting", "Directing", … */
    val knownFor: String? = null,
    val imdbId: String? = null,
    /** Best known first; `subtitle` is "<role> · <year>". */
    val credits: List<Card> = emptyList(),
)

@Serializable
data class SeasonSummary(
    val id: String,
    val number: Int,
    val name: String,
    val episodeCount: Int = 0,
    val airDate: String? = null,
    val poster: String? = null,
    val watchedCount: Int = 0,
    /** TMDB vote average 0..10. */
    val rating: Double? = null,
)

/** `SeasonSummary + {overview}` as returned by `GET /v1/items/{showId}/seasons/{n}`. */
@Serializable
data class SeasonDetail(
    val id: String,
    val number: Int,
    val name: String,
    val episodeCount: Int = 0,
    val airDate: String? = null,
    val poster: String? = null,
    val watchedCount: Int = 0,
    val overview: String? = null,
    /** TMDB vote average 0..10. */
    val rating: Double? = null,
)

@Serializable
data class ItemDetail(
    override val id: String,
    override val kind: ItemKind = ItemKind.Unknown,
    override val title: String,
    override val subtitle: String? = null,
    override val year: Int? = null,
    override val overview: String? = null,
    override val rating: Double? = null,
    override val images: Images = Images(),
    override val progress: Progress? = null,
    override val inLibrary: Boolean = false,
    override val onWatchlist: Boolean = false,
    val originalTitle: String? = null,
    val tagline: String? = null,
    val genres: List<String> = emptyList(),
    val runtimeMin: Int? = null,
    val contentRating: String? = null,
    val releaseDate: String? = null,
    val status: String? = null,
    val trailerYoutubeKey: String? = null,
    val cast: List<Person> = emptyList(),
    /** Show only; season 0 (specials) last. */
    val seasons: List<SeasonSummary>? = null,
    val nextUp: Card? = null,
    val followed: Boolean? = null,
    val similar: List<Card> = emptyList(),
    val showId: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    /** Movie/show (episodes carry the show's); null when the server knows no ratings. */
    val ratings: Ratings? = null,
    /** Movie/show only, max 10, newest first. */
    val reviews: List<Review> = emptyList(),
    /** Why it's in one of this account's picks rows; null when it isn't, and from servers before 1.3.0. */
    val pickReason: String? = null,
) : CardFields {
    fun toCard(): Card = Card(id, kind, title, subtitle, year, overview, rating, images, progress, inLibrary, onWatchlist)
}

/** Rotten Tomatoes critics verdict (fresh ≥ 60). Unknown wire values decode as null. */
@Serializable
enum class TomatometerState {
    @SerialName("fresh") Fresh,
    @SerialName("rotten") Rotten,
}

/** Rotten Tomatoes audience verdict (upright ≥ 60). Unknown wire values decode as null. */
@Serializable
enum class AudienceState {
    @SerialName("upright") Upright,
    @SerialName("spilled") Spilled,
}

/** Third-party ratings (MDBList + TMDB). Any field is null when unknown. */
@Serializable
data class Ratings(
    /** Rotten Tomatoes critics %, 0..100. */
    val tomatometer: Int? = null,
    val tomatometerState: TomatometerState? = null,
    /** Rotten Tomatoes audience (Popcornmeter) %, 0..100. */
    val audienceScore: Int? = null,
    val audienceState: AudienceState? = null,
    /** 0..10 */
    val imdb: Double? = null,
    /** 0..100 */
    val metacritic: Int? = null,
    /** 0..10 */
    val tmdb: Double? = null,
    /** Reviews behind [tomatometer]. */
    val criticCount: Int? = null,
    /** Ratings behind [audienceScore], rounded down: "5,000+". */
    val audienceCount: Int? = null,
)

/** A TMDB user review (plain text, ≤ 2000 chars). */
@Serializable
data class Review(
    val author: String,
    val avatar: String? = null,
    /** 0..10 */
    val rating: Double? = null,
    val content: String = "",
    val url: String? = null,
    val createdAt: String? = null,
    val source: String = "tmdb",
)

@Serializable
data class Episode(
    val id: String,
    val number: Int,
    val title: String,
    val overview: String? = null,
    val airDate: String? = null,
    val aired: Boolean = true,
    val runtimeMin: Int? = null,
    val images: Images = Images(),
    val progress: Progress? = null,
    val inLibrary: Boolean = false,
    /** TMDB vote average 0..10. */
    val rating: Double? = null,
)

@Serializable
enum class FormFactor {
    @SerialName("tv") Tv,
    @SerialName("phone") Phone,
    @SerialName("tablet") Tablet,
}

@Serializable
enum class Quality {
    @SerialName("best") Best,
    @SerialName("balanced") Balanced,
    @SerialName("dataSaver") DataSaver,
}

/** Detected on device (see :core:player DeviceProfileDetector); sent on play/sources. */
@Serializable
data class DeviceProfile(
    val model: String = "unknown",
    val formFactor: FormFactor = FormFactor.Phone,
    val maxWidth: Int = 1920,
    val maxHeight: Int = 1080,
    val videoCodecs: List<String> = listOf("h264", "hevc"),
    val hdr: List<String> = emptyList(),
    val dolbyVisionProfiles: List<Int> = emptyList(),
    val audioDecode: List<String> = listOf("aac", "ac3", "eac3", "mp3", "opus", "flac"),
    val audioPassthrough: List<String> = emptyList(),
    val containers: List<String> = listOf("mkv", "mp4", "webm"),
    val quality: Quality = Quality.Balanced,
    /** Downloads only: the server treats bigger files as unplayable. */
    val maxSizeBytes: Long? = null,
)

object Resolution {
    const val P2160 = "2160p"
    const val P1080 = "1080p"
    const val P720 = "720p"
    const val P480 = "480p"
    const val UNKNOWN = "unknown"
}

@Serializable
data class SourceInfo(
    val sourceId: String,
    /** e.g. "2160p · DV · HDR10 · TrueHD Atmos 7.1" */
    val label: String,
    val releaseName: String = "",
    val sizeBytes: Long? = null,
    /** One of [Resolution]. Kept as a string so new values don't break decoding. */
    val resolution: String = Resolution.UNKNOWN,
    val videoCodec: String? = null,
    val hdr: List<String> = emptyList(),
    val audio: List<String> = emptyList(),
    val container: String? = null,
    val cached: Boolean = false,
    val inLibrary: Boolean = false,
    val playable: Boolean = true,
    val reason: String? = null,
    val rank: Int = 0,
)

@Serializable
enum class JobKind {
    @SerialName("play") Play,
    @SerialName("request") Request,
    @SerialName("follow") Follow,
    Unknown,
}

@Serializable
enum class JobStatus {
    @SerialName("queued") Queued,
    @SerialName("searching") Searching,
    @SerialName("downloading") Downloading,
    @SerialName("ready") Ready,
    @SerialName("failed") Failed,
    Unknown;

    val isTerminal: Boolean get() = this == Ready || this == Failed
}

@Serializable
data class Job(
    val jobId: String,
    val itemId: String,
    val kind: JobKind = JobKind.Unknown,
    val status: JobStatus = JobStatus.Unknown,
    val message: String? = null,
    /** 0..1 download progress */
    val progress: Float? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class User(
    val id: Long,
    val username: String,
    val isAdmin: Boolean = false,
)

@Serializable
data class Tokens(
    val accessToken: String,
    val refreshToken: String,
    /** seconds */
    val expiresIn: Long = 900,
    val user: User,
)

@Serializable
enum class DeviceKind {
    @SerialName("phone") Phone,
    @SerialName("tv") Tv,
    @SerialName("tablet") Tablet,
    @SerialName("web") Web,
    Unknown,
}

@Serializable
data class Session(
    val sessionId: String,
    val deviceName: String,
    val deviceKind: DeviceKind = DeviceKind.Unknown,
    val createdAt: String? = null,
    val lastSeenAt: String? = null,
    val current: Boolean = false,
)

@Serializable
data class Paged<T>(
    val items: List<T> = emptyList(),
    val page: Int = 1,
    val totalPages: Int = 1,
) {
    val hasMore: Boolean get() = page < totalPages
}

/** application/problem+json body. */
@Serializable
data class Problem(
    val type: String = "about:blank",
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
)
