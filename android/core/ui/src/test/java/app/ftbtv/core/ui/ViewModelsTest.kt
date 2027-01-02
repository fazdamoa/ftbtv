package app.ftbtv.core.ui

import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.data.auth.InMemoryTokenStore
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.repo.AuthRepository
import app.ftbtv.core.data.repo.CatalogRepository
import app.ftbtv.core.data.repo.DataChanges
import app.ftbtv.core.data.repo.DeviceIdentity
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.InMemorySettingsStore
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.vm.AppViewModel
import app.ftbtv.core.ui.vm.DetailViewModel
import app.ftbtv.core.ui.vm.DeviceCodeStatus
import app.ftbtv.core.ui.vm.HomeViewModel
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.RowIds
import app.ftbtv.core.ui.vm.LoginMode
import app.ftbtv.core.ui.vm.canMarkWatched
import app.ftbtv.core.ui.vm.hasCardActions
import app.ftbtv.core.ui.vm.removeLabel
import app.ftbtv.core.ui.vm.LoginViewModel
import app.ftbtv.core.ui.vm.ListsViewModel
import app.ftbtv.core.ui.vm.SearchViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelsTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeFtbtvApi(latencyMs = 0)
    private val changes = DataChanges()
    private val catalog = CatalogRepository(api, changes)
    private val playback = PlaybackRepository(api, changes)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun home_loadsRows() = runTest(dispatcher) {
        val vm = HomeViewModel(catalog, changes)
        advanceUntilIdle()
        assertFalse(vm.state.value.loading)
        assertTrue(vm.state.value.rows.size >= 8)
    }

    @Test fun home_moodsOpenAndClose() = runTest(dispatcher) {
        val vm = HomeViewModel(catalog, changes)
        advanceUntilIdle()
        fun ids() = vm.state.value.rows.map { it.id }
        val at = ids().indexOf(RowIds.MOODS)
        assertEquals("picks:for-you", ids()[at + 1])
        vm.toggleMood("horror"); advanceUntilIdle()
        assertEquals("mood:horror", ids()[at + 1])
        vm.toggleMood("comedy"); advanceUntilIdle()
        assertEquals("mood:comedy", ids()[at + 1])
        assertEquals("picks:for-you", ids()[at + 2])
        vm.refresh(); advanceUntilIdle()
        assertEquals("mood:comedy", ids()[at + 1]) // still open
        assertEquals("comedy", vm.state.value.openMood)
        vm.toggleMood("comedy"); advanceUntilIdle()
        assertEquals("picks:for-you", ids()[at + 1])
        assertTrue(HomeViewModel(catalog, changes, isHome = false) { catalog.myList() }.also { advanceUntilIdle() }.state.value.rows.none { it.id == RowIds.MOODS })
    }

    @Test fun home_newPicks() = runTest(dispatcher) {
        val vm = HomeViewModel(catalog, changes)
        advanceUntilIdle()
        fun picks() = vm.state.value.rows.first { it.id == vm.state.value.firstPicksRow }.items.map { it.id }
        val before = picks()
        assertTrue(vm.state.value.canRefreshPicks)
        vm.newPicks(); advanceUntilIdle()
        assertTrue(picks() != before)
        assertFalse(vm.state.value.choosingPicks)
        assertEquals("New picks are here", vm.state.value.message)
    }

    @Test fun home_newPicks_waitsUntilTheyreReady() = runTest(dispatcher) {
        var status = "queued"
        val slow = object : app.ftbtv.core.data.api.FtbtvApi by api {
            override suspend fun askAgent(action: String) = app.ftbtv.core.model.AgentRequest(1, action, status)
            override suspend fun agent() = app.ftbtv.core.model.AgentResponse(listOf("refresh-picks"), listOf(app.ftbtv.core.model.AgentRequest(1, "refresh-picks", status, "No luck.".takeIf { status == "failed" })))
        }
        status = "done"
        val vm = HomeViewModel(CatalogRepository(slow, changes), changes)
        advanceUntilIdle()
        status = "queued"
        vm.newPicks(); advanceTimeBy(10_000)
        assertTrue(vm.state.value.choosingPicks)
        status = "failed"; advanceUntilIdle()
        assertFalse(vm.state.value.choosingPicks)
        assertEquals("No luck.", vm.state.value.message)
        status = "queued"
        val later = HomeViewModel(CatalogRepository(slow, changes), changes) // opened while it's busy
        advanceTimeBy(5_000)
        assertTrue(later.state.value.choosingPicks)
        status = "done"; advanceUntilIdle()
        assertFalse(later.state.value.choosingPicks)
    }

    @Test fun home_withoutMoodsOnAnOlderServer() = runTest(dispatcher) {
        val old = object : app.ftbtv.core.data.api.FtbtvApi by api {
            override suspend fun moods(): app.ftbtv.core.model.MoodsResponse = error("404")
            override suspend fun agent(): app.ftbtv.core.model.AgentResponse = error("404")
        }
        val s = HomeViewModel(CatalogRepository(old, changes), changes).also { advanceUntilIdle() }.state.value
        assertTrue(s.rows.size >= 8 && s.rows.none { it.id == RowIds.MOODS })
        assertFalse(s.canRefreshPicks)
        assertEquals(null, s.error)
    }

    @Test fun home_stopWatchingAndMarkWatched() = runTest(dispatcher) {
        val vm = HomeViewModel(catalog, changes)
        advanceUntilIdle()
        fun row(id: String) = vm.state.value.rows.firstOrNull { it.id == id }?.items.orEmpty()
        val next = row(RowIds.NEXT_UP).first()
        val show = ItemIds.showIdOf(next.id)!!
        vm.stopWatching(next)
        assertTrue(row(RowIds.NEXT_UP).none { ItemIds.showIdOf(it.id) == show }) // gone at once
        advanceUntilIdle()
        assertTrue(row(RowIds.NEXT_UP).none { ItemIds.showIdOf(it.id) == show }) // and after the reload
        assertTrue(row(RowIds.CONTINUE).none { ItemIds.showIdOf(it.id) == show })

        val cont = row(RowIds.CONTINUE).first()
        vm.markWatched(cont)
        advanceUntilIdle()
        assertTrue(row(RowIds.CONTINUE).none { it.id == cont.id })
        assertEquals(null, vm.state.value.message)
    }

    @Test fun detail_show_playActionAndSeason_andWatchlistToggle() = runTest(dispatcher) {
        val vm = DetailViewModel("s1399", catalog, playback, changes)
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals("Resume S1 · E3", s.playAction!!.label)
        assertTrue(s.playAction!!.canStartOver)
        assertEquals(1, s.selectedSeason)
        assertEquals(10, s.currentSeason!!.episodes.size)
        val before = s.item!!.onWatchlist
        vm.toggleWatchlist()
        assertEquals(!before, vm.state.value.item!!.onWatchlist) // optimistic
        advanceUntilIdle()
        assertEquals(!before, catalog.item("s1399").onWatchlist)
    }

    @Test fun detail_show_watchedCanBeUndone() = runTest(dispatcher) {
        val vm = DetailViewModel("s1399", catalog, playback, changes)
        advanceUntilIdle()
        fun watched() = vm.state.value.item!!.progress?.watched == true
        assertFalse(watched())
        vm.toggleWatched()
        assertTrue(watched()) // at once
        advanceUntilIdle()
        assertTrue(watched()) // and from the server
        vm.toggleWatched()
        assertFalse(watched())
        assertTrue(vm.state.value.item!!.seasons!!.all { it.watchedCount == 0 })
        advanceUntilIdle()
        assertFalse(watched())
        assertTrue(vm.state.value.currentSeason!!.episodes.none { it.progress?.watched == true })

        vm.toggleWatched()
        advanceUntilIdle()
        vm.setWatched("s1399:1:2", false) // one episode less: the show no longer counts as watched
        assertFalse(watched())
        advanceUntilIdle()
        assertFalse(watched())
    }

    @Test fun rowActions_comingSoonCanOnlyBeRemoved() {
        fun row(id: String) = app.ftbtv.core.model.Row(id = id, title = id)
        val movie = app.ftbtv.core.model.Card("m1", app.ftbtv.core.model.ItemKind.Movie, "Movie")
        assertTrue(row(RowIds.UPCOMING).hasCardActions())
        assertFalse(row(RowIds.UPCOMING).canMarkWatched())
        assertTrue(row(RowIds.CONTINUE).canMarkWatched())
        assertFalse(row(RowIds.WATCHLIST).hasCardActions())
        assertEquals("Remove from Coming soon", row(RowIds.UPCOMING).removeLabel(movie))
        assertEquals("Remove from Continue watching", row(RowIds.CONTINUE).removeLabel(movie))
    }

    @Test fun detail_openedOnAnEpisode_selectsItsSeason() = runTest(dispatcher) {
        val vm = DetailViewModel("s1399", catalog, playback, changes, initialSeason = 2)
        advanceUntilIdle()
        assertEquals(2, vm.state.value.selectedSeason)
        assertTrue(vm.state.value.currentSeason!!.episodes.isNotEmpty())
    }

    @Test fun lists_searchAddMoveRemove() = runTest(dispatcher) {
        val vm = ListsViewModel(catalog)
        advanceUntilIdle()
        val first = vm.state.value.mine.single()
        assertTrue(vm.state.value.found.size > 1) // popular lists before you type
        vm.onQuery("lat"); vm.onQuery("latest")
        advanceUntilIdle()
        val latest = vm.state.value.found.single()
        vm.add(latest); vm.add(latest) // a second press does nothing
        advanceUntilIdle()
        assertEquals(listOf(first.id, latest.id), vm.state.value.mine.map { it.id })
        assertTrue(vm.state.value.found.single().added && vm.state.value.busy.isEmpty())
        assertTrue(catalog.home().rows.any { it.id == "mdblist:${latest.id}" && it.browse != null })

        vm.move(latest, -1); vm.move(latest, -1)
        assertEquals(listOf(latest.id, first.id), vm.state.value.mine.map { it.id }) // at once
        advanceUntilIdle()
        assertEquals(listOf(latest.id, first.id), catalog.lists().lists.map { it.id })
        vm.remove(latest)
        advanceUntilIdle()
        assertEquals(listOf(first.id), catalog.lists().lists.map { it.id })
        assertFalse(vm.state.value.found.single().added)
    }

    @Test fun lists_pastedAddress() = runTest(dispatcher) {
        val vm = ListsViewModel(catalog)
        advanceUntilIdle()
        vm.onQuery("https://mdblist.com/lists/goldie/oscar-winners")
        advanceUntilIdle()
        assertTrue(vm.state.value.isLink && vm.state.value.found.isEmpty())
        vm.addLink()
        advanceUntilIdle()
        assertEquals("Oscar winners", vm.state.value.mine.last().name)
        assertEquals("", vm.state.value.query)
        vm.onQuery("https://mdblist.com/lists/nobody/nothing"); vm.addLink()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.mine.size)
        assertTrue(vm.state.value.message != null)
        listOf("horror" to false, "1999" to false, "300" to false, "2194" to true, "mdblist.com/lists/a/b" to true).forEach { (q, link) ->
            assertEquals(q, link, ListsViewModel.isLink(q))
        }
    }

    @Test fun search_debounces() = runTest(dispatcher) {
        val vm = SearchViewModel(catalog)
        vm.onQuery("ma"); vm.onQuery("mat"); vm.onQuery("matrix")
        advanceTimeBy(100); runCurrent()
        assertTrue(vm.state.value.results.items.isEmpty())
        advanceUntilIdle()
        assertEquals("m603", vm.state.value.results.items.first().id)
    }

    @Test fun tvLogin_deviceCodeFlow_signsIn() = runTest(dispatcher) {
        val store = InMemoryTokenStore()
        val auth = AuthRepository(api, store, DeviceIdentity("TV", DeviceKind.Tv))
        val settings = InMemorySettingsStore(AppSettings(serverUrl = "https://media.example.com"))
        val vm = LoginViewModel(auth, settings, FormFactor.Tv, debug = true, now = { 0L })
        assertEquals(LoginMode.DeviceCode, vm.state.value.mode)
        runCurrent()
        assertEquals(DeviceCodeStatus.Waiting, vm.state.value.deviceStatus)
        assertEquals("DEMO-1234", vm.state.value.deviceCode!!.userCode)
        advanceUntilIdle()
        assertTrue(store.authState.value is AuthState.SignedIn)
    }

    @Test fun login_requestsNothingWithoutAServer_andStartsOnceThereIsOne() = runTest(dispatcher) {
        val auth = AuthRepository(api, InMemoryTokenStore(), DeviceIdentity("TV", DeviceKind.Tv))
        val settings = InMemorySettingsStore()
        val vm = LoginViewModel(auth, settings, FormFactor.Tv, debug = false, now = { 0L })
        val app = AppViewModel(auth, settings)
        advanceUntilIdle()
        assertTrue(app.needsServer.value)
        assertEquals(DeviceCodeStatus.Idle, vm.state.value.deviceStatus)
        vm.startDeviceLogin()
        assertEquals(DeviceCodeStatus.Idle, vm.state.value.deviceStatus)
        vm.setMode(LoginMode.Password); vm.onUsername("alex"); vm.onPassword("secret")
        assertFalse(vm.state.value.canSubmit)

        vm.setMode(LoginMode.DeviceCode)
        settings.update { it.copy(serverUrl = "https://media.example.com") }
        runCurrent()
        assertFalse(app.needsServer.value)
        assertEquals(DeviceCodeStatus.Waiting, vm.state.value.deviceStatus)
        assertEquals("https://media.example.com", vm.state.value.serverUrl)
        vm.cancelDeviceLogin()
    }

    /** The QR code and the address on screen are web addresses, whatever the server sends. */
    @Test fun tvLogin_ignoresAddressesThatArentWebAddresses() = runTest(dispatcher) {
        val hostile = object : app.ftbtv.core.data.api.FtbtvApi by api {
            override suspend fun deviceStart(deviceName: String) =
                app.ftbtv.core.model.DeviceStartResponse("dc", "ABCD-1234", "intent://x", "tel:123", 600, 5)
        }
        val auth = AuthRepository(hostile, InMemoryTokenStore(), DeviceIdentity("TV", DeviceKind.Tv))
        val vm = LoginViewModel(auth, InMemorySettingsStore(AppSettings(serverUrl = "https://media.example.com")), FormFactor.Tv, debug = false, now = { 0L })
        runCurrent()
        assertEquals("https://media.example.com/link", vm.state.value.deviceCode!!.verificationUrl)
        assertEquals("https://media.example.com/link?code=ABCD-1234", vm.state.value.deviceCode!!.verificationUrlComplete)
        vm.cancelDeviceLogin()
    }

    @Test fun licence_isSplitIntoParagraphs() {
        assertEquals(listOf("A TITLE", "one two three", "last"), app.ftbtv.core.ui.components.About.paragraphs("   A TITLE\n\n  one\n two\n three\n \nlast\n"))
    }

    @Test fun tvLogin_getsANewCodeAfterSigningOut() = runTest(dispatcher) {
        val auth = AuthRepository(api, InMemoryTokenStore(), DeviceIdentity("TV", DeviceKind.Tv))
        val vm = LoginViewModel(auth, InMemorySettingsStore(AppSettings(serverUrl = "https://media.example.com")), FormFactor.Tv, debug = false, now = { 0L })
        advanceUntilIdle()
        assertTrue(auth.authState.value is AuthState.SignedIn)
        assertEquals(null, vm.state.value.deviceCode)
        auth.signOut()
        runCurrent()
        assertEquals(DeviceCodeStatus.Waiting, vm.state.value.deviceStatus)
        vm.cancelDeviceLogin()
    }

    @Test fun format() {
        assertEquals("1:02:03", Format.clock(3_723_000))
        assertEquals("2h 16m", Format.runtime(136))
        assertEquals("78.1 GB", Format.size(78_123_456_789))
    }
}
