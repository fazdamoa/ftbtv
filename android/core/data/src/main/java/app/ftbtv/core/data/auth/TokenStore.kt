package app.ftbtv.core.data.auth

import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SignOutReason {
    /** The user pressed "Sign out". */
    UserRequested,

    /** Refresh returned `token_reused`: the session was revoked server-side (possible token theft). */
    SessionRevoked,

    /** Refresh was rejected (expired/revoked/disabled). */
    SessionExpired,
}

sealed interface AuthState {
    /** Still loading persisted tokens. Show a splash. */
    data object Loading : AuthState
    data class SignedOut(val reason: SignOutReason? = null) : AuthState
    data class SignedIn(val user: User) : AuthState
}

/**
 * Holds the current tokens. Reads ([accessToken], [refreshToken]) are synchronous and in-memory so OkHttp threads can
 * use them; writes are persisted before they return so a rotated refresh token is never lost.
 */
interface TokenStore {
    val authState: StateFlow<AuthState>
    val accessToken: String?
    val refreshToken: String?
    suspend fun save(tokens: Tokens)
    suspend fun clear(reason: SignOutReason)
}

/** Non-persistent store for tests and previews. */
class InMemoryTokenStore(initial: Tokens? = null) : TokenStore {
    @Volatile private var tokens: Tokens? = initial
    private val state = MutableStateFlow<AuthState>(initial?.let { AuthState.SignedIn(it.user) } ?: AuthState.SignedOut())
    override val authState: StateFlow<AuthState> = state.asStateFlow()
    override val accessToken get() = tokens?.accessToken
    override val refreshToken get() = tokens?.refreshToken
    override suspend fun save(tokens: Tokens) {
        this.tokens = tokens
        state.value = AuthState.SignedIn(tokens.user)
    }
    override suspend fun clear(reason: SignOutReason) {
        tokens = null
        state.value = AuthState.SignedOut(reason)
    }
}
