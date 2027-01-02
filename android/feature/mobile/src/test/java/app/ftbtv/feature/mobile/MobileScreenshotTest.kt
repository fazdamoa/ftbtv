package app.ftbtv.feature.mobile

import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.compose.LocalAsyncImagePreviewHandler
import app.ftbtv.core.data.api.ApiError
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.Quality
import app.ftbtv.core.model.SourcesRequest
import app.ftbtv.core.model.User
import app.ftbtv.core.player.CastState
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.player.PlaybackState
import app.ftbtv.core.player.TrackInfo
import app.ftbtv.core.player.TrackLists
import app.ftbtv.core.player.TrackType
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.PreviewImages
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.feature.mobile.ui.MobileTheme
import app.ftbtv.core.ui.vm.ApproveDeviceUiState
import app.ftbtv.core.ui.vm.BrowseUiState
import app.ftbtv.core.ui.vm.DetailUiState
import app.ftbtv.core.ui.vm.DetailViewModel
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.core.ui.vm.LoginUiState
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.PlayerUiState
import app.ftbtv.core.ui.vm.RequestsUiState
import app.ftbtv.core.ui.vm.SearchUiState
import app.ftbtv.core.ui.vm.SeasonUi
import app.ftbtv.core.ui.vm.SettingsUiState
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.core.ui.vm.UpNextUi
import app.ftbtv.core.ui.vm.UpdateCheck
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.feature.mobile.account.RequestsActions
import app.ftbtv.feature.mobile.account.RequestsContent
import app.ftbtv.feature.mobile.account.SettingsActions
import app.ftbtv.feature.mobile.account.SettingsContent
import app.ftbtv.feature.mobile.cast.CastControlActions
import app.ftbtv.feature.mobile.cast.CastControlContent
import app.ftbtv.feature.mobile.cast.CastPhase
import app.ftbtv.feature.mobile.cast.CastPlaybackState
import app.ftbtv.feature.mobile.catalog.BrowseActions
import app.ftbtv.feature.mobile.catalog.BrowseContent
import app.ftbtv.feature.mobile.catalog.SearchActions
import app.ftbtv.feature.mobile.catalog.SearchContent
import app.ftbtv.feature.mobile.detail.DetailActions
import app.ftbtv.feature.mobile.detail.DetailContent
import app.ftbtv.feature.mobile.detail.PersonActions
import app.ftbtv.feature.mobile.detail.PersonContent
import app.ftbtv.core.ui.vm.PersonUiState
import app.ftbtv.feature.mobile.detail.VersionsSheetContent
import app.ftbtv.feature.mobile.home.HomeActions
import app.ftbtv.feature.mobile.home.HomeContent
import app.ftbtv.feature.mobile.login.ApproveDeviceContent
import app.ftbtv.feature.mobile.login.LoginActions
import app.ftbtv.feature.mobile.login.LoginContent
import app.ftbtv.feature.mobile.login.ServerActions
import app.ftbtv.feature.mobile.login.ServerContent
import app.ftbtv.core.data.net.ServerProblem
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.feature.mobile.player.PlayerActions
import app.ftbtv.feature.mobile.player.PlayerChrome
import app.ftbtv.feature.mobile.player.PlayerOverlayContent
import app.ftbtv.feature.mobile.player.TrackSheetContent
import app.ftbtv.feature.mobile.player.OnlineSubtitlesSheetContent
import app.ftbtv.feature.mobile.account.SubtitleAppearanceContent
import app.ftbtv.feature.mobile.account.SubtitleAppearanceSheetContent
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.ui.vm.OnlineSubtitlesUi
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

/**
 * `./gradlew :feature:mobile:recordRoborazziDebug` → build/screenshots/ (not kept in git).
 * Every screen's stateless content with demo data (real TMDB art, cached in build/screenshot-images). Phone 411×891 dp.
 */
