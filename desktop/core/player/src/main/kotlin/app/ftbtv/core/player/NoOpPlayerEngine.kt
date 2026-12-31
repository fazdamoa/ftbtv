package app.ftbtv.core.player

import androidx.media3.common.Player

/**
 * Engine that plays nothing: the default when no engine is wired in, and handy for UI tests. load()
 * reports Ready at the requested position and pause()/play() flip [isPlaying], so the PlaybackController state machine
 * still runs (progress ticks, Up next) without video.
 */
class NoOpPlayerEngine : PlayerEngine {
    private var listener: PlayerEngine.Listener? = null
    override val player: Player? = null
    override var positionMs: Long = 0
        private set
    override val durationMs: Long = 0
    override val bufferedPositionMs: Long get() = positionMs
    override var isPlaying: Boolean = false
        private set

    override fun setListener(listener: PlayerEngine.Listener?) {
        this.listener = listener
    }

    override fun load(request: LoadRequest) {
        positionMs = request.startPositionMs
        listener?.onStateChanged(EngineState.Ready)
        play()
    }

    override fun play() {
        if (!isPlaying) {
            isPlaying = true
            listener?.onIsPlayingChanged(true)
        }
    }

    override fun pause() {
        if (isPlaying) {
            isPlaying = false
            listener?.onIsPlayingChanged(false)
        }
    }

    override fun seekTo(positionMs: Long) {
        this.positionMs = positionMs
    }

    override fun stop() = pause()
    override fun release() {
        pause()
        listener = null
    }

    override fun tracks() = TrackLists()
    override fun selectAudio(trackId: String) = Unit
    override fun selectSubtitle(trackId: String?) = Unit
    override fun attachSubtitles(subtitles: List<ExternalSubtitle>, selectId: String?, positionMs: Long) {
        this.positionMs = positionMs
    }
}
