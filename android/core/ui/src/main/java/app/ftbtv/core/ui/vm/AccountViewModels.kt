package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.data.ProjectLinks
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.data.auth.SignOutReason
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.repo.AppRepository
import app.ftbtv.core.data.repo.AuthRepository
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.repo.SubtitleRepository
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.SettingsStore
import app.ftbtv.core.data.update.AppUpdater
import app.ftbtv.core.data.update.UpdateProgress
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.Quality
import app.ftbtv.core.model.Session
import app.ftbtv.core.model.User
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ Requests / jobs

@Immutable
data class RequestsUiState(val loading: Boolean = true, val jobs: List<Job> = emptyList(), val error: String? = null)

/** `GET /v1/requests`; polls every 5 s while any job is still running. */
class RequestsViewModel(private val playback: PlaybackRepository, private val pollMs: Long = 5_000) : ViewModel() {
    private val _state = MutableStateFlow(RequestsUiState())
    val state: StateFlow<RequestsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            while (isActive) {
                load()
                val running = _state.value.jobs.any { !it.status.isTerminal }
                delay(if (running) pollMs else pollMs * 6)
            }
        }
    }

    fun refresh() { viewModelScope.launch { load() } }

    fun request(itemId: String) {
        viewModelScope.launch {
            try {
                playback.createRequest(itemId)
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.apiError.userMessage) }
            }
        }
    }

    private suspend fun load() {
        try {
            _state.value = RequestsUiState(false, playback.requests())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _state.update { it.copy(loading = false, error = e.apiError.userMessage) }
        }
    }
}

// ------------------------------------------------------------------ Settings

sealed interface UpdateCheck {
    data object Idle : UpdateCheck
    data object Checking : UpdateCheck
    data object UpToDate : UpdateCheck
    /** A newer release; installing it downloads it in the app ([SettingsUiState.install]). */
    data class Available(val release: AppRelease) : UpdateCheck
    data class Failed(val message: String) : UpdateCheck
}

@Immutable
data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val user: User? = null,
    val sessions: List<Session> = emptyList(),
    val sessionsLoading: Boolean = false,
    val update: UpdateCheck = UpdateCheck.Idle,
    /** The in-app download/install of [UpdateCheck.Available] (kept while you're away from Settings). */
    val install: UpdateProgress = UpdateProgress.Idle,
    /** "1.0.0 (1)" */
    val appVersion: String = "",
    /** Debug builds: show the Demo mode switch. */
    val demoAvailable: Boolean = false,
    /** Detected device profile (for a "Playback info"/diagnostics section). */
    val deviceProfile: DeviceProfile? = null,
    val message: String? = null,
    /** Server has OpenSubtitles (null = not known yet). */
    val onlineSubtitles: Boolean? = null,
    /** The project's source code and its releases page, if compiled in ([ProjectLinks]). Never from the server. */
    val sourceUrl: String? = null,
    val releasesUrl: String? = null,
    /** Admins: the invite dialog (null = closed). */
    val invite: InviteUi? = null,
)

@Immutable
data class InviteUi(
    val busy: Boolean = true,
    val code: String? = null,
    /** ISO-8601 */
    val expiresAt: String? = null,
    val error: String? = null,
    /** Public link that always serves the newest APK. */
    val installUrl: String = "",
    /** What the new person types as the server address on first start. */
    val serverAddress: String = "",
)

/**
 * Default quality, playback toggles, demo mode, sessions (list/revoke), sign out, app version and update check
 * (`GET /v1/app/update?versionCode=`). The server address is changed with [ServerSetupViewModel].
 */
