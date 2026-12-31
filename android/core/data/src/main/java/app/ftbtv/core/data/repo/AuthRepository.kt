package app.ftbtv.core.data.repo

import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.data.auth.SignOutReason
import app.ftbtv.core.data.auth.TokenStore
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.DeviceStartResponse
import app.ftbtv.core.model.LoginRequest
import app.ftbtv.core.model.RegisterRequest
import app.ftbtv.core.model.Session
import app.ftbtv.core.model.User
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Name/kind this device reports at login (shown in Settings → Sessions). */
data class DeviceIdentity(val deviceName: String, val deviceKind: DeviceKind)

sealed interface DevicePollResult {
    data class Approved(val user: User) : DevicePollResult
    data object Pending : DevicePollResult

    /** Server asked us to poll slower: add 5 s to the interval. */
    data object SlowDown : DevicePollResult
    data object Expired : DevicePollResult
    data object Denied : DevicePollResult
}

class AuthRepository(
    private val api: FtbtvApi,
    private val tokenStore: TokenStore,
    private val identity: DeviceIdentity,
) {
    val authState: StateFlow<AuthState> = tokenStore.authState

    suspend fun login(username: String, password: String): User {
        val tokens = api.login(LoginRequest(username.trim(), password, identity.deviceName, identity.deviceKind))
        tokenStore.save(tokens)
        return tokens.user
    }

    suspend fun register(inviteCode: String, username: String, password: String): User {
        val tokens = api.register(RegisterRequest(inviteCode.trim(), username.trim(), password, identity.deviceName, identity.deviceKind))
        tokenStore.save(tokens)
        return tokens.user
    }

    suspend fun startDeviceLogin(): DeviceStartResponse = api.deviceStart(identity.deviceName)

    suspend fun pollDeviceLogin(deviceCode: String): DevicePollResult = try {
        val tokens = api.devicePoll(deviceCode)
        tokenStore.save(tokens)
        DevicePollResult.Approved(tokens.user)
    } catch (e: ApiException) {
        when (e.error.type) {
            ErrorType.AuthorizationPending -> DevicePollResult.Pending
            ErrorType.SlowDown -> DevicePollResult.SlowDown
            ErrorType.ExpiredToken -> DevicePollResult.Expired
            ErrorType.AccessDenied -> DevicePollResult.Denied
            else -> throw e
        }
    }

    /** Phone side of the TV login: approve the code shown on the TV. */
    suspend fun approveDevice(userCode: String) = api.deviceApprove(userCode.trim().uppercase())

    suspend fun me(): User = api.me()
    suspend fun sessions(): List<Session> = api.sessions()
    suspend fun revokeSession(sessionId: String) = api.revokeSession(sessionId)

    /** Admins: a one-time invite code for a new account. */
    suspend fun createInvite(expiresInDays: Int = 7) = api.adminCreateInvite(expiresInDays)

    /** Revokes the session server-side (best effort, for at most a few seconds) and clears local tokens. */
    suspend fun signOut(reason: SignOutReason = SignOutReason.UserRequested) {
        runCatching { if (tokenStore.accessToken != null) withTimeoutOrNull(LOGOUT_TIMEOUT_MS) { api.logout() } }
        tokenStore.clear(reason)
    }

    private companion object {
        const val LOGOUT_TIMEOUT_MS = 5_000L
    }
}
