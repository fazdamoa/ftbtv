package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.repo.SubtitleRepository
import app.ftbtv.core.data.settings.SettingsStore
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.SubtitleResult
import app.ftbtv.core.player.AutoSubtitles
import app.ftbtv.core.player.ExternalSubtitle
import app.ftbtv.core.player.PlaybackController
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.player.PlaybackState
import app.ftbtv.core.player.TrackLists
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** "Up next" card. [secondsLeft] counts down to auto-play (null = no auto-play, just offer the button). */
@Immutable
data class UpNextUi(val next: Card, val secondsLeft: Int?)

/** "Search online…" (OpenSubtitles) in the subtitle panel. */
@Immutable
data class OnlineSubtitlesUi(
    /** The server has OpenSubtitles (`GET /v1/subtitles/status`); hide "Search online…" otherwise. */
    val available: Boolean = false,
    /** ISO 639-1 language being searched. */
    val language: String = "en",
    /** The language switcher (preferred language first). */
    val languages: List<String> = emptyList(),
    val loading: Boolean = false,
    /** A search finished for [language] (so an empty [results] means "nothing found"). */
    val searched: Boolean = false,
    val results: List<SubtitleResult> = emptyList(),
    /** Inline error (quota reached, unavailable, network). */
    val error: String? = null,
    /** The result being downloaded. */
    val fetchingId: String? = null,
    /** subtitleIds attached to this playback. */
    val attachedIds: Set<String> = emptySet(),
    val downloadsRemaining: Int? = null,
)

@Immutable
data class PlayerUiState(
    val playback: PlaybackState = PlaybackState(),
    val tracks: TrackLists = TrackLists(),
    val online: OnlineSubtitlesUi = OnlineSubtitlesUi(),
    /** Apply with `VideoSurface(subtitleStyle = …)`. */
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    /** Shown from the end credits (or the last [PlayerViewModel.UP_NEXT_LEAD_MS]) of an episode and after it ends. */
    val upNext: UpNextUi? = null,
    val requestJob: Job? = null,
    val message: String? = null,
)

/**
 * Wraps [PlaybackController] for one player screen. Render [player] with `VideoSurface`, overlay from [state].
 * Handles "Up next" for an episode with `next`:
 * - [PREPARE_LEAD_MS] before the end, asks the server to get the next episode ready (`POST /v1/prepare`), so it starts
 *   at once.
 * - When the end credits start (`Playback.creditsMs`, when the server knows it) or, without a marker, [AUTOPLAY_SECONDS] before
 *   the end, counts down [AUTOPLAY_SECONDS] (held while paused) and plays the next episode. Seeking back out of the
 *   credits cancels it. With auto-play off, the card just offers the button.
 * - Otherwise the card (no countdown) shows in the last [UP_NEXT_LEAD_MS] and after the end.
 *
 * Online subtitles: [searchOnlineSubtitles] / [pickOnlineSubtitle] (fetch → side-load at the current position). With
 * "Download subtitles automatically" on, it fetches the best match once per item after playback starts when subtitles
 * are on and no embedded track in the preferred language exists (see [AutoSubtitles]).
 */
