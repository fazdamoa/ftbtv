package app.ftbtv.core.ui.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.data.net.AddressResult
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.data.net.ServerCheck
import app.ftbtv.core.data.net.ServerProblem
import app.ftbtv.core.data.repo.AuthRepository
import app.ftbtv.core.data.settings.SettingsStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Immutable
data class ServerSetupUiState(
    /** The text in the field. */
    val address: String = "",
    val checking: Boolean = false,
    /** Ready to show under the field; [problem] says what kind it is. */
    val error: String? = null,
    val problem: ServerProblem? = null,
    /** After a failed check of a local address without a scheme: the http:// version, to offer as one button. */
    val httpSuggestion: String? = null,
    /** The address in use now; empty on first run (then there is nothing to cancel back to). */
    val current: String = "",
    /** The last [ServerSetupViewModel.connect] succeeded and the address is saved: close the screen. */
    val connected: Boolean = false,
) {
    val firstRun: Boolean get() = current.isEmpty()
    val canConnect: Boolean get() = !checking && address.isNotBlank()
}

/**
 * The server address: validate what was typed ([ServerAddress.parse]), ask the server whether it is one
 * (`GET /healthz`), then save it. Used on first run (the root shows it while `AppViewModel.needsServer`), from the
 * sign-in screen and from Settings. Moving to another server signs out first, because tokens belong to the old one.
 */
class ServerSetupViewModel(
    private val settings: SettingsStore,
    private val auth: AuthRepository,
    private val check: suspend (url: String) -> ServerCheck,
    private val onServerChanged: () -> Unit = {},
) : ViewModel() {

    private val _state = MutableStateFlow(initial())
    val state: StateFlow<ServerSetupUiState> = _state.asStateFlow()
    private var job: Job? = null

    /** Put the saved address back in the field. Call when the screen opens again (this ViewModel may outlive it). */
    fun reset() {
        job?.cancel()
        _state.value = initial()
    }

    fun onAddress(text: String) {
        if (text == _state.value.address) return
        job?.cancel()
        _state.update { ServerSetupUiState(address = text, current = it.current) }
    }

    fun connect() {
        val typed = _state.value.address
        if (_state.value.checking) return
        val url = when (val parsed = ServerAddress.parse(typed)) {
            is AddressResult.Invalid -> return fail(ServerProblem.InvalidAddress, parsed.message)
            is AddressResult.Valid -> parsed.url
        }
        _state.update { it.copy(checking = true, error = null, problem = null, httpSuggestion = null, connected = false) }
        job = viewModelScope.launch {
            when (val result = check(url)) {
                is ServerCheck.Ok -> {
                    save(result.url)
                    _state.value = ServerSetupUiState(address = ServerAddress.display(result.url), current = result.url, connected = true)
                }
                is ServerCheck.Failed -> fail(result.problem, result.message, httpVersionOf(typed, url, result.problem))
            }
        }
    }

    /** Try [ServerSetupUiState.httpSuggestion]. */
    fun useHttp() {
        val url = _state.value.httpSuggestion ?: return
        onAddress(url)
        connect()
    }

    private suspend fun save(url: String) = withContext(NonCancellable) {
        if (url == settings.current.serverUrl) return@withContext
        // Before the address changes, so the old server gets the sign-out and the new one never sees its tokens.
        if (auth.authState.value is AuthState.SignedIn) auth.signOut()
        settings.update { it.copy(serverUrl = url, demoMode = false) }
        onServerChanged()
    }

    private fun fail(problem: ServerProblem, message: String, httpSuggestion: String? = null) =
        _state.update { it.copy(checking = false, error = message, problem = problem, httpSuggestion = httpSuggestion, connected = false) }

    /** A server on the home network often has no https; never offered for public addresses or for a typed scheme. */
    private fun httpVersionOf(typed: String, url: String, problem: ServerProblem): String? {
        if ("://" in typed || problem !in setOf(ServerProblem.Unreachable, ServerProblem.Certificate)) return null
        val parsed = url.toHttpUrlOrNull()?.takeIf { ServerAddress.isLocalHost(it.host) } ?: return null
        return "http://" + url.removePrefix("https://") + if (parsed.port == 443) ":$DEFAULT_LOCAL_PORT" else ""
    }

    private fun initial() = settings.current.serverUrl.let { ServerSetupUiState(address = ServerAddress.display(it), current = it) }

    private companion object {
        /** The port the server listens on when nothing is put in front of it. */
        const val DEFAULT_LOCAL_PORT = 8000
    }
}
