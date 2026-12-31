package app.ftbtv.core.data.auth

import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * Refresh-on-401 with rotation. Single-flight: concurrent 401s wait on one lock; whoever enters second sees that the
 * access token already changed and just retries with the new one, so the (single-use) refresh token is spent once.
 * A rejected refresh (`token_reused` or any 4xx) clears the store → [AuthState.SignedOut].
 */
class TokenAuthenticator(
    private val tokenStore: TokenStore,
    private val refresher: TokenRefresher,
) : Authenticator {

    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        val request = response.request
        val sent = request.header("Authorization")?.removePrefix("Bearer ")?.trim() ?: return null
        if (priorResponses(response) >= 2) return null

        synchronized(lock) {
            val current = tokenStore.accessToken
            if (current != null && current != sent) return request.withBearer(current)
            val refreshToken = tokenStore.refreshToken ?: return null

            return when (val outcome = refresher.refresh(refreshToken)) {
                is RefreshOutcome.Success -> {
                    runBlocking { tokenStore.save(outcome.tokens) }
                    request.withBearer(outcome.tokens.accessToken)
                }
                is RefreshOutcome.Rejected -> {
                    val reason = if (outcome.reused) SignOutReason.SessionRevoked else SignOutReason.SessionExpired
                    runBlocking { tokenStore.clear(reason) }
                    null
                }
                is RefreshOutcome.Failed -> null
            }
        }
    }

    private fun Request.withBearer(token: String) = newBuilder().header("Authorization", "Bearer $token").build()

    private fun priorResponses(response: Response): Int {
        var count = 0
        var r = response.priorResponse
        while (r != null) { count++; r = r.priorResponse }
        return count
    }
}