class PlayerViewModel(
    itemId: String,
    sourceId: String?,
    startPositionMs: Long?,
    controllerFactory: (kotlinx.coroutines.CoroutineScope) -> PlaybackController,
    private val playbackRepo: PlaybackRepository,
    private val settings: SettingsStore,
    private val subtitles: SubtitleRepository? = null,
) : ViewModel() {

    val controller: PlaybackController = controllerFactory(viewModelScope)

    /** For `VideoSurface(player = vm.player)`. */
    val player: Player? get() = controller.player

    private val upNext = MutableStateFlow<UpNextUi?>(null)
    private val extra = MutableStateFlow(PlayerUiState())
    private val online = MutableStateFlow(OnlineSubtitlesUi())
    private var countdownJob: kotlinx.coroutines.Job? = null
    private var dismissedFor: String? = null
    private var preparedFor: String? = null
    private var searchJob: kotlinx.coroutines.Job? = null
    private var autoTriedFor: String? = null

    val state: StateFlow<PlayerUiState> = combine(controller.state, controller.tracks, upNext, extra, combine(online, settings.settings) { o, s -> o to s.subtitleStyle }) { p, t, u, e, os ->
        val attached = p.externalSubtitles.map { it.id }.toSet()
        e.copy(playback = p, tracks = t, upNext = u, online = os.first.copy(attachedIds = attached), subtitleStyle = os.second)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PlayerUiState())

    init {
        controller.state.map { it.phase to it.positionMs }.distinctUntilChanged().onEach { onProgress() }.launchIn(viewModelScope)
        controller.state.map { it.subtitleError }.distinctUntilChanged().onEach { err ->
            if (err != null) { extra.update { it.copy(message = err) }; controller.subtitleErrorShown() }
        }.launchIn(viewModelScope)
        combine(controller.state.map { it.phase to it.itemId }.distinctUntilChanged(), controller.tracks) { a, b -> a to b }
            .onEach { (pi, tracks) -> maybeAutoFetch(pi.first, pi.second, tracks) }
            .launchIn(viewModelScope)
        controller.start(itemId, sourceId, startPositionMs)
        val preferred = preferredSubtitleLanguage()
        online.update { it.copy(language = preferred, languages = languageChoices(preferred)) }
        subtitles?.let { repo ->
            viewModelScope.launch {
                val st = runCatching { repo.status() }.getOrNull()
                online.update { it.copy(available = st?.enabled == true, downloadsRemaining = st?.downloadsRemaining) }
            }
        }
    }

    // ---- Online subtitles (OpenSubtitles)

    private fun preferredSubtitleLanguage(): String =
        AutoSubtitles.iso1(settings.current.preferredSubtitleLanguage)
            ?: controller.trackPreferences?.textLanguages?.firstOrNull()?.let(AutoSubtitles::iso1)
            ?: AutoSubtitles.iso1(settings.current.preferredAudioLanguage)
            ?: AutoSubtitles.iso1(java.util.Locale.getDefault().language)
            ?: "en"

    private fun languageChoices(preferred: String): List<String> = (listOf(preferred) + COMMON_SUBTITLE_LANGUAGES).distinct().take(8)

    /** Search OpenSubtitles for the current item in [language] (default: the current/preferred language). */
    fun searchOnlineSubtitles(language: String? = null) {
        val repo = subtitles ?: return
        val itemId = controller.state.value.playback?.item?.id ?: controller.state.value.itemId ?: return
        val lang = language ?: online.value.language
        searchJob?.cancel()
        online.update { it.copy(language = lang, languages = if (lang in it.languages) it.languages else languageChoices(lang), loading = true, error = null, results = emptyList(), searched = false) }
        searchJob = viewModelScope.launch {
            try {
                val results = repo.search(itemId, controller.state.value.playback?.playSessionId, listOf(lang))
                online.update { it.copy(loading = false, searched = true, results = results) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                online.update { it.copy(loading = false, searched = true, error = e.apiError.userMessage) }
            }
        }
    }

    /** Downloads [result] and side-loads it at the current position. [onDone] runs after it's attached (e.g. close the panel). */
    fun pickOnlineSubtitle(result: SubtitleResult, onDone: () -> Unit = {}) {
        val repo = subtitles ?: return
        val itemId = controller.state.value.playback?.item?.id ?: controller.state.value.itemId ?: return
        if (online.value.fetchingId != null) return
        online.update { it.copy(fetchingId = result.subtitleId, error = null) }
        viewModelScope.launch {
            try {
                val file = repo.fetch(result.subtitleId, itemId)
                val added = controller.addExternalSubtitle(
                    ExternalSubtitle(result.subtitleId, file.url, file.mimeType, file.language, file.label.ifBlank { result.label }),
                )
                if (!added) {
                    online.update { it.copy(fetchingId = null, error = "The server sent a subtitle address this app won't open.") }
                    return@launch
                }
                online.update { it.copy(fetchingId = null, downloadsRemaining = it.downloadsRemaining?.minus(1)?.coerceAtLeast(0)) }
                extra.update { it.copy(message = "${file.label.ifBlank { "Subtitles" }} added") }
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                online.update { it.copy(fetchingId = null, error = e.apiError.userMessage) }
            }
        }
    }

    private fun maybeAutoFetch(phase: PlaybackPhase, itemId: String?, tracks: TrackLists) {
        val repo = subtitles ?: return
        if (phase != PlaybackPhase.Playing || itemId == null || autoTriedFor == itemId) return
        if (!settings.current.autoDownloadSubtitles) return
        if (tracks.audio.isEmpty() && tracks.video.isEmpty()) return
        autoTriedFor = itemId
        viewModelScope.launch {
            val enabled = runCatching { repo.enabled() }.getOrDefault(false)
            val language = AutoSubtitles.languageToFetch(true, enabled, false, controller.trackPreferences, controller.tracks.value) ?: return@launch
            try {
                val playback = controller.state.value.playback ?: return@launch
                val best = AutoSubtitles.best(repo.search(playback.item.id, playback.playSessionId, listOf(language)), language) ?: return@launch
                val file = repo.fetch(best.subtitleId, playback.item.id)
                if (controller.state.value.itemId != itemId) return@launch
                val added = controller.addExternalSubtitle(ExternalSubtitle(best.subtitleId, file.url, file.mimeType, file.language, file.label.ifBlank { best.label }))
                if (added) extra.update { it.copy(message = "Downloaded ${file.label.ifBlank { "subtitles" }}") }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Auto mode is best-effort: stay quiet; the panel still offers a manual search.
            }
        }
    }

    fun setSubtitleStyle(style: SubtitleStyle) {
        viewModelScope.launch { settings.update { it.copy(subtitleStyle = style) } }
    }

    private fun onProgress() {
        val s = controller.state.value
        val playback = s.playback
        val next = playback?.next ?: run { cancelCountdown(); upNext.value = null; return }
        val active = s.phase == PlaybackPhase.Playing || s.phase == PlaybackPhase.Paused || s.phase == PlaybackPhase.Buffering
        val remaining = if (s.durationMs > 0) s.durationMs - s.positionMs else Long.MAX_VALUE
        if (preparedFor != playback.playSessionId && active && remaining <= PREPARE_LEAD_MS) {
            preparedFor = playback.playSessionId
            controller.prepare(next.id)
        }
        if (dismissedFor == playback.playSessionId) return
        val countdownLead = countdownLeadMs(playback.creditsMs, s.durationMs)
        when {
            s.phase == PlaybackPhase.Ended -> if (countdownJob == null) startCountdown(next)
            active && remaining <= countdownLead -> if (countdownJob == null) startCountdown(next)
            active && remaining <= UP_NEXT_LEAD_MS -> {
                cancelCountdown() // sought back out of the credits
                if (upNext.value == null || upNext.value?.secondsLeft != null) upNext.value = UpNextUi(next, null)
            }
            active || s.phase == PlaybackPhase.Preparing -> { cancelCountdown(); upNext.value = null }
            else -> if (countdownJob == null) upNext.value = null
        }
    }

    private fun cancelCountdown() {
        countdownJob?.cancel(); countdownJob = null
    }

    private fun startCountdown(next: Card) {
        if (!settings.current.autoplayNext) {
            upNext.value = UpNextUi(next, null)
            return
        }
        countdownJob = viewModelScope.launch {
            var left = AUTOPLAY_SECONDS
            while (left > 0) {
                upNext.value = UpNextUi(next, left)
                delay(1000)
                if (controller.state.value.phase != PlaybackPhase.Paused) left--
            }
            playNext()
        }
    }

    fun togglePlayPause() = controller.togglePlayPause()
    fun play() = controller.play()
    fun pause() = controller.pause()
    fun seekTo(positionMs: Long) = controller.seekTo(positionMs)
    fun seekBy(deltaMs: Long) = controller.seekBy(deltaMs)
    fun selectAudio(trackId: String) = controller.selectAudio(trackId)
    fun selectSubtitle(trackId: String?) = controller.selectSubtitle(trackId)
    fun retry() = controller.retry()
    fun startOver() = controller.seekTo(0)

    /** Subtitle sync: positive = later. Reset for every new item. */
    fun adjustSubtitleDelay(deltaMs: Long) = controller.adjustSubtitleDelay(deltaMs)
    fun resetSubtitleDelay() = controller.setSubtitleDelay(0)

    /** Play the next episode now (from the Up next card or when the countdown ends). */
    fun playNext() {
        val next = upNext.value?.next ?: controller.state.value.playback?.next ?: return
        countdownJob?.cancel(); countdownJob = null
        upNext.value = null
        dismissedFor = null
        searchJob?.cancel()
        online.update { it.copy(results = emptyList(), searched = false, loading = false, error = null, fetchingId = null) }
        controller.start(next.id)
    }

    /** Hide Up next / cancel auto-play for this episode. */
    fun dismissUpNext() {
        countdownJob?.cancel(); countdownJob = null
        upNext.value = null
        dismissedFor = controller.state.value.playback?.playSessionId
    }

    /** For a `no_source` error: request the item in the background. */
    fun request() {
        val itemId = controller.state.value.itemId ?: return
        viewModelScope.launch {
            try {
                val job = playbackRepo.createRequest(itemId)
                extra.update { it.copy(requestJob = job, message = "Requested. We'll fetch it in the background.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                extra.update { it.copy(message = e.apiError.userMessage) }
            }
        }
    }

    fun messageShown() = extra.update { it.copy(message = null) }

    /** Call from the UI's ON_STOP (app backgrounded) to pause and save progress. */
    fun onBackground() = controller.pause()

    override fun onCleared() {
        controller.release()
    }

    companion object {
        const val AUTOPLAY_SECONDS = 10
        const val UP_NEXT_LEAD_MS = 30_000L

        /** Ask the server to get the next episode ready this long before the end. */
        const val PREPARE_LEAD_MS = 5 * 60_000L

        /** Credits markers outside this range (relative to the file) are ignored as implausible. */
        private const val MIN_CREDITS_MS = 5_000L
        private const val MAX_CREDITS_FRACTION = 0.3

        /** How long before the end the auto-play countdown starts: at the end credits when known, else so it ends with the file. */
        fun countdownLeadMs(creditsMs: Long?, durationMs: Long): Long {
            val fallback = AUTOPLAY_SECONDS * 1_000L
            if (creditsMs == null || durationMs <= 0) return fallback
            if (creditsMs < MIN_CREDITS_MS || creditsMs > durationMs * MAX_CREDITS_FRACTION) return fallback
            return maxOf(creditsMs, fallback)
        }

        /** The language switcher in "Search online…" (after the preferred language). */
        val COMMON_SUBTITLE_LANGUAGES = listOf("en", "es", "fr", "de", "it", "pt", "nl", "sv")
    }
}
