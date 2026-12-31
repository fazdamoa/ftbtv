package app.ftbtv.core.player

import app.ftbtv.core.data.api.ApiError
import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.TrackChoice
import app.ftbtv.core.data.settings.TrackMemory
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.ProgressEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import app.ftbtv.core.data.downloads.DownloadRecord
import app.ftbtv.core.data.downloads.LocalDownloads

enum class PlaybackPhase {
    Idle,

    /** POST /v1/play in flight. */
    Resolving,

    /** 202: the server is searching/adding a release; [PlaybackState.job] has progress. */
    Waiting,

    /** Stream URL handed to the player, nothing rendered yet. */
    Preparing,
    Buffering,
    Playing,
    Paused,
    Ended,
    Error,
}

data class PlaybackState(
    val phase: PlaybackPhase = PlaybackPhase.Idle,
    val itemId: String? = null,
    val playback: Playback? = null,
    val job: Job? = null,
    val error: ApiError? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedPositionMs: Long = 0,
    /** Source ids that failed this session (sent as excludeSourceIds). */
    val excludedSourceIds: List<String> = emptyList(),
    /** Side-loaded subtitles attached in this playback session (kept across re-resolves). */
    val externalSubtitles: List<ExternalSubtitle> = emptyList(),
    /** A side-loaded subtitle failed to load and was detached; one-shot, user-ready text. */
    val subtitleError: String? = null,
    /** Subtitle sync for this playback: positive = later. */
    val subtitleDelayMs: Long = 0,
    /** Playing a downloaded file from this phone (works offline). */
    val isLocal: Boolean = false,
) {
    /** `no_source`: the UI should offer "Request". */
    val canRequest: Boolean get() = phase == PlaybackPhase.Error && error?.type == ErrorType.NoSource
    val isPlaying: Boolean get() = phase == PlaybackPhase.Playing
}

/**
 * Drives one playback: `POST /v1/play` → (202 → poll `/v1/jobs/{id}` → re-POST) → prepare `streamUrl` → seek to
 * `resumePositionMs` → progress `start`/`tick` (every 10 s)/`pause`/`stop`/`end`. On a 404/410 from the stream it
 * re-resolves (404 ⇒ `excludeSourceIds` += failed source; 410 ⇒ fresh session) and resumes at the same position.
 *
 * Main-thread only (pass a Main-dispatcher scope, e.g. viewModelScope).
 */
