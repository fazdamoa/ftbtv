package app.ftbtv.core.data.desktop

import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.data.DataModule
import app.ftbtv.core.data.auth.PlainTokenProtector
import app.ftbtv.core.data.repo.DeviceIdentity
import app.ftbtv.core.data.update.AppUpdater
import app.ftbtv.core.data.update.UpdateProgress
import app.ftbtv.core.data.update.UpdateRefusedException
import app.ftbtv.core.data.update.WindowsInstallerLauncher
import app.ftbtv.core.data.update.WindowsUpdateVerifier
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.DeviceKind
import java.io.Closeable
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdatePlatformInterceptorTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob())
    private lateinit var data: DataModule

    @Before fun setUp() {
        server.start()
        data = DataModule(
            BuildInfo("app.ftbtv.desktop", versionCode = 3, versionName = "0.1.2", debug = false),
            DeviceIdentity("TESTPC (Windows)", DeviceKind.Web),
            scope,
            dataDir = File(tmp.root, "data"),
            cacheDir = File(tmp.root, "cache"),
            windows = false,
            tokenProtector = PlainTokenProtector,
        )
    }

    @After fun tearDown() {
        server.shutdown()
        scope.cancel()
    }

    @Test fun updateCheck_sendsPlatformWindowsAndDesktopVersion() = runTest {
        data.settingsStore.update { it.copy(serverUrl = server.url("/").toString()) }
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"latest":{"versionCode":4,"versionName":"0.1.3","url":"https://media.example.com/downloads/ftbtv-setup-4.exe","sha256":"${"a".repeat(64)}"}}""",
            ),
        )
        val release = data.appRepository.checkForUpdate(data.buildInfo.versionCode)
        assertEquals(4, release?.versionCode)
        val req = server.takeRequest()
        assertEquals("/v1/app/update", req.requestUrl!!.encodedPath)
        assertEquals("3", req.requestUrl!!.queryParameter("versionCode"))
        assertEquals("windows", req.requestUrl!!.queryParameter("platform"))
        assertEquals("ftbtv-windows/0.1.2", req.getHeader("User-Agent"))
    }

    @Test fun otherRequests_untouched() = runTest {
        data.settingsStore.update { it.copy(serverUrl = server.url("/").toString()) }
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"ok":true,"version":"1"}"""))
        data.appRepository.health()
        val req = server.takeRequest()
        assertEquals("/healthz", req.requestUrl!!.encodedPath)
        assertNull(req.requestUrl!!.queryParameter("platform"))
    }
}

class WindowsInstallerLauncherTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun startsTheSameFile_whileLocked_thenQuits() {
        val exe = tmp.newFile("ftbtv-setup-7.exe").apply { writeText("MZ") }
        val events = mutableListOf<String>()
        val ok = WindowsInstallerLauncher(
            true,
            stillVerified = { events += "check"; it == exe },
            onLaunched = { events += "quit" },
            lock = { events += "lock"; Closeable { events += "unlock" } },
            start = { f, args -> events += "start ${f.name} $args"; true },
        ).launch(exe)
        assertTrue(ok)
        assertEquals(listOf("lock", "check", "start ftbtv-setup-7.exe /S /RELAUNCH", "unlock", "quit"), events)
    }

    @Test fun fileChangedAfterTheCheck_isNeverStarted() {
        val exe = tmp.newFile("ftbtv-setup-7.exe")
        val launcher = WindowsInstallerLauncher(true, { false }, onLaunched = { fail("quit") }, lock = { Closeable {} }, start = { _, _ -> error("started") })
        assertThrows(UpdateRefusedException::class.java) { launcher.launch(exe) }
    }

    @Test fun cannotLock_orStart_orNotWindows_refusesWithoutQuitting() {
        val exe = tmp.newFile("ftbtv-setup-8.exe")
        val quit = { fail("quit") }
        assertFalse(WindowsInstallerLauncher(true, { true }, quit, lock = { null }, start = { _, _ -> error("started") }).launch(exe))
        assertFalse(WindowsInstallerLauncher(true, { true }, quit, lock = { Closeable {} }, start = { _, _ -> false }).launch(exe))
        assertFalse(WindowsInstallerLauncher(false, { true }, quit, lock = { Closeable {} }, start = { _, _ -> error("started") }).launch(exe))
        assertTrue(exe.isFile)
    }
}

