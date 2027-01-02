package app.ftbtv.core.data

import app.ftbtv.core.data.update.AppUpdater
import app.ftbtv.core.data.update.UpdateProgress
import app.ftbtv.core.data.update.UpdateRefusedException
import app.ftbtv.core.data.update.UpdateVerifier
import app.ftbtv.core.model.AppRelease
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

class AppUpdaterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val launched = CopyOnWriteArrayList<File>()
    private val apk = ByteArray(300_000) { (it % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    @Before fun start() = server.start()

    @After fun stop() {
        scope.cancel()
        server.shutdown()
    }

    private val verified = CopyOnWriteArrayList<String>()
    private fun updater(launch: Boolean = true, verifier: UpdateVerifier = UpdateVerifier { _, _, hash -> verified += hash }) =
        AppUpdater(tmp.root, OkHttpClient(), scope, { f -> launched += f; launch }, verifier, Dispatchers.IO).apply { openWhenReady = true }

    private fun release(sha256: String = sha) = AppRelease(9, "0.4.0", server.url("/downloads/ftbtv-9-0.4.0.apk").toString(), sha256)

    private suspend fun AppUpdater.settled() = withTimeout(10_000) {
        state.first { it is UpdateProgress.Ready || it is UpdateProgress.Failed }
    }

    /** Install once the previous run has ended: it reports its result a moment before, and a call in between is ignored. */
    private suspend fun AppUpdater.installAgain(release: AppRelease) {
        until { scope.coroutineContext.job.children.none() }
        install(release)
    }

    @Test fun downloadsChecksAndOpensInstaller() = runBlocking {
        File(tmp.root, "ftbtv-7.apk").writeText("old")
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val u = updater()
        u.install(release())
        assertEquals(UpdateProgress.Ready(release()), u.settled())
        until { launched.size == 1 }
        assertEquals(listOf(u.apkFile(release())), launched)
        assertEquals("verified after the download and again before the launch", listOf(sha, sha), verified)
        assertTrue(u.apkFile(release()).readBytes().contentEquals(apk))
        assertEquals(listOf("ftbtv-9.apk"), tmp.root.list()!!.toList())

        u.installAgain(release()) // installer cancelled, Install again: no second download
        until { launched.size == 2 }
        assertEquals(3, verified.size)
        assertEquals(1, server.requestCount)
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(10_000) { while (!condition()) delay(10) }

    /** The server controls address, version and checksum; none of that may be enough. */
    @Test fun verifierRefusal_isNeverLaunched_andTheFileIsDeleted() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val u = updater(verifier = { _, _, _ -> throw UpdateRefusedException("signed by someone else") })
        u.install(release())
        assertEquals(UpdateProgress.Failed(release(), "signed by someone else", refused = true), u.settled())
        assertTrue(launched.isEmpty())
        assertTrue(tmp.root.list()!!.isEmpty())
    }

    /** A verifier that crashes is not a verifier that said yes. */
    @Test fun verifierCrash_isNeverLaunched() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val u = updater(verifier = { _, _, _ -> error("bug") })
        u.install(release())
        assertTrue(u.settled() is UpdateProgress.Failed)
        assertTrue(launched.isEmpty())
    }

    @Test fun missingChecksum_isRefusedWithoutDownloading() = runBlocking {
        for (hash in listOf("", "ab12", "z".repeat(64), sha + "0")) {
            val u = updater()
            u.install(release(hash))
            assertTrue(hash, (u.settled() as UpdateProgress.Failed).refused)
        }
        assertEquals(0, server.requestCount)
        assertTrue(launched.isEmpty())
    }

    @Test fun fileSwappedAfterTheCheck_isNotLaunched() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val u = updater().apply { openWhenReady = false }
        u.install(release())
        assertEquals(UpdateProgress.Ready(release()), u.settled())
        u.apkFile(release()).writeText("something else")
        u.installAgain(release())
        until { u.state.value is UpdateProgress.Failed }
        assertTrue((u.state.value as UpdateProgress.Failed).refused)
        assertTrue(launched.isEmpty())
        assertFalse(u.apkFile(release()).exists())
    }

    @Test fun unusableAddressAndHugeFile_failCleanly() = runBlocking {
        val u = updater()
        for (url in listOf("file:///data/app.apk", "content://x/y", "", "//host/share")) {
            u.installAgain(release().copy(url = url))
            withTimeout(10_000) { u.state.first { it is UpdateProgress.Failed && it.release.url == url } }
        }
        server.enqueue(MockResponse().setBody("x").setHeader("Content-Length", 600L * 1024 * 1024))
        u.installAgain(release())
        val s = withTimeout(10_000) { u.state.first { it is UpdateProgress.Failed && it.release == release() } }
        assertTrue((s as UpdateProgress.Failed).message.contains("too big"))
        assertTrue(launched.isEmpty())
    }

    @Test fun badChecksumFailsAndKeepsNothing() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val u = updater()
        u.install(release("0".repeat(64)))
        val s = u.settled() as UpdateProgress.Failed
        assertTrue(s.message, s.message.contains("checksum"))
        assertTrue(launched.isEmpty())
        assertTrue(tmp.root.list()!!.isEmpty())
    }

    @Test fun serverErrorAndNoInstallerAreReported() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        val u = updater()
        u.install(release())
        assertTrue((u.settled() as UpdateProgress.Failed).message.contains("404"))

        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val v = updater(launch = false)
        v.install(release())
        val s = withTimeout(10_000) { v.state.first { it is UpdateProgress.Failed } }
        assertTrue((s as UpdateProgress.Failed).message.contains("installer"))
    }

    @Test fun waitsForSettingsBeforeOpeningInstaller() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val u = updater().apply { openWhenReady = false }
        u.install(release())
        assertEquals(UpdateProgress.Ready(release()), u.settled())
        assertFalse(launched.isNotEmpty())
    }
}
