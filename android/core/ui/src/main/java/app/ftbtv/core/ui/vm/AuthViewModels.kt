package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.api.apiError
import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.data.auth.SignOutReason
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.repo.AuthRepository
import app.ftbtv.core.data.repo.DevicePollResult
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.SettingsStore
import app.ftbtv.core.model.FormFactor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Root: decides between the first-run server screen, sign-in and the main UI. Check in this order:
 * `authState == Loading` → splash; [needsServer] → server address screen; `SignedOut` → sign-in; `SignedIn` → main UI.
 */
class AppViewModel(auth: AuthRepository, settings: SettingsStore) : ViewModel() {
    val authState: StateFlow<AuthState> = auth.authState

    /** No server address yet (and not in demo mode): there is nothing to sign in to. */
    val needsServer: StateFlow<Boolean> = settings.settings.map { it.needsServer }
        .stateIn(viewModelScope, SharingStarted.Eagerly, settings.current.needsServer)

    private val AppSettings.needsServer get() = serverUrl.isBlank() && !demoMode

    companion object {
        fun signOutMessage(reason: SignOutReason?): String? = when (reason) {
            SignOutReason.SessionRevoked -> "You were signed out because this session was used elsewhere. Please sign in again."
            SignOutReason.SessionExpired -> "Your session expired. Please sign in again."
            SignOutReason.UserRequested, null -> null
        }
    }
}

enum class LoginMode { Password, Register, DeviceCode }

enum class DeviceCodeStatus { Idle, Starting, Waiting, Expired, Denied, Error }

@Immutable
data class DeviceCodeUi(
    val userCode: String,
    val verificationUrl: String,
    /** Encode this as the QR code. */
    val verificationUrlComplete: String,
    val expiresAtMs: Long,
)

@Immutable
data class LoginUiState(
    val mode: LoginMode = LoginMode.Password,
    val username: String = "",
    val password: String = "",
    val inviteCode: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val deviceStatus: DeviceCodeStatus = DeviceCodeStatus.Idle,
    val deviceCode: DeviceCodeUi? = null,
    /** The server being signed in to (change it with [ServerSetupViewModel]); empty = not set up. */
    val serverUrl: String = "",
    /** Debug builds: show the "Demo mode" switch. */
    val demoAvailable: Boolean = false,
    val demoMode: Boolean = false,
) {
    val canSubmit: Boolean
        get() = !busy && username.isNotBlank() && password.isNotEmpty() &&
            (serverUrl.isNotBlank() || demoMode) &&
            (mode != LoginMode.Register || (inviteCode.isNotBlank() && password.length >= 10))
}

/**
 * Login: password (phone default), register with invite, and TV device-code flow (TV default; starts
 * automatically): show [DeviceCodeUi.userCode] and a QR of `verificationUrlComplete`, poll every `interval` s.
 * On success the AuthState flips to SignedIn and the root navigates away; nothing to do here.
 * Follows the server address: a new one gets a new device code, and nothing is requested while there is none.
 */