/** The verifier and the shared AppUpdater with real Ed25519 keys and a server that lies. Installed version: 5. */
class SignedUpdateTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server = MockWebServer()
    private val publisher = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val stranger = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val installer = Random(1).nextBytes(200_000)
    private val started = CopyOnWriteArrayList<ByteArray>()

    @Before fun setUp() = server.start()

    @After fun tearDown() {
        server.shutdown()
        scope.cancel()
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun key(k: KeyPair) = Base64.getEncoder().encodeToString(k.public.encoded)
    private fun sign(k: KeyPair, version: Int, sha256: String): String =
        Signature.getInstance("Ed25519").run { initSign(k.private); update("ftbtv-update-v1\nwindows\n$version\n$sha256\n".toByteArray()); Base64.getEncoder().encodeToString(sign()) }

    /** Lets the server offer [release] with [body] as the file, and returns how the update ended. */
    private fun install(release: AppRelease, body: ByteArray = installer, updateKey: String = key(publisher), beforeLaunch: (File) -> Unit = {}): UpdateProgress = runBlocking {
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setBody(Buffer().write(body)) }
        val verifier = WindowsUpdateVerifier(updateKey, installedVersion = 5)
        val launcher = WindowsInstallerLauncher(
            true, verifier::isStillVerified, onLaunched = {}, lock = { beforeLaunch(it); Closeable {} }, start = { f, _ -> started += f.readBytes(); true },
        )
        val updater = AppUpdater(tmp.newFolder(), OkHttpClient(), scope, launcher, verifier, fileName = { "ftbtv-setup-${it.versionCode}.exe" })
        updater.openWhenReady = true
        updater.install(release)
        withTimeout(10_000) {
            while (true) {
                val now = updater.state.value
                if (now is UpdateProgress.Failed || (now is UpdateProgress.Ready && started.isNotEmpty())) break
                delay(10)
            }
        }
        updater.state.value
    }

    private fun release(version: Int = 6, body: ByteArray = installer, signature: String? = sign(publisher, version, sha(body))) =
        AppRelease(version, "1.1.0", server.url("/setup.exe").toString(), sha(body), signature = signature)

    private fun assertRefused(expected: String, end: UpdateProgress) {
        assertTrue("$end", end is UpdateProgress.Failed && end.refused)
        assertEquals(expected, (end as UpdateProgress.Failed).message)
        assertTrue("nothing was started", started.isEmpty())
    }

    @Test fun genuineUpdate_isStarted() {
        assertTrue(install(release()) is UpdateProgress.Ready)
        assertArrayEquals(installer, started.single())
    }

    @Test fun tamperedInstaller_isRefused_evenWithAMatchingHashFromTheServer() {
        val evil = installer.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
        // The server announces the evil file's own hash, with the real signature of the genuine file.
        assertRefused(WindowsUpdateVerifier.NOT_GENUINE, install(release(body = evil, signature = sign(publisher, 6, sha(installer))), body = evil))
        // Or announces the genuine hash and signature, and sends something else.
        val end = install(release(), body = evil)
        assertTrue("$end", end is UpdateProgress.Failed && end.refused && started.isEmpty())
    }

    @Test fun wrongKey_isRefused() = assertRefused(WindowsUpdateVerifier.NOT_GENUINE, install(release(signature = sign(stranger, 6, sha(installer)))))

    @Test fun replayedOldVersion_isRefused() {
        for (old in listOf(4, 5)) assertRefused(WindowsUpdateVerifier.NOT_NEWER, install(release(version = old)))
        // The old installer with its real signature, announced as version 9.
        assertRefused(WindowsUpdateVerifier.NOT_GENUINE, install(release(version = 9, signature = sign(publisher, 4, sha(installer)))))
    }

    @Test fun missingOrBrokenSignature_isRefused() {
        for (none in listOf(null, "", " ")) assertRefused(WindowsUpdateVerifier.NOT_SIGNED, install(release(signature = none)))
        for (bad in listOf("not base64!", "AAAA", sign(publisher, 6, sha(installer)).dropLast(4))) {
            assertRefused(WindowsUpdateVerifier.NOT_GENUINE, install(release(signature = bad)))
        }
    }

    @Test fun missingHash_isRefusedBeforeDownloading() {
        val end = install(release().copy(sha256 = ""))
        assertTrue("$end", end is UpdateProgress.Failed && end.refused && started.isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test fun buildWithoutAKey_neverInstalls() {
        for (k in listOf("", "garbage")) {
            assertFalse(WindowsUpdateVerifier(k, 5).canVerify)
            assertRefused(WindowsUpdateVerifier.NO_KEY, install(release(), updateKey = k))
        }
    }

    @Test fun fileSwappedJustBeforeTheLaunch_isRefused() {
        val end = install(release(), beforeLaunch = { it.writeText("MZ evil") })
        assertTrue("$end", end is UpdateProgress.Failed && end.refused && started.isEmpty())
    }

    /** Fixed vector made with builder/build.sh's openssl commands, so the two sides can't drift apart. */
    @Test fun acceptsASignatureMadeWithOpenssl() {
        val file = tmp.newFile("setup.exe").apply { writeText("installer\n") }
        val release = AppRelease(7, "1.2.0", "https://media.example.com/x", sha(file.readBytes()), signature = OPENSSL_SIGNATURE)
        WindowsUpdateVerifier(OPENSSL_KEY, 6).verify(file, release, sha(file.readBytes()))
    }

    private companion object {
        const val OPENSSL_KEY = "MCowBQYDK2VwAyEAcIn8mOMTBiCwkoPfzEXwaFz7GDlWPrEny2srIxM+G1g="
        const val OPENSSL_SIGNATURE = "Avu/vEPqmVrygFzsWw8tVFZCGkRUetqwUjL/+S5BcZJxUObzyBJMhYQi90oBFF4KlF3Cyxfk396r8q6jdNmHCw=="
    }
}
