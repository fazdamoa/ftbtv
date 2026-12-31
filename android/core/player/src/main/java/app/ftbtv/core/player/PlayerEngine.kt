package app.ftbtv.core.player

import androidx.media3.common.Player

enum class EngineState { Idle, Buffering, Ready, Ended }

enum class TrackType { Video, Audio, Text }

/** A selectable track. [id] is only valid for the current media item. */
data class TrackInfo(
    val id: String,
    val type: TrackType,
    /** Display label, e.g. "English · TrueHD 7.1" or "English · SRT · Forced". */
    val label: String,
    /** ISO 639 code if known. */
    val language: String?,
    /** Short codec name, e.g. "TrueHD", "E-AC3", "SRT", "PGS". */
    val codec: String?,
    val channels: Int? = null,
    val forced: Boolean = false,
    val selected: Boolean = false,
    /** False if the device can neither decode nor pass it through. */
    val supported: Boolean = true,
    /** Set for side-loaded subtitles ([ExternalSubtitle.id]). */
    val externalId: String? = null,
)

data class TrackLists(
    val audio: List<TrackInfo> = emptyList(),
    val subtitles: List<TrackInfo> = emptyList(),
    val video: List<TrackInfo> = emptyList(),
) {
    val subtitlesOff: Boolean get() = subtitles.none { it.selected }
}

/** A subtitle file side-loaded next to the stream (OpenSubtitles via `/sub/{token}`). */
data class ExternalSubtitle(
    /** Stable id, e.g. the OpenSubtitles subtitleId. */
    val id: String,
    val url: String,
    val mimeType: String,
    /** ISO 639-1 */
    val language: String,
    val label: String,
)

/** A playback failure. [httpStatus] is set when the stream request returned an HTTP error (e.g. 404/410 from `/s/`). */
data class PlaybackFailure(
    val httpStatus: Int?,
    val message: String,
    val cause: Throwable? = null,
    /** Set when the failing request was a side-loaded subtitle file, not the stream. */
    val subtitleUrl: String? = null,
) {
    /** `/s/{token}` said source_gone (404) or the CDN file vanished: re-resolve with excludeSourceIds. */
    val isSourceGone: Boolean get() = httpStatus == 404 && subtitleUrl == null
    /** The signed token expired (410): re-resolve for a fresh session, same source is fine. */
    val isExpired: Boolean get() = (httpStatus == 410 || httpStatus == 403) && subtitleUrl == null
}

/** What to play; metadata feeds the MediaSession (TV remotes, Assistant, notifications). */
data class LoadRequest(
    val url: String,
    val mimeType: String?,
    val startPositionMs: Long,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    /** Preferred audio/subtitle languages for this item (see [TrackPreferences]). */
    val tracks: ResolvedTrackPreferences = ResolvedTrackPreferences(listOf("en"), emptyList(), false),
    /** Side-loaded subtitles to attach (they survive re-resolves within one playback session). */
    val externalSubtitles: List<ExternalSubtitle> = emptyList(),
    /** Select this side-loaded subtitle once its track appears. */
    val selectExternalId: String? = null,
)

/**
 * The player as [PlaybackController] sees it. [ExoPlayerEngine] is the real one; tests use a fake.
 * All methods must be called on the main thread.
 */
interface PlayerEngine {
    /** The Media3 player for the video surface / MediaSession; null in fakes. */
    val player: Player?
    val positionMs: Long
    val durationMs: Long
    val bufferedPositionMs: Long
    val isPlaying: Boolean

    fun setListener(listener: Listener?)
    fun load(request: LoadRequest)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun stop()
    fun release()

    fun tracks(): TrackLists
    fun selectAudio(trackId: String)

    /** null turns subtitles off. */
    fun selectSubtitle(trackId: String?)

    /**
     * Re-prepares the current stream with [subtitles] attached, resuming at [positionMs] with the same play/pause
     * state (the last frame stays on screen), and selects [selectId] once its track appears.
     */
    fun attachSubtitles(subtitles: List<ExternalSubtitle>, selectId: String?, positionMs: Long)

    /** Shifts every subtitle (embedded and side-loaded): positive = show them later, negative = earlier. */
    fun setSubtitleDelayMs(delayMs: Long) {}

    interface Listener {
        fun onStateChanged(state: EngineState)
        fun onIsPlayingChanged(isPlaying: Boolean)
        fun onError(failure: PlaybackFailure)
        fun onTracksChanged(tracks: TrackLists)
    }
}
