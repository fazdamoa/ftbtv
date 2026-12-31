package app.ftbtv.core.data

import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.ProblemMapper
import app.ftbtv.core.data.api.RetrofitFtbtvApi
import app.ftbtv.core.data.auth.AuthInterceptor
import app.ftbtv.core.data.auth.InMemoryTokenStore
import app.ftbtv.core.data.net.BaseUrlInterceptor
import app.ftbtv.core.data.net.HttpClients
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ProblemMappingTest {

    @Test fun problemJson_knownSlugs() {
        for (type in ErrorType.entries.filter { it.slug != null }) {
            val body = """{"type":"${type.slug}","title":"T","status":400,"detail":"D"}"""
            val e = ProblemMapper.fromResponse(400, "application/problem+json", body)
            assertEquals(type, e.type)
            assertEquals("D", e.detail)
            assertEquals(400, e.status)
        }
    }

    @Test fun problemJson_uriTypes() {
        assertEquals(ErrorType.TokenReused, ProblemMapper.fromResponse(401, "application/problem+json", """{"type":"https://media.x/problems/token_reused"}""").type)
        assertEquals(ErrorType.SourceGone, ProblemMapper.fromResponse(404, null, """{"type":"urn:ftbtv:source_gone"}""").type)
    }

    @Test fun fallbackByStatus_whenNotProblem() {
        assertEquals(ErrorType.Unauthorized, ProblemMapper.fromResponse(401, "text/html", "<html>").type)
        assertEquals(ErrorType.NotFound, ProblemMapper.fromResponse(404, null, null).type)
        assertEquals(ErrorType.RateLimited, ProblemMapper.fromResponse(429, "application/json", "{}").type)
        assertEquals(ErrorType.Server, ProblemMapper.fromResponse(502, "text/plain", "Bad gateway").type)
        assertEquals(ErrorType.Http, ProblemMapper.fromResponse(418, null, "").type)
        // unknown slug falls back to status
        assertEquals(ErrorType.Validation, ProblemMapper.fromResponse(400, "application/problem+json", """{"type":"brand_new"}""").type)
        assertEquals(ErrorType.Network, ProblemMapper.fromThrowable(java.net.UnknownHostException("x")).type)
    }

    @Test fun userMessage_prefersDetail() {
        val e = ProblemMapper.fromResponse(404, "application/problem+json", """{"type":"no_source","title":"No source","detail":"Nothing cached"}""")
        assertEquals("Nothing cached", e.userMessage)
        assertTrue(ProblemMapper.fromResponse(500, null, null).userMessage.isNotBlank())
    }

    @Test fun baseUrl_parseAndRewrite() {
        assertEquals("https://media.example.com/", BaseUrlInterceptor.parseBaseUrl("media.example.com").toString())
        assertNull(BaseUrlInterceptor.parseBaseUrl("  "))
        assertNull(BaseUrlInterceptor.parseBaseUrl("http://media.example.com"))
        val rewritten = BaseUrlInterceptor.rewrite(
            "http://ftbtv.invalid/v1/items/s1399:1:3?x=1".toHttpUrl(),
            BaseUrlInterceptor.parseBaseUrl("http://10.0.0.2:8100/")!!,
        )
        assertEquals("http://10.0.0.2:8100/v1/items/s1399:1:3?x=1", rewritten.toString())
    }
}

/** RetrofitFtbtvApi against a MockWebServer: status handling, problem mapping, auth header, 202 play. */
class RetrofitApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: RetrofitFtbtvApi
    private val store = InMemoryTokenStore(Tokens("acc", "ref", 900, User(1, "u")))

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        val clients = HttpClients({ server.url("/").toString() }, "test", false, authInterceptorFactory = { AuthInterceptor(store) })
        api = RetrofitFtbtvApi(clients.api)
    }

    @After fun tearDown() = server.shutdown()

    @Test fun problemJson_becomesApiException() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setHeader("Content-Type", "application/problem+json")
            .setBody("""{"type":"no_source","title":"No source","status":404,"detail":"Nothing playable"}"""))
        try {
            api.play(PlayRequest("m603", DeviceProfile()))
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(ErrorType.NoSource, e.error.type)
            assertEquals("Nothing playable", e.error.detail)
        }
        val req = server.takeRequest()
        assertEquals("/v1/play", req.path)
        assertEquals("Bearer acc", req.getHeader("Authorization"))
    }

    /** A hostile "See all" link must not carry the access token to another host. */
    @Test fun token_isSentToTheConfiguredServerOnly() = runTest {
        val other = MockWebServer().apply { start() }
        val evil = other.url("/v1/browse/movie").toString()
        for (path in listOf(evil, evil.replace("http:", "HTTP:"), "//" + evil.substringAfter("//"), "/" + evil, "/healthz", "")) {
            val e = runCatching { api.browsePath(path, 1) }.exceptionOrNull()
            assertTrue(path, e is ApiException)
        }
        assertEquals(0, server.requestCount + other.requestCount)

        // even if a full address did reach the client: no token, neither elsewhere nor on another port of the same host
        val clients = HttpClients({ server.url("/").toString() }, "test", false, authInterceptorFactory = { AuthInterceptor(store) })
        other.enqueue(MockResponse())
        clients.api.newCall(okhttp3.Request.Builder().url(evil).build()).execute().close()
        assertNull(other.takeRequest().getHeader("Authorization"))

        // and a redirect to another origin drops it
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", evil))
        other.enqueue(MockResponse().setBody("""{"id":1,"username":"u","isAdmin":false}"""))
        api.me()
        assertEquals("Bearer acc", server.takeRequest().getHeader("Authorization"))
        assertNull(other.takeRequest().getHeader("Authorization"))
        other.shutdown()
    }

    @Test fun browsePath_onTheServer_works() = runTest {
        server.enqueue(MockResponse().setBody("""{"items":[],"page":2,"totalPages":2}"""))
        api.browsePath("/v1/browse/movie?sort=trending", 2)
        val req = server.takeRequest()
        assertEquals("/v1/browse/movie?sort=trending&page=2", req.path)
        assertEquals("Bearer acc", req.getHeader("Authorization"))
    }

    @Test fun play_202_isPending_200_isReady() = runTest {
        server.enqueue(MockResponse().setResponseCode(202).setBody(fixture("play_pending.json")))
        server.enqueue(MockResponse().setResponseCode(200).setBody(fixture("playback.json")))
        val first = api.play(PlayRequest("m603", DeviceProfile()))
        assertTrue(first is PlayResult.Pending)
        assertEquals("j_1", (first as PlayResult.Pending).pending.job.jobId)
        val second = api.play(PlayRequest("m603", DeviceProfile()))
        assertEquals("ps_1", (second as PlayResult.Ready).playback.playSessionId)
    }

    @Test fun publicEndpoints_haveNoAuthHeader_and204Works() = runTest {
        server.enqueue(MockResponse().setBody(fixture("health.json")))
        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(api.health().ok)
        api.addToWatchlist("s1399")
        assertNull(server.takeRequest().getHeader("Authorization"))
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/v1/watchlist/s1399", put.path)
    }

    @Test fun malformedBody_isDecodingError() = runTest {
        server.enqueue(MockResponse().setBody("""{"nope":true}"""))
        try {
            api.me(); fail()
        } catch (e: ApiException) {
            assertEquals(ErrorType.Decoding, e.error.type)
        }
    }

    private fun fixture(name: String) = javaClass.classLoader!!.getResource("fixtures/$name")!!.readText()
}