class PlaybackController(
    private val repo: PlaybackRepository,
    private val engine: PlayerEngine,
    private val deviceProfile: suspend () -> DeviceProfile,
    private val scope: CoroutineScope,
    private val settings: () -> AppSettings = { AppSettings() },
    private val trackMemory: TrackMemory? = null,
    private val deviceLanguage: String? = java.util.Locale.getDefault().language,
    private val config: Config = Config(),
    /** Where fire-and-forget progress/track-memory writes run; use an app-lifetime scope so `stop` survives onCleared. */
    private val backgroundScope: CoroutineScope = scope,
    /** Finished downloads are played from disk instead of streaming (unless a specific source is asked for). */
    private val downloads: LocalDownloads? = null,
    /** Demo mode only: its subtitles are `data:` URIs. A real server may only point at web addresses. */
    private val allowDataSubtitles: () -> Boolean = { false },
) {
    data class Config(
        val tickIntervalMs: Long = 10_000,
        val positionUpdateMs: Long = 1_000,
        val maxSourceRetries: Int = 2,
        /** Give up waiting for a 202 job after this long. */
        val maxWaitMs: Long = 10 * 60_000,
        val purpose: PlayPurpose = PlayPurpose.Local,
    )

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _tracks = MutableStateFlow(TrackLists())
    val tracks: StateFlow<TrackLists> = _tracks.asStateFlow()

    /** For the video surface and MediaSession. */
    val player get() = engine.player

    private var resolveJob: CoroutineJob? = null
    private var loopJob: CoroutineJob? = null
    private var sourceRetries = 0
    private var startedSent = false
    private var lastPosition = 0L
    private var released = false

    /** The side-loaded subtitle the user (or auto mode) selected; re-selected after a re-resolve. */
    private var selectedExternalId: String? = null

    /** Track preferences of the current item (for auto subtitle decisions). */
    var trackPreferences: ResolvedTrackPreferences? = null
        private set

    private val listener = object : PlayerEngine.Listener {
        override fun onStateChanged(state: EngineState) {
            when (state) {
                EngineState.Buffering -> setPhaseIfActive(PlaybackPhase.Buffering)
                EngineState.Ready -> setPhaseIfActive(if (engine.isPlaying) PlaybackPhase.Playing else PlaybackPhase.Paused)
                EngineState.Ended -> onEnded()
                EngineState.Idle -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val s = _state.value
            if (s.playback == null || s.phase in setOf(PlaybackPhase.Ended, PlaybackPhase.Error)) return
            if (isPlaying) {
                _state.update { it.copy(phase = PlaybackPhase.Playing) }
                if (!startedSent) {
                    startedSent = true
                    report(ProgressEvent.Start)
                }
            } else if (s.phase == PlaybackPhase.Playing) {
                _state.update { it.copy(phase = PlaybackPhase.Paused) }
                report(ProgressEvent.Pause)
            }
        }

        override fun onError(failure: PlaybackFailure) = handleFailure(failure)

        override fun onTracksChanged(tracks: TrackLists) {
            _tracks.value = tracks
        }
    }

    init {
        engine.setListener(listener)
    }

    /**
     * Starts (or switches to) [itemId]. [sourceId] forces a version from the "Versions" sheet. [startPositionMs]
     * overrides the server's resume position (e.g. "Start over" = 0).
     */
    fun start(itemId: String, sourceId: String? = null, startPositionMs: Long? = null) {
        if (released) return
        val previous = _state.value
        if (previous.playback != null && previous.phase !in setOf(PlaybackPhase.Ended, PlaybackPhase.Error)) {
            report(ProgressEvent.Stop)
        }
        sourceRetries = 0
        selectedExternalId = null
        trackPreferences = null
        _state.value = PlaybackState(phase = PlaybackPhase.Resolving, itemId = itemId)
        engine.setSubtitleDelayMs(0)
        _tracks.value = TrackLists()
        resolveAndLoad(itemId, sourceId, startPositionMs, exclude = emptyList())
    }

    private fun resolveAndLoad(itemId: String, sourceId: String?, startPositionMs: Long?, exclude: List<String>) {
        resolveJob?.cancel()
        loopJob?.cancel()
        startedSent = false
        resolveJob = scope.launch {
            try {
                _state.update { it.copy(phase = PlaybackPhase.Resolving, itemId = itemId, error = null, job = null, excludedSourceIds = exclude) }
                val local = if (sourceId == null) downloads?.completed(itemId) else null
                val playback = if (local != null) localPlayback(itemId, local.first, local.second) else resolve(itemId, sourceId, exclude).withCheckedUrl()
                val start = startPositionMs ?: playback.resumePositionMs
                _state.update {
                    it.copy(phase = PlaybackPhase.Preparing, playback = playback, job = null, positionMs = start,
                        durationMs = playback.durationMs ?: 0, isLocal = local != null)
                }
                lastPosition = start
                val prefs = trackPreferencesFor(itemId)
                trackPreferences = prefs
                val external = _state.value.externalSubtitles
                engine.load(
                    LoadRequest(
                        url = playback.streamUrl,
                        mimeType = playback.mimeType,
                        startPositionMs = start,
                        title = playback.item.title,
                        subtitle = playback.item.subtitle,
                        artworkUrl = ServerAddress.webUrl(playback.item.images.backdrop ?: playback.item.images.still ?: playback.item.images.poster),
                        tracks = prefs,
                        externalSubtitles = external,
                        selectExternalId = selectedExternalId?.takeIf { id -> external.any { it.id == id } },
                    ),
                )
                startLoop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(phase = PlaybackPhase.Error, error = e.apiError, job = null) }
            }
        }
    }

    /** The server names the address to play, so make sure it is a web address and not, say, a file on this device. */
    private fun Playback.withCheckedUrl(): Playback = copy(
        streamUrl = ServerAddress.webUrl(streamUrl)
            ?: throw ApiException(ApiError(ErrorType.Decoding, title = "The server sent a video address this app won't open.")),
    )

    /**
     * A [Playback] for a finished download. Resume position: the server's if it answers quickly (it may have been
     * watched further on another device), else the last position played on this phone.
     */
    private suspend fun localPlayback(itemId: String, record: DownloadRecord, file: java.io.File): Playback {
        val server = withTimeoutOrNull(RESUME_LOOKUP_MS) { runCatching { repo.resumePosition(itemId) }.getOrNull() }
        return Playback(
            playSessionId = LOCAL_SESSION,
            streamUrl = file.toURI().toString(), // file:/…/Movies/m603-v1.mkv
            mimeType = record.mimeType,
            source = record.source,
            resumePositionMs = server ?: record.positionMs,
            durationMs = record.durationMs,
            item = record.card,
        )
    }

    private suspend fun resolve(itemId: String, sourceId: String?, exclude: List<String>): Playback {
        val profile = deviceProfile()
        var waited = 0L
        repeat(MAX_PLAY_ATTEMPTS) {
            when (val result = repo.play(itemId, profile, config.purpose, sourceId, exclude)) {
                is PlayResult.Ready -> return result.playback
                is PlayResult.Pending -> {
                    var job = result.pending.job
                    val pollMs = result.pending.pollAfterMs.coerceIn(500, 10_000)
                    _state.update { it.copy(phase = PlaybackPhase.Waiting, job = job) }
                    while (!job.status.isTerminal) {
                        if (waited >= config.maxWaitMs) {
                            throw ApiException(ApiError(ErrorType.NoSource, detail = "Still searching after ${config.maxWaitMs / 60_000} min. Try again later or request it."))
                        }
                        delay(pollMs)
                        waited += pollMs
                        job = repo.job(job.jobId)
                        _state.update { it.copy(job = job) }
                    }
                    if (job.status == JobStatus.Failed) {
                        throw ApiException(ApiError(ErrorType.NoSource, detail = job.message ?: "Couldn't find a playable source."))
                    }
                    // Ready: loop and re-POST /v1/play.
                }
            }
        }
        throw ApiException(ApiError(ErrorType.NoSource, detail = "The server kept saying the source wasn't ready."))
    }

    private fun startLoop() {
        loopJob?.cancel()
        loopJob = scope.launch {
            var sinceTick = 0L
            while (isActive) {
                delay(config.positionUpdateMs)
                sinceTick += config.positionUpdateMs
                val pos = engine.positionMs
                if (_state.value.phase in ACTIVE_PHASES) lastPosition = pos
                _state.update {
                    it.copy(
                        positionMs = pos,
                        durationMs = engine.durationMs.takeIf { d -> d > 0 } ?: it.durationMs,
                        bufferedPositionMs = engine.bufferedPositionMs,
                    )
                }
                if (sinceTick >= config.tickIntervalMs) {
                    sinceTick = 0
                    if (engine.isPlaying) report(ProgressEvent.Tick)
                }
            }
        }
    }

    private fun handleFailure(failure: PlaybackFailure) {
        if (failure.subtitleUrl != null) {
            detachSubtitle(failure.subtitleUrl)
            return
        }
        val s = _state.value
        val playback = s.playback
        val itemId = s.itemId ?: return
        val position = engine.positionMs.takeIf { it > 0 } ?: lastPosition
        if (playback != null && !s.isLocal && (failure.isSourceGone || failure.isExpired) && sourceRetries < config.maxSourceRetries) {
            sourceRetries++
            val exclude = if (failure.isSourceGone) (s.excludedSourceIds + playback.source.sourceId).distinct() else s.excludedSourceIds
            resolveAndLoad(itemId, sourceId = null, startPositionMs = position, exclude = exclude)
            return
        }
        loopJob?.cancel()
        val type = if (failure.isSourceGone) ErrorType.SourceGone else if (failure.httpStatus != null) ErrorType.Http else ErrorType.Unknown
        _state.update {
            it.copy(phase = PlaybackPhase.Error, positionMs = position,
                error = ApiError(type, failure.httpStatus, title = "Playback failed", detail = failure.message))
        }
    }

    private fun onEnded() {
        val s = _state.value
        if (s.playback == null || s.phase == PlaybackPhase.Ended) return
        loopJob?.cancel()
        val duration = engine.durationMs.takeIf { it > 0 } ?: s.durationMs
        _state.update { it.copy(phase = PlaybackPhase.Ended, positionMs = duration) }
        report(ProgressEvent.End, positionOverride = duration)
    }

    private fun setPhaseIfActive(phase: PlaybackPhase) {
        if (_state.value.phase in setOf(PlaybackPhase.Preparing, PlaybackPhase.Buffering, PlaybackPhase.Playing, PlaybackPhase.Paused)) {
            _state.update { it.copy(phase = phase) }
        }
    }

    private fun report(event: ProgressEvent, positionOverride: Long? = null) {
        val s = _state.value
        val playback = s.playback ?: return
        val itemId = playback.item.id
        val position = positionOverride ?: engine.positionMs.takeIf { it > 0 } ?: lastPosition
        val duration = engine.durationMs.takeIf { it > 0 } ?: playback.durationMs ?: s.durationMs
        val local = s.isLocal
        backgroundScope.launch {
            withContext(NonCancellable) {
                val sessionId = playback.playSessionId.takeIf { !local }
                val sent = runCatching { repo.reportProgress(itemId, sessionId, position, duration, event) }.isSuccess
                // Downloads remember where you got to, and offline plays are sent later (DownloadSync).
                if (local && event != ProgressEvent.Start) {
                    runCatching { downloads?.savePosition(itemId, position, duration, if (sent) null else event.name) }
                }
            }
        }
    }

    // ---- Controls ----

    /** Warm up [itemId] on the server (`POST /v1/prepare`) so a later [start] of it is instant. Fire and forget. */
    fun prepare(itemId: String) {
        if (released) return
        backgroundScope.launch {
            val profile = runCatching { deviceProfile() }.getOrNull() ?: return@launch
            repo.prepare(itemId, profile, config.purpose)
        }
    }

    fun play() = engine.play()
    fun pause() = engine.pause()
    fun togglePlayPause() = if (engine.isPlaying) engine.pause() else engine.play()
    fun seekTo(positionMs: Long) {
        engine.seekTo(positionMs)
        lastPosition = positionMs
        _state.update { it.copy(positionMs = positionMs) }
    }
    fun seekBy(deltaMs: Long) = seekTo((engine.positionMs + deltaMs).coerceIn(0, engine.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE))

    /** After an error: re-resolve at the last position. */
    fun retry() {
        val s = _state.value
        val itemId = s.itemId ?: return
        sourceRetries = 0
        resolveAndLoad(itemId, null, s.positionMs.takeIf { s.playback != null && it > 0 }, s.excludedSourceIds)
    }

    fun selectAudio(trackId: String) {
        engine.selectAudio(trackId)
        val track = _tracks.value.audio.firstOrNull { it.id == trackId }
        remember { it.copy(audioLanguage = TrackPreferences.normalize(track?.language) ?: it.audioLanguage) }
    }

    /** null = subtitles off. The choice is remembered for this show (or movie). */
    fun selectSubtitle(trackId: String?) {
        engine.selectSubtitle(trackId)
        val track = trackId?.let { id -> _tracks.value.subtitles.firstOrNull { it.id == id } }
        selectedExternalId = track?.externalId
        remember {
            if (trackId == null) it.copy(subtitlesOn = false)
            else it.copy(subtitlesOn = true, subtitleLanguage = TrackPreferences.normalize(track?.language) ?: it.subtitleLanguage)
        }
    }

    /**
     * Side-loads [subtitle] (e.g. a fetched OpenSubtitles SRT): re-prepares the stream at the current position with
     * every attached subtitle and selects this one. It stays attached for the rest of this playback session,
     * including source-gone/expired re-resolves. The language is remembered like a manual subtitle choice.
     * Returns false, and attaches nothing, if the server's address for it isn't a web address.
     */
    fun addExternalSubtitle(added: ExternalSubtitle): Boolean {
        if (released) return true
        val url = ServerAddress.webUrl(added.url) ?: added.url.takeIf { allowDataSubtitles() && it.startsWith("data:") } ?: return false
        val subtitle = added.copy(url = url)
        val s = _state.value
        val list = s.externalSubtitles.filterNot { it.id == subtitle.id } + subtitle
        selectedExternalId = subtitle.id
        _state.update { it.copy(externalSubtitles = list, subtitleError = null) }
        if (s.playback != null && s.phase in ATTACHABLE_PHASES) {
            val position = engine.positionMs.takeIf { it > 0 } ?: lastPosition
            engine.attachSubtitles(list, subtitle.id, position)
        }
        remember { it.copy(subtitlesOn = true, subtitleLanguage = TrackPreferences.normalize(subtitle.language) ?: it.subtitleLanguage) }
        return true
    }

    private fun detachSubtitle(url: String) {
        val s = _state.value
        val failed = s.externalSubtitles.firstOrNull { it.url == url } ?: return
        val list = s.externalSubtitles - failed
        if (selectedExternalId == failed.id) selectedExternalId = null
        _state.update { it.copy(externalSubtitles = list, subtitleError = "Couldn't load ${failed.label.ifBlank { "the subtitles" }}.") }
        if (s.playback != null) {
            val position = engine.positionMs.takeIf { it > 0 } ?: lastPosition
            engine.attachSubtitles(list, selectedExternalId, position)
        }
    }

    fun subtitleErrorShown() = _state.update { it.copy(subtitleError = null) }

    /** Subtitle sync: [deltaMs] added to the current delay (clamped to ±[MAX_SUBTITLE_DELAY_MS]). */
    fun adjustSubtitleDelay(deltaMs: Long) = setSubtitleDelay(_state.value.subtitleDelayMs + deltaMs)

    fun setSubtitleDelay(delayMs: Long) {
        val d = delayMs.coerceIn(-MAX_SUBTITLE_DELAY_MS, MAX_SUBTITLE_DELAY_MS)
        engine.setSubtitleDelayMs(d)
        _state.update { it.copy(subtitleDelayMs = d) }
    }

    private fun remember(transform: (TrackChoice) -> TrackChoice) {
        val memory = trackMemory ?: return
        val itemId = _state.value.itemId ?: return
        val key = TrackMemory.keyFor(itemId)
        backgroundScope.launch {
            withContext(NonCancellable) {
                runCatching { memory.put(key, transform(memory.get(key) ?: TrackChoice())) }
            }
        }
    }

    private suspend fun trackPreferencesFor(itemId: String): ResolvedTrackPreferences {
        val s = settings()
        val remembered = trackMemory?.let { m -> runCatching { m.get(TrackMemory.keyFor(itemId)) }.getOrNull() }
        return TrackPreferences.resolve(remembered, s.preferredAudioLanguage, s.preferredSubtitleLanguage, s.subtitlesEnabled, deviceLanguage)
    }

    /** Sends `stop` with the current position and stops the player (keeps it for reuse). */
    fun stop() {
        val s = _state.value
        if (s.playback != null && s.phase !in setOf(PlaybackPhase.Ended, PlaybackPhase.Error, PlaybackPhase.Idle)) {
            report(ProgressEvent.Stop)
        }
        resolveJob?.cancel()
        loopJob?.cancel()
        engine.stop()
        _state.update { it.copy(phase = PlaybackPhase.Idle) }
    }

    /** [stop] + release the player. The controller can't be used afterwards. */
    fun release() {
        if (released) return
        stop()
        released = true
        engine.setListener(null)
        engine.release()
    }

    companion object {
        const val MAX_SUBTITLE_DELAY_MS = 30_000L
        const val SUBTITLE_DELAY_STEP_MS = 100L
        private const val LOCAL_SESSION = "local"
        private const val RESUME_LOOKUP_MS = 2_500L
        private const val MAX_PLAY_ATTEMPTS = 6
        private val ACTIVE_PHASES = setOf(PlaybackPhase.Playing, PlaybackPhase.Paused, PlaybackPhase.Buffering)
        private val ATTACHABLE_PHASES = setOf(PlaybackPhase.Preparing, PlaybackPhase.Playing, PlaybackPhase.Paused, PlaybackPhase.Buffering, PlaybackPhase.Ended)
    }
}
