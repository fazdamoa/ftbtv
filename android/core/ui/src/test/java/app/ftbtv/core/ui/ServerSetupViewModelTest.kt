package app.ftbtv.core.ui

import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.data.auth.InMemoryTokenStore
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.net.ServerCheck
import app.ftbtv.core.data.net.ServerProblem
import app.ftbtv.core.data.repo.AuthRepository
import app.ftbtv.core.data.repo.DeviceIdentity
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.InMemorySettingsStore
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.User
import app.ftbtv.core.ui.vm.ServerSetupViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerSetupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val settings = InMemorySettingsStore()
    private val asked = mutableListOf<String>()
    private val down = ServerCheck.Failed(ServerProblem.Unreachable, "Can't reach it.")

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun auth(tokens: Tokens? = null) = AuthRepository(FakeFtbtvApi(latencyMs = 0), InMemoryTokenStore(tokens), DeviceIdentity("TV", DeviceKind.Tv))
    private fun vm(auth: AuthRepository = auth(), store: InMemorySettingsStore = settings, result: (String) -> ServerCheck = { ServerCheck.Ok(it, "1.0.0") }) =
        ServerSetupViewModel(store, auth, { asked += it; result(it) })

    @Test fun firstRun_savesACheckedAddress() = runTest(dispatcher) {
        val vm = vm()
        assertTrue(vm.state.value.firstRun)
        assertFalse(vm.state.value.canConnect)
        vm.onAddress(" Media.Example.com/ ")
        vm.connect()
        assertTrue(vm.state.value.checking)
        advanceUntilIdle()
        assertEquals(listOf("https://media.example.com"), asked)
        assertTrue(vm.state.value.connected)
        assertEquals("https://media.example.com", settings.current.serverUrl)
        assertEquals("media.example.com", vm.state.value.address)
    }

    @Test fun badText_isNeverSent() = runTest(dispatcher) {
        val vm = vm()
        vm.connect()
        assertEquals(ServerProblem.InvalidAddress, vm.state.value.problem)
        vm.onAddress("http://media.example.com")
        assertNull(vm.state.value.error)
        vm.connect()
        advanceUntilIdle()
        assertEquals(ServerProblem.InvalidAddress, vm.state.value.problem)
        assertTrue(asked.isEmpty())
        assertEquals("", settings.current.serverUrl)
    }

    @Test fun failure_savesNothing_andKeepsTheText() = runTest(dispatcher) {
        val vm = vm { down }
        vm.onAddress("media.example.com")
        vm.connect(); advanceUntilIdle()
        val s = vm.state.value
        assertEquals("Can't reach it.", s.error)
        assertEquals("media.example.com", s.address)
        assertNull("never offer http for a public address", s.httpSuggestion)
        assertFalse(s.checking || s.connected)
        assertEquals("", settings.current.serverUrl)
    }

    @Test fun localAddressWithoutScheme_offersHttp() = runTest(dispatcher) {
        val vm = vm { if (it.startsWith("https")) down else ServerCheck.Ok(it, "1.0.0") }
        vm.onAddress("192.168.1.10")
        vm.connect(); advanceUntilIdle()
        assertEquals("http://192.168.1.10:8000", vm.state.value.httpSuggestion)
        vm.useHttp(); advanceUntilIdle()
        assertEquals("http://192.168.1.10:8000", settings.current.serverUrl)

        vm.onAddress("nas:9000")
        vm.connect(); advanceUntilIdle()
        assertEquals("http://nas:9000", vm.state.value.httpSuggestion)
        vm.onAddress("https://nas:9000") // asked for https: don't suggest otherwise
        vm.connect(); advanceUntilIdle()
        assertNull(vm.state.value.httpSuggestion)
    }

    @Test fun typingCancelsTheCheck() = runTest(dispatcher) {
        val vm = ServerSetupViewModel(settings, auth(), { awaitCancellation() })
        vm.onAddress("media.example.com")
        vm.connect(); advanceUntilIdle()
        assertTrue(vm.state.value.checking)
        vm.onAddress("media.example.co")
        advanceUntilIdle()
        assertFalse(vm.state.value.checking)
        assertEquals("", settings.current.serverUrl)
    }

    @Test fun changingServer_signsOutOfTheOldOneFirst() = runTest(dispatcher) {
        val store = InMemorySettingsStore(AppSettings(serverUrl = "https://old.example.com"))
        val auth = auth(Tokens("a", "r", 900, User(1, "alex")))
        val vm = vm(auth, store)
        assertEquals("old.example.com", vm.state.value.address)
        vm.connect(); advanceUntilIdle() // same address: nothing changes
        assertTrue(vm.state.value.connected)
        assertTrue(auth.authState.value is AuthState.SignedIn)

        vm.onAddress("new.example.com")
        vm.connect(); advanceUntilIdle()
        assertTrue(auth.authState.value is AuthState.SignedOut)
        assertEquals("https://new.example.com", store.current.serverUrl)

        vm.onAddress("typo"); vm.reset()
        assertEquals("new.example.com", vm.state.value.address)
        assertFalse(vm.state.value.connected)
    }
}
