package app.ftbtv.core.data

import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.RetrofitFtbtvApi
import app.ftbtv.core.data.net.CleartextBlockedException
import app.ftbtv.core.data.net.HttpClients
import app.ftbtv.core.data.net.ServerCheck
import app.ftbtv.core.data.net.ServerChecker
import app.ftbtv.core.data.net.ServerProblem
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.concurrent.thread

/** The plain-http rule on real connections (redirects included), and what the first-run check makes of them. */
class ServerConnectionTest {
    private val plain = MockWebServer()
    private val secure = MockWebServer()
    private val held = HeldCertificate.Builder().addSubjectAlternativeName("media.example.com").addSubjectAlternativeName("localhost").build()
    private val clients = HttpClients({ "" }, "test", false)

    @Before fun start() {
        plain.start()
        secure.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory(), false)
        secure.start()
    }

    @After fun stop() {
        plain.shutdown()
        secure.shutdown()
    }

    /** Every name resolves to this machine and the test certificate is trusted (unless [trust] is off). */
    private fun OkHttpClient.local(trust: Boolean = true) = newBuilder()
        .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1")) })
        .apply {
            if (trust) HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build().let { sslSocketFactory(it.sslSocketFactory(), it.trustManager) }
        }
        .build()

    private fun OkHttpClient.get(url: String) = newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body!!.string() }
    private fun check(url: String, trust: Boolean = true) = runBlocking { ServerChecker(clients.probe.local(trust)).check(url) }
    private fun failure(url: String, trust: Boolean = true) = check(url, trust) as ServerCheck.Failed

    @Test fun plainHttp_localOnly_andRefusedBeforeConnecting() {
        plain.enqueue(MockResponse().setBody("ok"))
        assertEquals(200 to "ok", clients.media.get("http://127.0.0.1:${plain.port}/"))
        for (client in listOf(clients.media, clients.bare, clients.api, clients.probe)) {
            assertThrows(CleartextBlockedException::class.java) { client.local().get("http://media.example.com:${plain.port}/") }
        }
        assertEquals(1, plain.requestCount)
    }

    /**
     * `nas` is allowed over http by name, but a resolver may answer with a public address. The socket factory leads every
     * connection to the test server, so without the check the request would get through.
     */
    @Test fun plainHttp_localNameWithPublicAddress_isRefusedBeforeAnythingIsSent() {
        fun client(address: String, proxy: Proxy = Proxy.NO_PROXY) = clients.media.newBuilder()
            .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName(address)) })
            .socketFactory(object : SocketFactory() {
                override fun createSocket() = object : Socket() {
                    override fun connect(endpoint: SocketAddress?, timeout: Int) = super.connect(InetSocketAddress("127.0.0.1", plain.port), timeout)
                }
                override fun createSocket(host: String?, port: Int) = error("unused")
                override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int) = error("unused")
                override fun createSocket(host: InetAddress?, port: Int) = error("unused")
                override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int) = error("unused")
            })
            .proxy(proxy)
            .build()
        for (public in listOf("203.0.113.7", "8.8.8.8", "2001:db8::1")) {
            for (host in listOf("nas", "media.local")) {
                assertThrows("$host at $public", CleartextBlockedException::class.java) { client(public).get("http://$host:8000/s/token") }
            }
        }
        assertThrows(CleartextBlockedException::class.java) {
            client("192.168.1.10", Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 3128))).get("http://nas:8000/")
        }
        assertEquals("nothing was sent", 0, plain.requestCount)
        for (local in listOf("192.168.1.10", "10.0.0.2", "169.254.3.4", "100.100.1.1", "fd00::5", "fe80::1")) {
            plain.enqueue(MockResponse().setBody("ok"))
            assertEquals(local, 200, client(local).get("http://nas:8000/").first)
        }
    }

    @Test fun redirects() {
        val media = clients.media.local()
        // local http server → https CDN: how streams work on a home server without https
        plain.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://media.example.com:${secure.port}/file"))
        secure.enqueue(MockResponse().setBody("video"))
        assertEquals(200 to "video", media.get("http://localhost:${plain.port}/s/token"))

        // https → http is refused, even to a local address
        for (host in listOf("media.example.com", "localhost")) {
            secure.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://$host:${plain.port}/file"))
            assertThrows(CleartextBlockedException::class.java) { media.get("https://media.example.com:${secure.port}/s/token") }
        }
        // local http → public http
        plain.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://media.example.com:${plain.port}/file"))
        assertThrows(CleartextBlockedException::class.java) { media.get("http://localhost:${plain.port}/s/token") }
        assertEquals("only the two /s/ requests got through", 2, plain.requestCount)
    }

    @Test fun noAddress_failsWithoutTouchingTheNetwork() = runBlocking {
        val e = runCatching { RetrofitFtbtvApi(clients.api).health() }.exceptionOrNull() as ApiException
        assertTrue(e.error.userMessage, e.error.userMessage.contains("No server address"))
    }

    @Test fun check_ok() {
        secure.enqueue(MockResponse().setBody("""{"ok":true,"version":"1.0.0"}"""))
        assertEquals(ServerCheck.Ok("https://media.example.com:${secure.port}", "1.0.0"), check("https://media.example.com:${secure.port}"))
        assertEquals("/healthz", secure.takeRequest().path)
    }

    @Test fun check_followsRedirect_andKeepsWhereItEndedUp() {
        plain.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "https://media.example.com:${secure.port}/healthz"))
        secure.enqueue(MockResponse().setBody("""{"ok":true,"version":"1.0.0"}"""))
        assertEquals(ServerCheck.Ok("https://media.example.com:${secure.port}", "1.0.0"), check("http://localhost:${plain.port}"))
    }

    @Test fun check_notFtbtv() {
        for (body in listOf("<html>Welcome to nginx</html>", "OK", """{"ok":true}""", """{"status":"up","version":"3"}""", "[]", "")) {
            secure.enqueue(MockResponse().setBody(body))
            assertEquals(body, ServerProblem.NotFtbtv, failure("https://media.example.com:${secure.port}").problem)
        }
        secure.enqueue(MockResponse().setResponseCode(404))
        assertEquals(ServerProblem.NotFtbtv, failure("https://media.example.com:${secure.port}").problem)
    }

    @Test fun check_serverDownBehindProxy() {
        secure.enqueue(MockResponse().setResponseCode(502))
        val f = failure("https://media.example.com:${secure.port}")
        assertEquals(ServerProblem.ServerDown, f.problem)
        assertTrue(f.message, f.message.contains("502"))
    }

    @Test fun check_certificateProblems() {
        val untrusted = failure("https://media.example.com:${secure.port}", trust = false)
        assertEquals(ServerProblem.Certificate, untrusted.problem)
        assertTrue(untrusted.message, untrusted.message.contains("isn't trusted"))

        val wrongName = failure("https://other.example.com:${secure.port}")
        assertEquals(ServerProblem.Certificate, wrongName.problem)
        assertTrue(wrongName.message, wrongName.message.contains("another name"))

        // an http-only server asked for https answers the TLS handshake in plain text
        ServerSocket(0).use { http ->
            thread(isDaemon = true) {
                runCatching { while (true) http.accept().use { it.getInputStream().read(ByteArray(4096)); it.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()) } }
            }
            assertEquals(ServerProblem.Certificate, failure("https://localhost:${http.localPort}").problem)
        }
    }

    @Test fun check_expiredCertificate_mentionsTheClock() {
        val root = HeldCertificate.Builder().certificateAuthority(0).build()
        val old = HeldCertificate.Builder().signedBy(root).addSubjectAlternativeName("localhost").validityInterval(0, 1_000).build()
        val server = MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(old).build().sslSocketFactory(), false)
            start()
        }
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(root.certificate).build()
        val client = clients.probe.newBuilder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        val f = runBlocking { ServerChecker(client).check("https://localhost:${server.port}") } as ServerCheck.Failed
        assertEquals(ServerProblem.Certificate, f.problem)
        assertTrue(f.message, f.message.contains("date and time"))
        server.shutdown()
    }

    @Test fun check_unreachable() {
        val port = MockWebServer().run { start(); port.also { shutdown() } }
        assertEquals(ServerProblem.Unreachable, failure("https://media.example.com:$port").problem)
        assertTrue(failure("https://localhost:$port").message.contains("same network"))

        plain.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val impatient = clients.probe.newBuilder().readTimeout(300, TimeUnit.MILLISECONDS).build()
        val f = runBlocking { ServerChecker(impatient).check("http://localhost:${plain.port}") } as ServerCheck.Failed
        assertEquals(ServerProblem.Unreachable, f.problem)
    }

    @Test fun check_unknownName() {
        val nowhere = clients.probe.newBuilder().dns(object : Dns { override fun lookup(hostname: String) = throw java.net.UnknownHostException(hostname) }).build()
        val f = runBlocking { ServerChecker(nowhere).check("https://meda.example.com") } as ServerCheck.Failed
        assertEquals(ServerProblem.Unreachable, f.problem)
        assertTrue(f.message, f.message.contains("Can't find meda.example.com"))
    }
}
