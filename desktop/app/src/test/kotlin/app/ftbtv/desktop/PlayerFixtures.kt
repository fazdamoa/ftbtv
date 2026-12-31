package app.ftbtv.desktop

import androidx.media3.common.Player
import app.ftbtv.core.data.api.ApiError
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.SubtitleResult
import app.ftbtv.core.player.EngineState
import app.ftbtv.core.player.ExternalSubtitle
import app.ftbtv.core.player.LoadRequest
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.player.PlaybackState
import app.ftbtv.core.player.PlayerEngine
import app.ftbtv.core.player.PlayerModule
import app.ftbtv.core.player.TrackInfo
import app.ftbtv.core.player.TrackLists
import app.ftbtv.core.player.TrackType
import app.ftbtv.core.ui.vm.OnlineSubtitlesUi
import app.ftbtv.core.ui.vm.PlayerUiState
import kotlinx.coroutines.runBlocking

/** Sample player states built from the demo catalogue (real TMDB art). */
object PlayerFixtures {
    private val api = FakeFtbtvApi(latencyMs = 0)

    /** Game of Thrones S1 · E3 "Lord Snow" (in the demo library, so it plays at once), with `next`. */
    val episode: Playback by lazy { play("s1399:1:3") }
    val movie: Playback by lazy { play("m603") }

    private fun play(id: String): Playback = runBlocking {
        (api.play(PlayRequest(id, PlayerModule.fallbackProfile())) as PlayResult.Ready).playback
    }

    val tracks = TrackLists(
        audio = listOf(
            TrackInfo("a:1", TrackType.Audio, "English · Dolby Digital 5.1", "en", "audio/ac3", 6, selected = true),
            TrackInfo("a:2", TrackType.Audio, "English · Commentary", "en", "audio/mp4a-latm", 2),
            TrackInfo("a:3", TrackType.Audio, "German · AAC stereo", "de", "audio/mp4a-latm", 2),
        ),
        subtitles = listOf(
            TrackInfo("s:1", TrackType.Text, "English", "en", "application/x-subrip", selected = true),
            TrackInfo("s:2", TrackType.Text, "English (SDH)", "en", "application/x-subrip"),
            TrackInfo("s:3", TrackType.Text, "Spanish", "es", "application/x-subrip"),
            TrackInfo("s:4", TrackType.Text, "English · forced", "en", "application/pgs", forced = true),
        ),
    )

    val onlineResults = listOf(
        SubtitleResult("os1", "en", "English · hash match", "Game.of.Thrones.S01E03.1080p.BluRay.x264-DEMAND", hashMatch = true, downloads = 48211),
        SubtitleResult("os2", "en", "English", "Game.of.Thrones.S01E03.720p.HDTV.x264", downloads = 12034),
        SubtitleResult("os3", "en", "English · SDH", "Game.of.Thrones.S01E03.WEB-DL", hearingImpaired = true, downloads = 3310),
    )

    fun playing(
        phase: PlaybackPhase = PlaybackPhase.Playing,
        playback: Playback = episode,
        positionMs: Long = 1_234_000,
        durationMs: Long = 3_340_000,
    ) = PlayerUiState(
        playback = PlaybackState(
            phase = phase, itemId = playback.item.id, playback = playback,
            positionMs = positionMs, durationMs = durationMs, bufferedPositionMs = positionMs + 280_000,
        ),
        tracks = tracks,
        online = OnlineSubtitlesUi(available = true, language = "en", languages = listOf("en", "es", "fr", "de", "it", "pt", "nl", "sv"), downloadsRemaining = 18),
    )

    fun waiting(progress: Float = 0.42f) = PlayerUiState(
        playback = PlaybackState(
            phase = PlaybackPhase.Waiting, itemId = movie.item.id, playback = null,
            job = Job("job_1", movie.item.id, JobKind.Play, JobStatus.Downloading, progress = progress),
        ),
    )

    fun noSource() = PlayerUiState(
        playback = PlaybackState(
            phase = PlaybackPhase.Error, itemId = "m545611",
            error = ApiError(ErrorType.NoSource, 404, detail = "No cached release that this device can play. You can request it."),
        ),
    )
}

/** A PlayerEngine that "plays" whatever it's given at once and records calls. */
class FakeEngine : PlayerEngine {
    val calls = mutableListOf<String>()
    private var listener: PlayerEngine.Listener? = null
    private var playing = false
    private var position = 0L
    var released = false
    var lastLoad: LoadRequest? = null

    override val player: Player? = null
    override val positionMs: Long get() = position
    override val durationMs: Long get() = 3_000_000
    override val bufferedPositionMs: Long get() = position + 60_000
    override val isPlaying: Boolean get() = playing

    override fun setListener(listener: PlayerEngine.Listener?) { this.listener = listener }
    override fun load(request: LoadRequest) {
        calls += "load"
        lastLoad = request
        position = request.startPositionMs
        listener?.onTracksChanged(PlayerFixtures.tracks)
        listener?.onStateChanged(EngineState.Ready)
        playing = true
        listener?.onIsPlayingChanged(true)
        listener?.onStateChanged(EngineState.Ready)
    }
    override fun play() { calls += "play"; playing = true; listener?.onIsPlayingChanged(true); listener?.onStateChanged(EngineState.Ready) }
    override fun pause() { calls += "pause"; playing = false; listener?.onIsPlayingChanged(false); listener?.onStateChanged(EngineState.Ready) }
    override fun seekTo(positionMs: Long) { calls += "seek:$positionMs"; position = positionMs }
    override fun stop() { calls += "stop"; playing = false }
    override fun release() { calls += "release"; released = true }
    override fun tracks(): TrackLists = PlayerFixtures.tracks
    override fun selectAudio(trackId: String) { calls += "audio:$trackId" }
    override fun selectSubtitle(trackId: String?) { calls += "sub:$trackId" }
    override fun attachSubtitles(subtitles: List<ExternalSubtitle>, selectId: String?, positionMs: Long) { calls += "attach:${subtitles.size}" }
    override fun setSubtitleDelayMs(delayMs: Long) { calls += "delay:$delayMs" }
}