class SettingsViewModel(
    private val store: SettingsStore,
    private val auth: AuthRepository,
    private val app: AppRepository,
    private val catalog: CatalogRepository,
    private val buildInfo: BuildInfo,
    private val deviceProfile: suspend () -> DeviceProfile,
    private val subtitles: SubtitleRepository? = null,
    private val updater: AppUpdater? = null,
) : ViewModel() {

    private val local = MutableStateFlow(
        SettingsUiState(appVersion = "${buildInfo.versionName} (${buildInfo.versionCode})", demoAvailable = buildInfo.debug,
            sourceUrl = ProjectLinks(buildInfo.repoUrl).repo, releasesUrl = ProjectLinks(buildInfo.repoUrl).releases),
    )

    val state: StateFlow<SettingsUiState> =
        combine(local, store.settings, auth.authState, updater?.state ?: flowOf(UpdateProgress.Idle)) { l, s, a, i ->
            l.copy(settings = s, user = (a as? AuthState.SignedIn)?.user, install = i)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, local.value)

    init {
        loadSessions()
        if (updater != null && updater.state.value == UpdateProgress.Idle) checkForUpdate()
        viewModelScope.launch { runCatching { deviceProfile() }.onSuccess { p -> local.update { it.copy(deviceProfile = p) } } }
        subtitles?.let { repo -> viewModelScope.launch { runCatching { repo.enabled() }.onSuccess { on -> local.update { it.copy(onlineSubtitles = on) } } } }
    }

    fun setQuality(q: Quality?) = save { it.copy(quality = q) }
    fun setAutoplayNext(on: Boolean) = save { it.copy(autoplayNext = on) }
    fun setAudioPassthrough(on: Boolean) = save { it.copy(audioPassthrough = on) }
    fun setTunneling(on: Boolean) = save { it.copy(tunneling = on) }
    fun setSubtitlesEnabled(on: Boolean) = save { it.copy(subtitlesEnabled = on) }
    fun setSubtitleStyle(style: SubtitleStyle) = save { it.copy(subtitleStyle = style) }
    fun setAutoDownloadSubtitles(on: Boolean) = save { it.copy(autoDownloadSubtitles = on) }

    /** Admins: makes a 7-day, one-account invite code and opens the dialog with it. */
    fun createInvite() {
        if (local.value.invite?.busy == true) return
        val server = store.current.serverUrl
        val base = InviteUi(busy = true, installUrl = "$server/install", serverAddress = ServerAddress.display(server))
        local.update { it.copy(invite = base) }
        viewModelScope.launch {
            val result = runCatching { auth.createInvite(7) }
            local.update { s ->
                s.copy(
                    invite = result.fold(
                        { r -> base.copy(busy = false, code = r.code, expiresAt = r.expiresAt) },
                        { e -> base.copy(busy = false, error = e.apiError.userMessage) },
                    ),
                )
            }
        }
    }

    fun dismissInvite() = local.update { it.copy(invite = null) }
    fun setMatchFrameRate(on: Boolean) = save { it.copy(matchFrameRate = on) }

    /** Download defaults: [height] null = best for the screen; [sizeGb] 0 = no limit. */
    fun setDownloadMaxHeight(height: Int?) = save { it.copy(downloadMaxHeight = height) }
    fun setDownloadMaxSizeGb(sizeGb: Int) = save { it.copy(downloadMaxSizeGb = sizeGb) }
    fun setDownloadWifiOnly(on: Boolean) = save { it.copy(downloadWifiOnly = on) }

    /** ISO 639 code or null = device language. */
    fun setPreferredAudioLanguage(code: String?) = save { it.copy(preferredAudioLanguage = code?.ifBlank { null }) }
    fun setPreferredSubtitleLanguage(code: String?) = save { it.copy(preferredSubtitleLanguage = code?.ifBlank { null }) }

    /** Debug builds only. Switching mode signs out; turning it on signs straight into the demo account. */
    fun setDemoMode(on: Boolean) {
        if (!buildInfo.debug) return
        viewModelScope.launch {
            auth.signOut(SignOutReason.UserRequested)
            store.update { it.copy(demoMode = on) }
            catalog.clearCaches()
            if (on) runCatching { auth.login("demo", "demo") }
        }
    }

    fun loadSessions() {
        local.update { it.copy(sessionsLoading = true) }
        viewModelScope.launch {
            try {
                val list = auth.sessions()
                local.update { it.copy(sessions = list.sortedByDescending { s -> s.current }, sessionsLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(sessionsLoading = false, message = e.apiError.userMessage) }
            }
        }
    }

    fun revokeSession(sessionId: String) {
        viewModelScope.launch {
            try {
                auth.revokeSession(sessionId)
                local.update { it.copy(sessions = it.sessions.filterNot { s -> s.sessionId == sessionId }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                local.update { it.copy(message = e.apiError.userMessage) }
            }
        }
    }

    fun signOut() {
        viewModelScope.launch { auth.signOut(SignOutReason.UserRequested) }
    }

    fun checkForUpdate() {
        local.update { it.copy(update = UpdateCheck.Checking) }
        viewModelScope.launch {
            val result = try {
                app.checkForUpdate(buildInfo.versionCode)?.let { UpdateCheck.Available(it) } ?: UpdateCheck.UpToDate
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                UpdateCheck.Failed(e.apiError.userMessage)
            }
            local.update { it.copy(update = result) }
        }
    }

    /** Download [release] in the app, then open the system installer. */
    fun installUpdate(release: AppRelease) {
        updater?.install(release)
    }

    /** Settings on screen (the installer may open by itself when a download finishes). */
    fun setVisible(visible: Boolean) {
        updater?.openWhenReady = visible
    }

    fun messageShown() = local.update { it.copy(message = null) }

    private fun save(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { store.update(transform) }
    }
}
