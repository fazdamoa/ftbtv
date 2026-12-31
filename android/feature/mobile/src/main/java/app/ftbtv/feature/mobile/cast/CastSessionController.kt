package app.ftbtv.feature.mobile.cast

import app.ftbtv.core.data.api.ApiError
import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Images
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.MimeTypes
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.ProgressEvent
import app.ftbtv.core.player.CastController
import app.ftbtv.core.player.CastState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CastPhase {
    Idle,

    /** `POST /v1/play` (purpose cast) in flight. */
    Resolving,

    /** 202: the server is finding/adding a Chromecast-compatible release; [CastPlaybackState.job] has progress. */
    Waiting,

    /** Load sent to the receiver. */
    Loading,
    Buffering,
    Playing,
    Paused,
    Ended,
    Error,
}

/** Where to continue on the phone after casting stops ("Play on this phone", or the session dropped). */
data class Handoff(val itemId: String, val positionMs: Long)

data class CastPlaybackState(
    val phase: CastPhase = CastPhase.Idle,
    val deviceName: String? = null,
    val itemId: String? = null,
    /** For the mini/expanded controller. From `Playback.item`, or from the receiver's metadata after a re-attach. */
    val item: Card? = null,
    val playback: Playback? = null,
    val job: Job? = null,
    val error: ApiError? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** Set when a session ended while something was playing; the UI may offer "Continue on this phone". */
    val disconnectedHandoff: Handoff? = null,
    val requestJob: Job? = null,
    val message: String? = null,
) {
    /** Something is (being) cast: show the mini controller. */
    val active: Boolean get() = phase != CastPhase.Idle
    val isPlaying: Boolean get() = phase == CastPhase.Playing
    val canRequest: Boolean get() = phase == CastPhase.Error && error?.type == ErrorType.NoSource
    val progress: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/** The phone UI's view of Cast: [CastController] plus rich state for the mini and expanded controllers. */
interface MobileCastController : CastController {
    val playback: StateFlow<CastPlaybackState>

    /** [castItem] waits for a connection if none: true while such a request is pending (show the route chooser). */
    val pendingItemId: String?
    fun togglePlayPause()
    fun seekBy(deltaMs: Long)

    /** After `no_source`: request the item in the background. */
    fun request()
    fun retry()

    /** Stops casting and returns where to continue playing on the phone. */
    fun handOffToLocal(): Handoff?
    fun clearDisconnectedHandoff()
    fun messageShown()
    fun cancelPending()
}

/**
 * Cast sender logic: `POST /v1/play` with `purpose = cast` (the server picks a release a Chromecast plays directly),
 * 202 → poll the job → re-POST, `no_source` → error with "Request". Loads `streamUrl` with `contentType = mimeType`
 * and the resume position, then reads the remote position every second and reports progress `start`, `tick` (every
 * 10 s while playing), `pause`, `stop` and `end`, like the local [app.ftbtv.core.player.PlaybackController].
 * If the receiver fails to play a source it retries once with `excludeSourceIds`.
 *
 * Main-thread only. [scope] is app-lifetime (casting outlives screens).
 */
class CastSessionController(
    private val remote: CastRemote,
    private val repo: PlaybackRepository,
    private val deviceProfile: suspend () -> DeviceProfile,
    private val scope: CoroutineScope,
    private val config: Config = Config(),
) : MobileCastController {

    data class Config(
        val positionUpdateMs: Long = 1_000,
        val tickIntervalMs: Long = 10_000,
        val maxWaitMs: Long = 10 * 60_000,
        val maxSourceRetries: Int = 1,
    )

    private data class Pending(val itemId: String, val startPositionMs: Long?, val sourceId: String?)

    private val _state = MutableStateFlow<CastState>(remote.connection.value)
    override val state: StateFlow<CastState> = _state.asStateFlow()

    private val _playback = MutableStateFlow(CastPlaybackState())
    override val playback: StateFlow<CastPlaybackState> = _playback.asStateFlow()

    private var pending: Pending? = null
    override val pendingItemId: String? get() = pending?.itemId

    private var resolveJob: CoroutineJob? = null
    private var loopJob: CoroutineJob? = null
    private var startedSent = false
    private var sawRemoteActivity = false
    private var sourceRetries = 0
    private var excluded = emptyList<String>()
    private var lastPosition = 0L

    /** What progress reports are for; set on load or when adopting a session the app re-attached to. */
    private var reportItemId: String? = null
    private var reportSessionId: String? = null

    init {
        remote.connection.onEach(::onConnection).launchIn(scope)
        remote.playerState.onEach(::onRemoteState).launchIn(scope)
        remote.attachedMedia.onEach { adopt() }.launchIn(scope)
    }

    // ------------------------------------------------------------------ CastController

    override fun castItem(itemId: String, startPositionMs: Long?, sourceId: String?) {
        if (_state.value !is CastState.Connected) {
            pending = Pending(itemId, startPositionMs, sourceId)
            return
        }
        pending = null
        start(itemId, startPositionMs, sourceId)
    }

    override fun pause() = remote.pause()
    override fun resume() = remote.play()

    override fun seekTo(positionMs: Long) {
        val p = positionMs.coerceAtLeast(0)
        remote.seekTo(p)
        lastPosition = p
        _playback.update { it.copy(positionMs = p) }
    }

    override fun stopCasting() {
        report(ProgressEvent.Stop)
        cancelJobs()
        resetReporting()
        remote.stopMedia()
        remote.endSession()
        _playback.update { CastPlaybackState(deviceName = it.deviceName) }
    }

    // ------------------------------------------------------------------ MobileCastController

    override fun togglePlayPause() {
        when (_playback.value.phase) {
            CastPhase.Playing, CastPhase.Buffering -> remote.pause()
            CastPhase.Paused -> remote.play()
            CastPhase.Ended -> _playback.value.itemId?.let { start(it, 0, null) }
            else -> Unit
        }
    }

    override fun seekBy(deltaMs: Long) {
        val d = remote.durationMs.takeIf { it > 0 } ?: _playback.value.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekTo((currentPosition() + deltaMs).coerceIn(0, d))
    }

    override fun request() {
        val itemId = _playback.value.itemId ?: return
        scope.launch {
            try {
                val job = repo.createRequest(itemId)
                _playback.update { it.copy(requestJob = job, message = "Requested. We'll fetch it in the background.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _playback.update { it.copy(message = e.apiError.userMessage) }
            }
        }
    }

    override fun retry() {
        val s = _playback.value
        val itemId = s.itemId ?: return
        sourceRetries = 0
        resolveAndLoad(itemId, s.positionMs.takeIf { s.playback != null && it > 0 }, null)
    }

    override fun handOffToLocal(): Handoff? {
        val s = _playback.value
        val itemId = s.itemId ?: return null
        val handoff = Handoff(itemId, if (s.phase == CastPhase.Ended) 0 else currentPosition())
        stopCasting()
        return handoff
    }

    override fun clearDisconnectedHandoff() = _playback.update { it.copy(disconnectedHandoff = null) }
    override fun messageShown() = _playback.update { it.copy(message = null) }
    override fun cancelPending() { pending = null }

    // ------------------------------------------------------------------ internals

    private fun start(itemId: String, startPositionMs: Long?, sourceId: String?) {
        if (_playback.value.active && _playback.value.phase != CastPhase.Error) report(ProgressEvent.Stop)
        sourceRetries = 0
        excluded = emptyList()
        _playback.update {
            CastPlaybackState(phase = CastPhase.Resolving, deviceName = it.deviceName, itemId = itemId, item = it.item?.takeIf { c -> c.id == itemId })
        }
        resolveAndLoad(itemId, startPositionMs, sourceId)
    }

    private fun resolveAndLoad(itemId: String, startPositionMs: Long?, sourceId: String?) {
        cancelJobs()
        resetReporting()
        resolveJob = scope.launch {
            try {
                _playback.update { it.copy(phase = CastPhase.Resolving, itemId = itemId, error = null, job = null) }
                val playback = resolve(itemId, sourceId)
                val start = startPositionMs ?: playback.resumePositionMs
                lastPosition = start
                reportItemId = playback.item.id
                reportSessionId = playback.playSessionId
                _playback.update {
                    it.copy(phase = CastPhase.Loading, itemId = playback.item.id, item = playback.item, playback = playback, job = null,
                        positionMs = start, durationMs = playback.durationMs ?: 0)
                }
                remote.load(mediaFor(playback, start))
                startLoop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _playback.update { it.copy(phase = CastPhase.Error, error = e.apiError, job = null) }
            }
        }
    }

    private suspend fun resolve(itemId: String, sourceId: String?): Playback {
        val profile = deviceProfile()
        var waited = 0L
        repeat(MAX_PLAY_ATTEMPTS) {
            when (val r = repo.play(itemId, profile, PlayPurpose.Cast, sourceId, excluded)) {
                is PlayResult.Ready -> return r.playback
                is PlayResult.Pending -> {
                    var job = r.pending.job
                    val pollMs = r.pending.pollAfterMs.coerceIn(500, 10_000)
                    _playback.update { it.copy(phase = CastPhase.Waiting, job = job) }
                    while (!job.status.isTerminal) {
                        if (waited >= config.maxWaitMs) {
                            throw ApiException(ApiError(ErrorType.NoSource, detail = "Still searching after ${config.maxWaitMs / 60_000} min. Try again later or request it."))
                        }
                        delay(pollMs)
                        waited += pollMs
                        job = repo.job(job.jobId)
                        _playback.update { it.copy(job = job) }
                    }
                    if (job.status == JobStatus.Failed) {
                        throw ApiException(ApiError(ErrorType.NoSource, detail = job.message ?: "Couldn't find a release your Cast device can play."))
                    }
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
                val phase = _playback.value.phase
                if (phase in REMOTE_ACTIVE) {
                    val pos = remote.positionMs
                    if (pos > 0 || phase == CastPhase.Playing) lastPosition = pos
                    _playback.update { it.copy(positionMs = lastPosition, durationMs = remote.durationMs.takeIf { d -> d > 0 } ?: it.durationMs) }
                }
                if (sinceTick >= config.tickIntervalMs) {
                    sinceTick = 0
                    if (_playback.value.phase == CastPhase.Playing) report(ProgressEvent.Tick)
                }
            }
        }
    }

    private fun onConnection(c: CastState) {
        val was = _state.value
        _state.value = c
        when {
            c is CastState.Connected -> {
                _playback.update { it.copy(deviceName = c.deviceName) }
                pending?.let { p -> pending = null; start(p.itemId, p.startPositionMs, p.sourceId) }
                adopt()
            }
            was is CastState.Connected -> {
                // Session ended (user disconnected, receiver stopped, network loss).
                val s = _playback.value
                val handoff = s.itemId?.takeIf { s.phase in REMOTE_ACTIVE || s.phase == CastPhase.Loading }?.let { Handoff(it, currentPosition()) }
                report(ProgressEvent.Stop)
                cancelJobs()
                resetReporting()
                _playback.value = CastPlaybackState(disconnectedHandoff = handoff)
            }
        }
    }

    /** Re-attached to a session that's already playing our media (e.g. the app was restarted): keep reporting. */
    private fun adopt() {
        val media = remote.attachedMedia.value ?: return
        if (_state.value !is CastState.Connected || _playback.value.phase != CastPhase.Idle || media.itemId == null) return
        reportItemId = media.itemId
        reportSessionId = media.playSessionId
        startedSent = true
        sawRemoteActivity = true
        val item = Card(
            id = media.itemId, kind = ItemIds.kindOf(media.itemId), title = media.title ?: "",
            subtitle = media.subtitle, images = Images(poster = media.image),
        )
        _playback.update {
            it.copy(phase = phaseFor(remote.playerState.value) ?: CastPhase.Paused, itemId = media.itemId, item = item,
                positionMs = remote.positionMs, durationMs = remote.durationMs)
        }
        startLoop()
    }

    private fun onRemoteState(r: RemotePlayerState) {
        val s = _playback.value
        if (reportItemId == null || s.phase !in REMOTE_ACTIVE + CastPhase.Loading) return
        when (r) {
            RemotePlayerState.Playing -> {
                sawRemoteActivity = true
                _playback.update { it.copy(phase = CastPhase.Playing) }
                if (!startedSent) {
                    startedSent = true
                    report(ProgressEvent.Start)
                }
            }
            RemotePlayerState.Paused -> {
                sawRemoteActivity = true
                _playback.update { it.copy(phase = CastPhase.Paused) }
                if (s.phase == CastPhase.Playing) report(ProgressEvent.Pause)
            }
            RemotePlayerState.Loading, RemotePlayerState.Buffering -> {
                sawRemoteActivity = true
                if (s.phase != CastPhase.Loading) _playback.update { it.copy(phase = CastPhase.Buffering) }
            }
            RemotePlayerState.Ended -> {
                val duration = remote.durationMs.takeIf { it > 0 } ?: s.durationMs
                report(ProgressEvent.End, positionOverride = duration)
                loopJob?.cancel()
                resetReporting()
                _playback.update { it.copy(phase = CastPhase.Ended, positionMs = duration) }
            }
            RemotePlayerState.Error -> onRemoteError()
            RemotePlayerState.Idle -> if (sawRemoteActivity) {
                // Stopped from the TV remote / another sender.
                report(ProgressEvent.Stop)
                cancelJobs()
                resetReporting()
                _playback.update { CastPlaybackState(deviceName = it.deviceName) }
            }
        }
    }

    private fun onRemoteError() {
        val s = _playback.value
        val playback = s.playback
        val itemId = s.itemId ?: return
        val position = currentPosition()
        if (playback != null && sourceRetries < config.maxSourceRetries) {
            sourceRetries++
            excluded = (excluded + playback.source.sourceId).distinct()
            resolveAndLoad(itemId, position, null)
            return
        }
        cancelJobs()
        resetReporting()
        _playback.update {
            it.copy(phase = CastPhase.Error, positionMs = position,
                error = ApiError(ErrorType.Unknown, title = "Your Cast device couldn't play this", detail = "Try another version, or play it on this phone."))
        }
    }

    private fun report(event: ProgressEvent, positionOverride: Long? = null) {
        val itemId = reportItemId ?: return
        val sessionId = reportSessionId
        val s = _playback.value
        val position = positionOverride ?: currentPosition()
        val duration = remote.durationMs.takeIf { it > 0 } ?: s.playback?.durationMs ?: s.durationMs
        scope.launch {
            withContext(NonCancellable) {
                runCatching { repo.reportProgress(itemId, sessionId, position, duration, event) }
            }
        }
    }

    private fun currentPosition(): Long {
        val phase = _playback.value.phase
        return if (phase in REMOTE_ACTIVE) remote.positionMs.takeIf { it > 0 } ?: lastPosition else lastPosition
    }

    private fun cancelJobs() {
        resolveJob?.cancel()
        loopJob?.cancel()
    }

    private fun resetReporting() {
        reportItemId = null
        reportSessionId = null
        startedSent = false
        sawRemoteActivity = false
    }

    companion object {
        private const val MAX_PLAY_ATTEMPTS = 6
        private val REMOTE_ACTIVE = setOf(CastPhase.Playing, CastPhase.Paused, CastPhase.Buffering)

        fun phaseFor(r: RemotePlayerState): CastPhase? = when (r) {
            RemotePlayerState.Playing -> CastPhase.Playing
            RemotePlayerState.Paused -> CastPhase.Paused
            RemotePlayerState.Loading, RemotePlayerState.Buffering -> CastPhase.Buffering
            else -> null
        }

        /** The load request for [playback], starting at [startPositionMs]. */
        fun mediaFor(playback: Playback, startPositionMs: Long): CastMedia {
            val item = playback.item
            val images = listOfNotNull(item.images.poster, item.images.backdrop ?: item.images.still).mapNotNull(ServerAddress::webUrl).distinct()
            return CastMedia(
                url = ServerAddress.webUrl(playback.streamUrl)
                    ?: throw ApiException(ApiError(ErrorType.Decoding, title = "The server sent a video address this app won't open.")),
                contentType = playback.mimeType ?: MimeTypes.MP4,
                title = item.title,
                subtitle = item.subtitle,
                images = images,
                isEpisode = item.kind == ItemKind.Episode,
                startPositionMs = startPositionMs,
                durationMs = playback.durationMs,
                itemId = item.id,
                playSessionId = playback.playSessionId,
            )
        }
    }
}