class LoginViewModel(
    private val auth: AuthRepository,
    private val settings: SettingsStore,
    formFactor: FormFactor,
    debug: Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(
        LoginUiState(
            mode = if (formFactor == FormFactor.Tv) LoginMode.DeviceCode else LoginMode.Password,
            serverUrl = settings.current.serverUrl,
            demoAvailable = debug,
            demoMode = settings.current.demoMode,
        ),
    )
    val state: StateFlow<LoginUiState> = _state.asStateFlow()
    private var pollJob: Job? = null

    init {
        viewModelScope.launch {
            combine(settings.settings, auth.authState) { s, a -> Triple(s.serverUrl, s.demoMode, a is AuthState.SignedOut) }
                .distinctUntilChanged()
                .collect { (url, demo, signedOut) ->
                    _state.update { it.copy(serverUrl = url, demoMode = demo) }
                    if (signedOut && _state.value.mode == LoginMode.DeviceCode) startDeviceLogin() else cancelDeviceLogin()
                }
        }
    }

    fun setMode(mode: LoginMode) {
        if (mode != LoginMode.DeviceCode) cancelDeviceLogin()
        _state.update { it.copy(mode = mode, error = null) }
        if (mode == LoginMode.DeviceCode && _state.value.deviceStatus != DeviceCodeStatus.Waiting) startDeviceLogin()
    }

    fun onUsername(v: String) = _state.update { it.copy(username = v, error = null) }
    fun onPassword(v: String) = _state.update { it.copy(password = v, error = null) }
    fun onInviteCode(v: String) = _state.update { it.copy(inviteCode = v, error = null) }

    fun submit() {
        val s = _state.value
        if (!s.canSubmit) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                if (s.mode == LoginMode.Register) auth.register(s.inviteCode, s.username, s.password)
                else auth.login(s.username, s.password)
                _state.update { it.copy(busy = false, password = "") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(busy = false, error = e.apiError.userMessage) }
            }
        }
    }

    fun startDeviceLogin() {
        val s = _state.value
        if (s.serverUrl.isBlank() && !s.demoMode) return cancelDeviceLogin()
        pollJob?.cancel()
        _state.update { it.copy(deviceStatus = DeviceCodeStatus.Starting, deviceCode = null, error = null) }
        pollJob = viewModelScope.launch {
            try {
                val start = auth.startDeviceLogin()
                val expiresAt = now() + start.expiresIn * 1000L
                _state.update {
                    it.copy(deviceStatus = DeviceCodeStatus.Waiting,
                        deviceCode = DeviceCodeUi(
                            start.userCode,
                            ServerAddress.webUrl(start.verificationUrl) ?: "${s.serverUrl}/link",
                            ServerAddress.webUrl(start.verificationUrlComplete) ?: "${s.serverUrl}/link?code=${start.userCode}",
                            expiresAt,
                        ))
                }
                var intervalMs = start.interval.coerceAtLeast(1) * 1000L
                while (true) {
                    delay(intervalMs)
                    if (now() >= expiresAt) {
                        _state.update { it.copy(deviceStatus = DeviceCodeStatus.Expired) }
                        return@launch
                    }
                    when (auth.pollDeviceLogin(start.deviceCode)) {
                        is DevicePollResult.Approved -> return@launch
                        DevicePollResult.Pending -> Unit
                        DevicePollResult.SlowDown -> intervalMs += 5_000
                        DevicePollResult.Expired -> { _state.update { it.copy(deviceStatus = DeviceCodeStatus.Expired) }; return@launch }
                        DevicePollResult.Denied -> { _state.update { it.copy(deviceStatus = DeviceCodeStatus.Denied) }; return@launch }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(deviceStatus = DeviceCodeStatus.Error, error = e.apiError.userMessage) }
            }
        }
    }

    fun cancelDeviceLogin() {
        pollJob?.cancel()
        _state.update { it.copy(deviceStatus = DeviceCodeStatus.Idle, deviceCode = null) }
    }

    /** Debug builds: switch to the fake API and sign straight in as "demo". */
    fun enterDemoMode() {
        if (!_state.value.demoAvailable) return
        pollJob?.cancel()
        viewModelScope.launch {
            settings.update { it.copy(demoMode = true) }
            _state.update { it.copy(demoMode = true, busy = true) }
            runCatching { auth.login("demo", "demo") }
            _state.update { it.copy(busy = false) }
        }
    }
}

@Immutable
data class ApproveDeviceUiState(val code: String = "", val busy: Boolean = false, val done: Boolean = false, val error: String? = null)

/** Phone side of TV login: approve the code shown on the TV (`POST /v1/auth/device/approve`). */
class ApproveDeviceViewModel(private val auth: AuthRepository, initialCode: String?) : ViewModel() {
    private val _state = MutableStateFlow(ApproveDeviceUiState(code = initialCode.orEmpty()))
    val state: StateFlow<ApproveDeviceUiState> = _state.asStateFlow()

    fun onCode(v: String) = _state.update { it.copy(code = v.uppercase(), error = null, done = false) }

    fun approve() {
        val code = _state.value.code.trim()
        if (code.isEmpty()) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                auth.approveDevice(code)
                _state.update { it.copy(busy = false, done = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(busy = false, error = e.apiError.userMessage) }
            }
        }
    }
}
