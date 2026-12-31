package app.ftbtv.feature.mobile.cast

import app.ftbtv.core.player.CastState
import kotlinx.coroutines.flow.StateFlow

/** The receiver's media player state, mapped from `MediaStatus.PLAYER_STATE_*` (+ idle reason). */
enum class RemotePlayerState { Idle, Loading, Buffering, Playing, Paused, Ended, Error }

/**
 * What [CastRemote.load] sends to the receiver. Mirrors `MediaInfo` + `MediaLoadRequestData` without depending on the
 * Cast SDK, so the controller logic can be unit-tested.
 */
data class CastMedia(
    /** `Playback.streamUrl` (`…/s/<token>`; the receiver follows the 302 to the CDN). */
    val url: String,
    /** `Playback.mimeType`. */
    val contentType: String,
    val title: String,
    val subtitle: String?,
    /** Poster first, then backdrop: the Default Media Receiver shows the first image. */
    val images: List<String>,
    val isEpisode: Boolean,
    val startPositionMs: Long,
    val durationMs: Long?,
    /** Our ids, sent as `customData` so a resumed session (app restarted) can keep reporting progress. */
    val itemId: String,
    val playSessionId: String,
)

/** The media currently loaded on the receiver, as read back from it (for a session the app re-attached to). */
data class RemoteMedia(val itemId: String?, val playSessionId: String?, val title: String?, val subtitle: String?, val image: String?)

/**
 * Thin seam over the Cast SDK (`CastContext` + `CastSession` + `RemoteMediaClient`). [GoogleCastRemote] is the real one;
 * tests use a fake. Main thread only.
 */
interface CastRemote {
    /** Device availability / connection, for the Cast button. [CastState.Unavailable] until the Cast SDK is ready (or without Play services). */
    val connection: StateFlow<CastState>
    val playerState: StateFlow<RemotePlayerState>

    /** Media on the receiver when we (re)attached to a session, or null. */
    val attachedMedia: StateFlow<RemoteMedia?>

    /** Approximate stream position (interpolated locally by the SDK; cheap to call every second). */
    val positionMs: Long
    val durationMs: Long

    fun load(media: CastMedia)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)

    /** Stops the media on the receiver but keeps the session. */
    fun stopMedia()

    /** Disconnects (and stops the receiver app). */
    fun endSession()
}