@OptIn(coil3.annotation.ExperimentalCoilApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class MobileScreenshotTest {

    private val api = FakeFtbtvApi(latencyMs = 0)
    private val home = runBlocking { api.home() }
    private val connected = CastState.Connected("Living room TV")

    private fun shot(name: String, content: @Composable () -> Unit) = captureRoboImage("build/screenshots/$name.png") {
        CompositionLocalProvider(
            LocalInspectionMode provides true,
            LocalAsyncImagePreviewHandler provides PreviewImages.handler(File("build/screenshot-images"), TmdbSize.W780),
        ) { MobileTheme { Surface(Modifier.fillMaxSize(), color = FtColors.Background) { content() } } }
    }

    private fun playback(id: String): Playback = runBlocking {
        (api.play(PlayRequest(id, DeviceProfile())) as PlayResult.Ready).playback
    }

    // ---------------------------------------------------------------- auth

    @Test fun server_firstRun() = shot("mobile_server_first_run") { ServerContent(ServerSetupUiState(), ServerActions()) }

    @Test fun server_checking() = shot("mobile_server_checking") {
        ServerContent(ServerSetupUiState(address = "media.example.com", checking = true), ServerActions(onDemo = {}))
    }

    @Test fun server_localWithoutHttps() = shot("mobile_server_local_http") {
        ServerContent(
            ServerSetupUiState(address = "192.168.1.10", httpSuggestion = "http://192.168.1.10:8000", problem = ServerProblem.Unreachable,
                error = "Can't reach 192.168.1.10. Check the address and that the server is running, and that this device is on the same network."),
            ServerActions(),
        )
    }

    @Test fun server_change() = shot("mobile_server_change") {
        ServerContent(
            ServerSetupUiState(address = "tv.example.com", current = "https://media.example.com", problem = ServerProblem.NotFtbtv,
                error = "tv.example.com isn't an ftbtv server. Check the address with whoever runs it."),
            ServerActions(onBack = {}), signedIn = true,
        )
    }

    @Test fun login() = shot("mobile_login") {
        LoginContent(LoginUiState(username = "alex", password = "hunter2hunter2", demoAvailable = true, serverUrl = "https://media.example.com"), LoginActions())
    }

    @Test fun login_register_error() = shot("mobile_login_register") {
        LoginContent(
            LoginUiState(mode = app.ftbtv.core.ui.vm.LoginMode.Register, username = "alex", inviteCode = "X7Q2", password = "short",
                error = "That invite code isn't valid.", serverUrl = "https://media.example.com"),
            LoginActions(), notice = "Your session expired. Please sign in again.",
        )
    }

    @Test fun approve_tv() = shot("mobile_approve_tv") {
        ApproveDeviceContent(ApproveDeviceUiState(code = "ABCD-1234"), {}, {}, {}, {})
    }

    @Test fun approve_tv_done() = shot("mobile_approve_tv_done") {
        ApproveDeviceContent(ApproveDeviceUiState(code = "ABCD-1234", done = true), {}, {}, {}, {})
    }

    // ---------------------------------------------------------------- browse

    @Test fun home() = shot("mobile_home") {
        Scaffold(bottomBar = { MobileBottomBar(false, true, CastPlaybackState(), 0, {}) }, containerColor = FtColors.Background) { p ->
            Box(Modifier.padding(bottom = p.calculateBottomPadding())) {
                HomeContent(HomeUiState(loading = false, hero = home.hero, rows = home.rows), CastState.DevicesAvailable, HomeActions())
            }
        }
    }

    /** Next up with a NEW episode, and the Coming soon row (air days). */
    @Test fun home_new_and_coming_soon() = shot("mobile_home_new_and_soon") {
        val ids = setOf(app.ftbtv.core.model.RowIds.NEXT_UP, app.ftbtv.core.model.RowIds.UPCOMING, app.ftbtv.core.model.RowIds.CONTINUE)
        HomeContent(HomeUiState(loading = false, hero = emptyList(), rows = home.rows.filter { it.id in ids }), CastState.DevicesAvailable, HomeActions())
    }

    @Test fun home_moods() = shot("phone_02m_home_moods") {
        val api = app.ftbtv.core.data.fake.FakeFtbtvApi(latencyMs = 0)
        val state = kotlinx.coroutines.runBlocking {
            val rows = api.home().rows.filter { it.id.startsWith("picks:") || it.id == "watchlist" }
            val m = api.mood("horror")
            HomeUiState(
                loading = false,
                rows = listOf(app.ftbtv.core.model.Row("moods", "What do you feel like watching?"), app.ftbtv.core.model.Row("mood:horror", m.name, items = m.items)) + rows,
                moods = api.moods().moods, openMood = "horror", canRefreshPicks = true,
            )
        }
        HomeContent(state, CastState.DevicesAvailable, HomeActions())
    }

    @Test fun home_loading() = shot("mobile_home_loading") {
        HomeContent(HomeUiState(loading = true), CastState.NoDevices, HomeActions())
    }

    @Test fun home_error() = shot("mobile_home_error") {
        HomeContent(HomeUiState(loading = false, error = "Can't reach the server. Check your connection."), CastState.NoDevices, HomeActions())
    }

    @Test fun mini_controller() = shot("mobile_mini_controller") {
        val pb = playback("s1399:1:3")
        val cast = CastPlaybackState(CastPhase.Playing, "Living room TV", pb.item.id, pb.item, pb, positionMs = 1_250_000, durationMs = 3_300_000)
        Scaffold(bottomBar = { MobileBottomBar(true, true, cast, 0, {}) }, containerColor = FtColors.Background) { p ->
            Box(Modifier.padding(bottom = p.calculateBottomPadding())) {
                HomeContent(HomeUiState(loading = false, hero = home.hero, rows = home.rows), connected, HomeActions())
            }
        }
    }

    @Test fun search_results() = shot("mobile_search_results") {
        val r = runBlocking { api.search("the", 1) }
        SearchContent(SearchUiState("the", PagedList(r.items, r.page, r.totalPages)), CastState.DevicesAvailable, SearchActions())
    }

    @Test fun search_empty() = shot("mobile_search_suggestions") {
        SearchContent(SearchUiState(""), CastState.NoDevices, SearchActions())
    }

    @Test fun search_recent() = shot("mobile_search_recent") {
        SearchContent(SearchUiState("", recent = listOf("dune", "breaking bad", "the bear", "severance")), CastState.NoDevices, SearchActions(onVoice = {}))
    }

    @Test fun search_no_results() = shot("mobile_search_no_results") {
        SearchContent(SearchUiState("zzqx", PagedList(emptyList(), 1, 1)), CastState.NoDevices, SearchActions())
    }

    /** My list (replaced Library): rows like Home, no hero, "My list" in the top bar. */
    @Test @Config(qualifiers = PHONE_TALL)
    fun my_list() = shot("mobile_my_list") {
        val rows = runBlocking { api.myList() }.rows
        HomeContent(HomeUiState(loading = false, rows = rows), CastState.NoDevices, HomeActions(), title = "My list")
    }

    @Test fun my_list_empty() = shot("mobile_my_list_empty") {
        HomeContent(HomeUiState(loading = false), CastState.NoDevices, HomeActions(), title = "My list", empty = {
            app.ftbtv.feature.mobile.ui.MessageState(
                androidx.compose.material.icons.Icons.Rounded.BookmarkBorder, "Your list is empty",
                body = "Add titles to your watchlist or follow a show. What you watch shows up here too.",
            )
        })
    }

    @Test fun browse() = shot("mobile_browse") {
        val r = runBlocking { api.browse(MediaType.Show, app.ftbtv.core.model.BrowseSort.Popular, null, 1) }
        val genres = runBlocking { api.genres() }
        BrowseContent(
            BrowseUiState(type = MediaType.Show, genres = genres.show, genreId = genres.show.first().id, list = PagedList(r.items, r.page, r.totalPages)),
            CastState.NoDevices, BrowseActions(),
        )
    }

    // ---------------------------------------------------------------- detail

    private fun detailState(id: String, season: Int? = null): DetailUiState = runBlocking {
        val item = api.item(id)
        val s = season ?: DetailViewModel.defaultSeason(item)
        val seasons = s?.let { n -> api.season(id, n).let { mapOf(n to SeasonUi(false, it.season, it.episodes)) } }.orEmpty()
        DetailUiState(loading = false, item = item, playAction = DetailViewModel.playActionFor(item), selectedSeason = s, seasons = seasons)
    }

    @Test fun detail_movie() = shot("mobile_detail_movie") {
        DetailContent(detailState("m603"), CastState.DevicesAvailable, DetailActions())
    }

    @Test @Config(qualifiers = PHONE_TALL)
    fun detail_movie_full() = shot("mobile_detail_movie_full") {
        DetailContent(detailState("m603"), CastState.DevicesAvailable, DetailActions(), overviewExpanded = true)
    }

    @Test fun detail_not_available() = shot("mobile_detail_request") {
        val s = detailState("m545611")
        DetailContent(s.copy(playAction = null), CastState.NoDevices, DetailActions())
    }

    @Test fun detail_show() = shot("mobile_detail_show") {
        DetailContent(detailState("s1399"), connected, DetailActions())
    }

    @Test @Config(qualifiers = PHONE_TALL)
    fun detail_show_episodes() = shot("mobile_detail_show_full") {
        DetailContent(detailState("s1399"), connected, DetailActions())
    }

    private fun keanu() = runBlocking {
        val matrix = api.item("m603")
        val p = api.person(matrix.cast.first().id!!)
        val roles = listOf("Neo", "John Wick", "Johnny Utah", "Jack Traven", "Kevin Lomax", "John Constantine")
        val credits = (listOf(matrix) + matrix.similar).distinctBy { it.id }.mapIndexed { i, c ->
            app.ftbtv.core.model.Card(c.id, c.kind, c.title, "${roles[i % roles.size]} · ${c.year}", c.year, images = c.images)
        }
        p.copy(
            credits = credits,
            biography = "Keanu Charles Reeves is a Canadian actor. Reeves is known for his roles in Bill & Ted's " +
                "Excellent Adventure, Speed, Point Break, and The Matrix franchise as Neo. He has collaborated with " +
                "major directors such as Stephen Frears, Gus Van Sant and Bernardo Bertolucci. He is the " +
                "recipient of numerous accolades, including a star on the Hollywood Walk of Fame.",
            image = "https://image.tmdb.org/t/p/h632/8RZLOyYGsoRe9p44q3xin9QkMHv.jpg", birthday = "1964-09-02", age = 62, placeOfBirth = "Beirut, Lebanon",
        )
    }

    @Test @Config(qualifiers = PHONE_TALL)
    fun person() = shot("mobile_person") {
        PersonContent(PersonUiState(loading = false, person = keanu()), null, null, PersonActions())
    }

    @Test fun person_loading() = shot("mobile_person_loading") {
        PersonContent(PersonUiState(), "Keanu Reeves", null, PersonActions())
    }

    @Test fun versions_sheet() = shot("mobile_versions_sheet") {
        val sources = runBlocking { api.sources("m603", SourcesRequest(DeviceProfile(), PlayPurpose.Local)).sources }
        Column(Modifier.fillMaxSize().background(Color(0x99000000))) {
            Box(Modifier.weight(0.2f))
            Surface(Modifier.weight(0.8f), color = FtColors.Surface, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                Column(Modifier.padding(top = 24.dp)) {
                    VersionsSheetContent(SourcesUiState(false, sources.sortedByDescending { it.playable }), {}, {})
                }
            }
        }
    }

    // ---------------------------------------------------------------- downloads

    private fun dl(id: String, phase: app.ftbtv.core.data.downloads.DownloadPhase, bytes: Long, total: Long, reason: String? = null, label: String = "1080p · WEB-DL · DD+ 5.1"): app.ftbtv.core.data.downloads.DownloadEntry {
        val card = runBlocking { api.item(id).toCard() }
        return app.ftbtv.core.data.downloads.DownloadEntry(
            app.ftbtv.core.data.downloads.DownloadRecord(id, card, app.ftbtv.core.model.SourceInfo("v1", label, resolution = "1080p", sizeBytes = total), "video/x-matroska", "$id.mkv", 1, 0),
            app.ftbtv.core.data.downloads.DownloadStatus(phase, bytes, total, reason),
        )
    }

    @Test fun detail_movie_downloading() = shot("mobile_detail_movie_downloading") {
        val e = dl("m603", app.ftbtv.core.data.downloads.DownloadPhase.Running, 3_100_000_000, 7_400_000_000)
        DetailContent(detailState("m603"), CastState.DevicesAvailable, DetailActions(onDownload = {}), downloads = mapOf("m603" to e))
    }

    @Composable
    private fun sheet(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(Color(0x99000000))) {
            Box(Modifier.weight(0.25f))
            Surface(Modifier.weight(0.75f), color = FtColors.Surface, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                Column(Modifier.padding(top = 24.dp)) { content() }
            }
        }
    }

    @Test fun download_sheet() = shot("mobile_download_sheet") {
        sheet { app.ftbtv.feature.mobile.downloads.DownloadSheetContent("The Matrix", app.ftbtv.core.ui.vm.ItemDownloadUiState("m603"), app.ftbtv.feature.mobile.downloads.DownloadSheetActions()) }
    }

    @Test fun download_sheet_progress() = shot("mobile_download_sheet_progress") {
        val e = dl("m603", app.ftbtv.core.data.downloads.DownloadPhase.Running, 3_100_000_000, 7_400_000_000)
        sheet { app.ftbtv.feature.mobile.downloads.DownloadSheetContent("The Matrix", app.ftbtv.core.ui.vm.ItemDownloadUiState("m603", entry = e), app.ftbtv.feature.mobile.downloads.DownloadSheetActions()) }
    }

    @Test fun downloads_screen() = shot("mobile_downloads") {
        val ids = home.rows.flatMap { it.items }.map { it.id }.filter { it.startsWith("m") }.distinct().take(4)
        val entries = listOf(
            dl(ids[0], app.ftbtv.core.data.downloads.DownloadPhase.Done, 7_400_000_000, 7_400_000_000),
            dl(ids[1], app.ftbtv.core.data.downloads.DownloadPhase.Running, 2_000_000_000, 9_100_000_000),
            dl(ids[2], app.ftbtv.core.data.downloads.DownloadPhase.Paused, 500_000_000, 4_300_000_000, reason = "Waiting for Wi-Fi", label = "720p · WEB-DL · AAC 2.0"),
            dl(ids[3], app.ftbtv.core.data.downloads.DownloadPhase.Failed, 0, 8_000_000_000, reason = "Not enough storage"),
        )
        app.ftbtv.feature.mobile.downloads.DownloadsContent(
            app.ftbtv.core.ui.vm.DownloadsUiState(entries, loading = false, usedBytes = 9_900_000_000, freeBytes = 41_000_000_000),
            app.ftbtv.feature.mobile.downloads.DownloadsActions(),
        )
    }

    // ---------------------------------------------------------------- player (landscape)

    private val tracks = TrackLists(
        audio = listOf(
            TrackInfo("a1", TrackType.Audio, "English · E-AC3 5.1", "en", "E-AC3", 6, selected = true),
            TrackInfo("a2", TrackType.Audio, "English · AAC 2.0 · Commentary", "en", "AAC", 2),
            TrackInfo("a3", TrackType.Audio, "Japanese · TrueHD 7.1", "ja", "TrueHD", 8, supported = false),
        ),
        subtitles = listOf(
            TrackInfo("s1", TrackType.Text, "English · SRT", "en", "SRT"),
            TrackInfo("s2", TrackType.Text, "English · SRT · Forced", "en", "SRT", forced = true),
            TrackInfo("s3", TrackType.Text, "Spanish · PGS", "es", "PGS"),
        ),
    )

    private fun playerShot(name: String, state: PlayerUiState, chrome: PlayerChrome = PlayerChrome(), withFrame: Boolean = true) = shot(name) {
        val pb = state.playback.playback
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (withFrame && pb != null) FtImage(pb.item.images.still ?: pb.item.images.backdrop, null, Modifier.fillMaxSize())
            PlayerOverlayContent(state, chrome, CastState.DevicesAvailable, PlayerActions(), backdrop = pb?.item?.images?.backdrop ?: home.hero.first().images.backdrop)
        }
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_playing() {
        val pb = playback("s1399:1:3")
        playerShot("mobile_player_playing", PlayerUiState(PlaybackState(PlaybackPhase.Playing, pb.item.id, pb, positionMs = 1_284_000, durationMs = 3_300_000, bufferedPositionMs = 1_700_000), tracks))
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_subtitle_sync() = shot("mobile_player_subtitle_sync") {
        val pb = playback("m603")
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            FtImage(pb.item.images.backdrop, null, Modifier.fillMaxSize())
            app.ftbtv.feature.mobile.player.SubtitleSyncBar(400, {}, {}, {}, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
        }
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_double_tap() {
        val pb = playback("m603")
        playerShot("mobile_player_seek_feedback", PlayerUiState(PlaybackState(PlaybackPhase.Playing, pb.item.id, pb, positionMs = 2_284_000, durationMs = 8_160_000)),
            PlayerChrome(controlsVisible = false, seekFeedback = 1, seekFeedbackSeconds = 20))
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_waiting() {
        val job = Job("job_1", "m157336", JobKind.Play, JobStatus.Downloading, "Adding cached release to TorBox…", 0.42f)
        val card = runBlocking { api.item("m157336").toCard() }
        val state = PlayerUiState(PlaybackState(PlaybackPhase.Waiting, "m157336", job = job))
        shot("mobile_player_waiting") {
            PlayerOverlayContent(state, PlayerChrome(), CastState.NoDevices, PlayerActions(), backdrop = card.images.backdrop)
        }
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_up_next() {
        val pb = playback("s1399:1:3")
        playerShot("mobile_player_up_next",
            PlayerUiState(PlaybackState(PlaybackPhase.Playing, pb.item.id, pb, positionMs = 3_290_000, durationMs = 3_300_000), upNext = UpNextUi(pb.next!!, 7)),
            PlayerChrome(controlsVisible = false))
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_error_request() {
        val card = runBlocking { api.item("m545611").toCard() }
        val state = PlayerUiState(PlaybackState(PlaybackPhase.Error, "m545611",
            error = ApiError(ErrorType.NoSource, 404, detail = "No cached release that this device can play. You can request it.")))
        shot("mobile_player_error") { PlayerOverlayContent(state, PlayerChrome(), CastState.NoDevices, PlayerActions(), backdrop = card.images.backdrop) }
    }

    private val onlineResults = runBlocking {
        api.searchSubtitles(app.ftbtv.core.model.SubtitleSearchRequest("s1399:1:3", "ps_demo", listOf("en"))).results
    }
    private val online = OnlineSubtitlesUi(
        available = true, language = "en", languages = listOf("en", "es", "fr", "de", "it", "pt", "nl", "sv"),
        searched = true, results = onlineResults, downloadsRemaining = 17,
    )

    /** A landscape bottom sheet over the video frame, as ModalBottomSheet draws it. */
    @Composable
    private fun LandscapeSheet(content: @Composable () -> Unit) {
        val pb = playback("s1399:1:3")
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            FtImage(pb.item.images.still ?: pb.item.images.backdrop, null, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Color(0x99000000)))
            Surface(Modifier.padding(start = 160.dp, end = 160.dp, top = 40.dp).fillMaxSize(), color = FtColors.Surface,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                Column(Modifier.padding(top = 20.dp)) { content() }
            }
        }
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_tracks_sheet() = shot("mobile_player_tracks") {
        LandscapeSheet {
            val withDownload = tracks.copy(subtitles = tracks.subtitles + TrackInfo("9:0", TrackType.Text, "English · OpenSubtitles", "en", "SRT", selected = true, externalId = onlineResults.first().subtitleId))
            TrackSheetContent(withDownload, {}, {}, online = online, style = SubtitleStyle())
        }
    }

    /** Tall landscape so the whole sheet (incl. "Search online…" and "Subtitle appearance…") is visible. */
    @Test @Config(qualifiers = "w891dp-h760dp-land-xxhdpi")
    fun player_tracks_sheet_full() = shot("mobile_player_tracks_full") {
        LandscapeSheet {
            val withDownload = tracks.copy(subtitles = tracks.subtitles + TrackInfo("9:0", TrackType.Text, "English · OpenSubtitles", "en", "SRT", selected = true, externalId = onlineResults.first().subtitleId))
            TrackSheetContent(withDownload, {}, {}, online = online, style = SubtitleStyle())
        }
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_online_subtitles() = shot("mobile_player_online_subtitles") {
        LandscapeSheet { OnlineSubtitlesSheetContent(online.copy(fetchingId = onlineResults[1].subtitleId), {}, {}, {}) }
    }

    @Test @Config(qualifiers = PHONE_LAND)
    fun player_appearance_sheet() = shot("mobile_player_subtitle_appearance") {
        LandscapeSheet { SubtitleAppearanceSheetContent(SubtitleStyle(), {}) }
    }

    // ---------------------------------------------------------------- cast

    @Test fun cast_expanded() = shot("mobile_cast_expanded") {
        val pb = playback("m603")
        CastControlContent(CastPlaybackState(CastPhase.Paused, "Living room TV", pb.item.id, pb.item, pb, positionMs = 2_900_000, durationMs = 8_160_000), CastControlActions())
    }

    @Test fun cast_waiting() = shot("mobile_cast_waiting") {
        val card = runBlocking { api.item("m157336").toCard() }
        CastControlContent(
            CastPlaybackState(CastPhase.Waiting, "Living room TV", card.id, card, job = Job("j", card.id, JobKind.Play, JobStatus.Downloading, progress = 0.6f)),
            CastControlActions(),
        )
    }

    // ---------------------------------------------------------------- account

    @Test fun requests() = shot("mobile_requests") {
        val jobs = runBlocking { api.createRequest("m157336"); api.requests() }
        val titles = runBlocking { jobs.associate { it.itemId to api.item(it.itemId) } }
        RequestsContent(RequestsUiState(false, jobs), titles, CastState.NoDevices, RequestsActions(), now = Instant.now())
    }

    @Test fun requests_empty() = shot("mobile_requests_empty") {
        RequestsContent(RequestsUiState(false, emptyList()), emptyMap(), CastState.NoDevices, RequestsActions())
    }

    @Test fun licence() = shot("mobile_licence") {
        app.ftbtv.feature.mobile.account.LicenceContent(app.ftbtv.core.ui.components.About.paragraphs(File("../../../LICENSE").readText()), {})
    }

    @Test @Config(qualifiers = "w411dp-h1800dp-port-xxhdpi")
    fun settings_updateRefused() = shot("mobile_settings_update_refused") {
        val release = AppRelease(2, "1.1.0", "https://media.example.com/downloads/ftbtv-2-1.1.0.apk", "0".repeat(64))
        SettingsContent(
            SettingsUiState(
                settings = AppSettings(serverUrl = "https://media.example.com"), user = User(1, "alex"), update = UpdateCheck.Available(release), appVersion = "1.0.0 (1)",
                sourceUrl = "https://example.com/ftbtv", releasesUrl = "https://example.com/ftbtv/releases",
                install = app.ftbtv.core.data.update.UpdateProgress.Failed(release, "The update is signed by someone else than the app you have, so it wasn't installed.", refused = true),
            ),
            CastState.NoDevices, SettingsActions(),
        )
    }

    @Test fun settings_invite() = shot("mobile_settings_invite") {
        SettingsContent(
            SettingsUiState(
                user = User(1, "alex", isAdmin = true), appVersion = "1.0.0 (1)",
                invite = app.ftbtv.core.ui.vm.InviteUi(busy = false, code = "ABCD-EFGH-2345", expiresAt = "2027-01-04T09:15:37Z", installUrl = "https://media.example.com/install", serverAddress = "media.example.com"),
            ),
            CastState.NoDevices, SettingsActions(),
        )
    }

    private val lists = runBlocking { api.searchLists("").items }.let { all ->
        app.ftbtv.core.ui.vm.ListsUiState(loading = false, mine = all.take(2).map { it.copy(added = true) }, found = all.mapIndexed { i, l -> l.copy(added = i < 2) })
    }

    @Test fun lists() = shot("mobile_lists") { app.ftbtv.feature.mobile.account.ListsContent(lists, app.ftbtv.feature.mobile.account.ListsActions(onVoice = {})) }

    @Test fun lists_pastedLink() = shot("mobile_lists_link") {
        app.ftbtv.feature.mobile.account.ListsContent(
            lists.copy(mine = emptyList(), query = "https://mdblist.com/lists/sam/best-of", found = emptyList()), app.ftbtv.feature.mobile.account.ListsActions(),
        )
    }

    @Test fun lists_withoutAKey() = shot("mobile_lists_unavailable") {
        app.ftbtv.feature.mobile.account.ListsContent(app.ftbtv.core.ui.vm.ListsUiState(loading = false, available = false), app.ftbtv.feature.mobile.account.ListsActions())
    }

    @Test fun settings() = shot("mobile_settings") {
        val sessions = runBlocking { api.sessions() } + app.ftbtv.core.model.Session("me", "Pixel 9 Pro", app.ftbtv.core.model.DeviceKind.Phone, current = true)
        SettingsContent(
            SettingsUiState(
                settings = AppSettings(serverUrl = "https://media.example.com", quality = Quality.Balanced, preferredAudioLanguage = "en"),
                user = User(1, "alex", isAdmin = true),
                sessions = sessions.sortedByDescending { it.current },
                update = UpdateCheck.Available(AppRelease(2, "1.1.0", "https://media.example.com/downloads/ftbtv-2-1.1.0.apk", "0".repeat(64), "Casting, picture-in-picture and a new Versions sheet.")),
                appVersion = "1.0.0 (1)", demoAvailable = true,
                deviceProfile = DeviceProfile(model = "Pixel 9 Pro", maxWidth = 2400, maxHeight = 1080, videoCodecs = listOf("h264", "hevc", "av1", "vp9"), hdr = listOf("hdr10", "hlg")),
            ),
            CastState.DevicesAvailable, SettingsActions(),
        )
    }

    @Test @Config(qualifiers = PHONE_TALL)
    fun settings_updateDownloading() = shot("mobile_settings_update_downloading") {
        val release = AppRelease(2, "1.1.0", "https://media.example.com/downloads/ftbtv-2-1.1.0.apk", "0".repeat(64), "In-app updates.")
        SettingsContent(
            SettingsUiState(
                user = User(1, "alex"), update = UpdateCheck.Available(release), appVersion = "1.0.0 (1)",
                install = app.ftbtv.core.data.update.UpdateProgress.Downloading(release, 0.42f),
            ),
            CastState.NoDevices, SettingsActions(),
        )
    }

    @Test @Config(qualifiers = PHONE_TALL)
    fun settings_full() = shot("mobile_settings_full") {
        val sessions = runBlocking { api.sessions() }
        SettingsContent(
            SettingsUiState(settings = AppSettings(serverUrl = "https://media.example.com", demoMode = true), user = User(1, "demo"), sessions = sessions, appVersion = "1.0.0 (1)", demoAvailable = true,
                update = UpdateCheck.UpToDate, deviceProfile = DeviceProfile()),
            CastState.NoDevices, SettingsActions(),
        )
    }
}


// ---------------------------------------------------------------- ratings, reviews, subtitle appearance

@OptIn(coil3.annotation.ExperimentalCoilApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class MobileA4ScreenshotTest {
    private val api = FakeFtbtvApi(latencyMs = 0)

    private fun shot(name: String, content: @Composable () -> Unit) = captureRoboImage("build/screenshots/$name.png") {
        CompositionLocalProvider(
            LocalInspectionMode provides true,
            LocalAsyncImagePreviewHandler provides PreviewImages.handler(File("build/screenshot-images"), TmdbSize.W780),
        ) { MobileTheme { Surface(Modifier.fillMaxSize(), color = FtColors.Background) { content() } } }
    }

    private fun detail(id: String) = runBlocking {
        val item = api.item(id)
        DetailUiState(loading = false, item = item, playAction = DetailViewModel.playActionFor(item))
    }

    @Test @Config(qualifiers = PHONE_TALL)
    fun detail_reviews() = shot("mobile_detail_movie_reviews") {
        val s = detail("m693134")
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            DetailContent(s, CastState.DevicesAvailable, DetailActions())
        }
    }

    @Test fun detail_rotten() = shot("mobile_detail_rotten") {
        DetailContent(detail("m526896"), CastState.NoDevices, DetailActions())
    }

    @Test fun review_sheet() = shot("mobile_review_sheet") {
        val item = runBlocking { api.item("m603") }
        Column(Modifier.fillMaxSize().background(Color(0x99000000))) {
            Box(Modifier.weight(0.25f))
            Surface(Modifier.weight(0.75f), color = FtColors.Surface, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
                Column(Modifier.padding(top = 28.dp)) {
                    app.ftbtv.feature.mobile.detail.ReviewSheetContent(item.reviews.first(), item.title)
                }
            }
        }
    }

    @Test fun subtitle_appearance() = shot("mobile_subtitle_appearance") {
        SubtitleAppearanceContent(SubtitleStyle(), {}, {})
    }

    @Test fun subtitle_appearance_custom() = shot("mobile_subtitle_appearance_custom") {
        SubtitleAppearanceContent(
            SubtitleStyle(app.ftbtv.core.data.settings.SubtitleSize.Large, app.ftbtv.core.data.settings.SubtitleColor.Yellow,
                app.ftbtv.core.data.settings.SubtitleBackground.Black, app.ftbtv.core.data.settings.SubtitleEdge.None,
                app.ftbtv.core.data.settings.SubtitlePosition.High, bold = true),
            {}, {},
        )
    }
}

const val PHONE = "w411dp-h891dp-port-xxhdpi"
const val PHONE_TALL = "w411dp-h1800dp-port-xxhdpi"
const val PHONE_LAND = "w891dp-h411dp-land-xxhdpi"

