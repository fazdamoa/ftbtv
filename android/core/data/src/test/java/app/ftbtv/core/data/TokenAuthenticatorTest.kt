package app.ftbtv.core.data

import app.ftbtv.core.data.api.RetrofitFtbtvApi
import app.ftbtv.core.data.auth.AuthInterceptor
import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.data.auth.HttpTokenRefresher
import app.ftbtv.core.data.auth.InMemoryTokenStore
import app.ftbtv.core.data.auth.RefreshOutcome
import app.ftbtv.core.data.auth.SignOutReason
import app.ftbtv.core.data.auth.TokenAuthenticator
import app.ftbtv.core.data.auth.TokenRefresher
import app.ftbtv.core.data.net.HttpClients
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TokenAuthenticatorTest {
    private val user = User(1, "u")
    private fun tokens(n: Int) = Tokens("access$n", "refresh$n", 900, user)

    private fun unauthorized(token: String): Response = Response.Builder()
        .request(Request.Builder().url("http://ftbtv.invalid/v1/home").header("Authorization", "Bearer $token").build())
        .protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized").build()

    @Test fun concurrent401s_refreshOnce_andAllRetryWithNewToken() {
        val store = InMemoryTokenStore(tokens(0))
        val calls = AtomicInteger()
        val refresher = TokenRefresher { rt ->
            assertEquals("refresh0", rt)
            calls.incrementAndGet()
            Thread.sleep(150) // make the race window wide
            RefreshOutcome.Success(tokens(1))
        }
        val auth = TokenAuthenticator(store, refresher)
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val results = (1..8).map { pool.submit<Request?> { start.await(); auth.authenticate(null, unauthorized("access0")) } }
        start.countDown()
        val requests = results.map { it.get(5, TimeUnit.SECONDS) }
        pool.shutdown()

        assertEquals(1, calls.get())
        requests.forEach { assertEquals("Bearer access1", it!!.header("Authorization")) }
        assertEquals("refresh1", store.refreshToken)
    }

    @Test fun tokenReused_signsOut_withSessionRevoked() {
        val store = InMemoryTokenStore(tokens(0))
        val auth = TokenAuthenticator(store) { RefreshOutcome.Rejected(reused = true) }
        assertNull(auth.authenticate(null, unauthorized("access0")))
        assertEquals(AuthState.SignedOut(SignOutReason.SessionRevoked), store.authState.value)
        assertNull(store.refreshToken)
    }

    @Test fun otherRejection_signsOut_withExpired() {
        val store = InMemoryTokenStore(tokens(0))
        val auth = TokenAuthenticator(store) { RefreshOutcome.Rejected(reused = false) }
        assertNull(auth.authenticate(null, unauthorized("access0")))
        assertEquals(AuthState.SignedOut(SignOutReason.SessionExpired), store.authState.value)
    }

    @Test fun networkFailure_keepsTokens() {
        val store = InMemoryTokenStore(tokens(0))
        val auth = TokenAuthenticator(store) { RefreshOutcome.Failed(java.io.IOException("offline")) }
        assertNull(auth.authenticate(null, unauthorized("access0")))
        assertTrue(store.authState.value is AuthState.SignedIn)
        assertEquals("refresh0", store.refreshToken)
    }

    @Test fun requestWithoutAuthHeader_isNotRetried() {
        val store = InMemoryTokenStore(tokens(0))
        val auth = TokenAuthenticator(store) { error("must not refresh") }
        val resp = Response.Builder().request(Request.Builder().url("http://x/v1/auth/login").build())
            .protocol(Protocol.HTTP_1_1).code(401).message("").build()
        assertNull(auth.authenticate(null, resp))
    }

    /** End to end over HTTP: 401 → POST /v1/auth/refresh (rotation) → retry succeeds; then reuse → signed out. */
    @Test fun endToEnd_refreshRotation_thenReuseSignsOut() = runTest {
        val server = MockWebServer()
        val refreshes = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/v1/auth/refresh" -> if (refreshes.incrementAndGet() == 1) {
                    MockResponse().setBody("""{"accessToken":"access1","refreshToken":"refresh1","expiresIn":900,"user":{"id":1,"username":"u","isAdmin":false}}""")
                } else {
                    MockResponse().setResponseCode(401).setHeader("Content-Type", "application/problem+json")
                        .setBody("""{"type":"token_reused","title":"Reused","status":401}""")
                }
                "/v1/me" -> if (request.getHeader("Authorization") == "Bearer access1" && refreshes.get() == 1) {
                    MockResponse().setBody("""{"id":1,"username":"u","isAdmin":false}""")
                } else {
                    MockResponse().setResponseCode(401).setHeader("Content-Type", "application/problem+json").setBody("""{"type":"unauthorized"}""")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val store = InMemoryTokenStore(tokens(0))
        lateinit var clients: HttpClients
        clients = HttpClients({ server.url("/").toString() }, "test", false,
            authInterceptorFactory = { AuthInterceptor(store) },
            authenticatorFactory = { TokenAuthenticator(store, HttpTokenRefresher(clients.bare)) })
        val api = RetrofitFtbtvApi(clients.api)

        assertEquals("u", api.me().username)
        assertEquals("refresh1", store.refreshToken)

        // Server now rejects access1 and treats the next refresh as reuse.
        refreshes.set(2)
        runCatching { api.me() }
        assertEquals(AuthState.SignedOut(SignOutReason.SessionRevoked), store.authState.value)
        server.shutdown()
    }
}
