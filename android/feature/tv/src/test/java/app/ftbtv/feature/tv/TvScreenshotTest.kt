package app.ftbtv.feature.tv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.compose.LocalAsyncImagePreviewHandler
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.PreviewImages
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.core.ui.vm.SearchUiState
import app.ftbtv.feature.tv.account.RequestsContent
import app.ftbtv.feature.tv.account.SettingsActions
import app.ftbtv.feature.tv.account.SettingsContent
import app.ftbtv.feature.tv.browse.BrowseContent
import app.ftbtv.feature.tv.browse.SearchContent
import app.ftbtv.feature.tv.detail.DetailActions
import app.ftbtv.feature.tv.detail.DetailContent
import app.ftbtv.feature.tv.detail.TvPersonContent
import app.ftbtv.feature.tv.detail.ReviewKeys
import app.ftbtv.feature.tv.account.SubtitleAppearanceContent
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitleBackground
import app.ftbtv.core.data.settings.SubtitleEdge
import app.ftbtv.core.ui.components.RatingBadge
import app.ftbtv.core.ui.components.RatingBadgesRow
import app.ftbtv.core.ui.components.MetacriticTier
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.home.HomeContent
import app.ftbtv.feature.tv.login.LoginActions
import app.ftbtv.feature.tv.login.LoginContent
import app.ftbtv.feature.tv.login.ServerActions
import app.ftbtv.feature.tv.login.ServerContent
import app.ftbtv.core.data.net.ServerProblem
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.feature.tv.player.PlayerActions
import app.ftbtv.feature.tv.player.PlayerContent
import app.ftbtv.feature.tv.player.PlayerPanel
import app.ftbtv.feature.tv.shell.NavRail
import app.ftbtv.feature.tv.shell.TopDest
import app.ftbtv.feature.tv.ui.FtTvTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Screenshots of every TV screen's stateless content at 1920x1080 (960x540 dp, xhdpi), dark, with real TMDB art
 * (downloaded once into build/screenshot-images-w780; offline → placeholders).
 * `./gradlew :feature:tv:recordRoborazziDebug` writes build/screenshots/ (not kept in git).
 */
@OptIn(coil3.annotation.ExperimentalCoilApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-night-xhdpi")
class TvScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val images = PreviewImages.handler(File("build/screenshot-images-w780"), TmdbSize.W780)

    @Before fun dpadMode() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    }

    private fun shot(name: String, settleMs: Long = 1_200, keys: List<androidx.compose.ui.input.key.Key> = emptyList(), content: @Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true, LocalAsyncImagePreviewHandler provides images) {
                FtTvTheme { content() }
            }
        }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(settleMs)
        rule.waitForIdle()
        for (k in keys) {
            rule.onRoot().performKeyInput { pressKey(k) }
            rule.mainClock.advanceTimeBy(800)
            rule.waitForIdle()
        }
        rule.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    /** Top-level screens are shown with the (collapsed) navigation rail, as in the app. */
    @Composable
    private fun WithRail(top: TopDest, expanded: Boolean = false, content: @Composable () -> Unit) {
        val requesters = remember { TopDest.entries.associateWith { FocusRequester() } }
        Box(Modifier.fillMaxSize()) {
            content()
            NavRail(top, {}, requesters, {}, Modifier.align(Alignment.CenterStart), forceExpanded = expanded)
        }
    }

    @Test fun login_deviceCode() = shot("tv_01_login_device_code") { LoginContent(TvSamples.login, LoginActions()) }

    @Test fun login_password() = shot("tv_01b_login_password") {
        LoginContent(TvSamples.login.copy(mode = app.ftbtv.core.ui.vm.LoginMode.Password, username = "alex", error = "Wrong username or password."), LoginActions())
    }

    @Test fun server_firstRun() = shot("tv_00_server_first_run") { ServerContent(ServerSetupUiState(), ServerActions()) }

    @Test fun server_checking() = shot("tv_00b_server_checking") {
        ServerContent(ServerSetupUiState(address = "media.example.com", checking = true), ServerActions(onDemo = {}))
    }

    @Test fun server_localWithoutHttps() = shot("tv_00c_server_local_http") {
        ServerContent(
            ServerSetupUiState(address = "192.168.1.10", httpSuggestion = "http://192.168.1.10:8000", problem = ServerProblem.Unreachable,
                error = "Can't reach 192.168.1.10. Check the address and that the server is running, and that this device is on the same network."),
            ServerActions(),
        )
    }

    @Test fun server_change_certificate() = shot("tv_00d_server_change") {
        ServerContent(
            ServerSetupUiState(address = "tv.example.com", current = "https://media.example.com", problem = ServerProblem.Certificate,
                error = "The security certificate of tv.example.com isn't valid today. Check this device's date and time; if they're right, the server's certificate has expired."),
            ServerActions(onCancel = {}), signedIn = true,
        )
    }

    @Test fun home_heroFocused() = shot("tv_02_home_hero_focused") {
        WithRail(TopDest.Home) { HomeContent(TvSamples.home, {}, {}, {}, {}) }
    }

    @Test fun home_cardOptions() = shot("tv_03d_home_card_options") {
        val card = TvSamples.home.rows.first { it.id == app.ftbtv.core.model.RowIds.NEXT_UP }.items.first()
        WithRail(TopDest.Home) { HomeContent(TvSamples.home, {}, {}, {}, {}, initialOptions = card.id) }
    }

    @Test fun home_editRow() = shot("tv_03h_home_edit_row") {
        WithRail(TopDest.Home) { HomeContent(TvSamples.home, {}, {}, {}, {}, initialEdit = "continue") }
    }

    private val castKeys = List(4) { androidx.compose.ui.input.key.Key.DirectionDown } + List(10) { androidx.compose.ui.input.key.Key.DirectionRight }

    @Test fun showDetail_episodeButtons() = shot("tv_13d_show_detail_episode_buttons", settleMs = 2_500, keys = castKeys.take(3)) {
        DetailContent(TvSamples.show, DetailActions())
    }

    @Test fun showDetail_castScrolled() = shot("tv_13c_show_detail_cast_scrolled", settleMs = 2_500, keys = castKeys) {
        val item = TvSamples.show.item!!
        val cast = List(16) { item.cast[it % item.cast.size].copy(id = "p$it") }
        DetailContent(TvSamples.show.copy(item = item.copy(cast = cast)), DetailActions())
    }

    @Test fun home_moods() = shot("tv_03i_home_moods", settleMs = 2_000) { MoodsShot(null, "horror") }

    @Test fun home_moodOpen() = shot("tv_03j_home_mood_open", settleMs = 2_000) { MoodsShot("horror", "horror") }

    @Test fun home_newPicks() = shot("tv_03k_home_new_picks", settleMs = 2_000) { MoodsShot(null, "new-picks") }

    @androidx.compose.runtime.Composable
    private fun MoodsShot(open: String?, focus: String) = WithRail(TopDest.Home) {
        HomeContent(TvSamples.homeWithMoods(open), {}, {}, {}, {}, initialFocusKey = FocusKeys.card("moods", focus))
    }

    @Test fun home_cardFocused() = shot("tv_03_home_card_focused") {
        val row = TvSamples.home.rows.first { it.items.size >= 4 && it.style == app.ftbtv.core.model.RowStyle.Poster }
        WithRail(TopDest.Home) { HomeContent(TvSamples.home, {}, {}, {}, {}, initialFocusKey = FocusKeys.card(row.id, row.items[2].id)) }
    }

    @Test fun home_cardFocusedWithDetails() = shot("tv_03b_home_card_details", settleMs = 2_000) {
        val row = TvSamples.home.rows.first { it.items.size >= 4 && it.style == app.ftbtv.core.model.RowStyle.Poster }
        val api = app.ftbtv.core.data.fake.FakeFtbtvApi(latencyMs = 0)
        val details = TvSamples.home.rows.flatMap { it.items }.map { it.id }.distinct().take(40)
            .mapNotNull { id -> runCatching { kotlinx.coroutines.runBlocking { id to api.item(id) } }.getOrNull() }.toMap()
        WithRail(TopDest.Home) {
            HomeContent(TvSamples.home, {}, {}, {}, {}, initialFocusKey = FocusKeys.card(row.id, row.items[1].id), details = details)
        }
    }

    /**
     * Regression: an episode hero with a logo, rating badges, a 2-line overview and cast is taller than the hero area.
     * The buttons used to be squeezed into the leftover few dp (label and icon cut to slivers); they must stay whole.
     */
    @Test fun home_heroEpisodeOverflow() = shot("tv_02b_home_hero_episode_overflow", settleMs = 2_000) {
        val api = app.ftbtv.core.data.fake.FakeFtbtvApi(latencyMs = 0)
        val base = kotlinx.coroutines.runBlocking { api.item("s1399:1:3") }
        val show = kotlinx.coroutines.runBlocking { api.item("s1399") }
        val logo = show.images.poster
        val detail = base.copy(
            images = base.images.copy(logo = logo),
            overview = "Red arrives in Saffron City to find Team Rocket's fingerprints everywhere. When he rescues a " +
                "Silph Co. secretary, he learns that the company's president is being held captive on the top floor.",
            contentRating = "U",
            ratings = show.ratings,
            progress = app.ftbtv.core.model.Progress(240_000, 1_260_000, false, 19f, "2026-12-29T10:00:00Z"),
            cast = listOf("Junko Takeuchi", "Takuya Eguchi", "Tomokazu Sugita", "Minoru Inaba")
                .map { app.ftbtv.core.model.Person(it) },
        )
        val card = app.ftbtv.core.model.Card(
            id = detail.id, kind = detail.kind, title = detail.title, subtitle = detail.subtitle,
            images = detail.images, progress = detail.progress, overview = detail.overview,
        )
        val state = TvSamples.home.copy(hero = listOf(card) + TvSamples.home.hero.take(4))
        WithRail(TopDest.Home) { HomeContent(state, {}, {}, {}, {}, details = mapOf(card.id to detail)) }
    }

    /** Moving down the rows: the focused row's heading sits at the top of the rows area, the previous row is gone. */
    @Test fun home_lowerRowFocused() = shot("tv_03c_home_lower_row", settleMs = 2_000) {
        val rows = TvSamples.home.rows.filter { it.items.size >= 3 }
        val row = rows[minOf(2, rows.size - 1)]
        val api = app.ftbtv.core.data.fake.FakeFtbtvApi(latencyMs = 0)
        val details = row.items.take(3).mapNotNull { c -> runCatching { kotlinx.coroutines.runBlocking { c.id to api.item(c.id) } }.getOrNull() }.toMap()
        WithRail(TopDest.Home) {
            HomeContent(TvSamples.home, {}, {}, {}, {}, initialFocusKey = FocusKeys.card(row.id, row.items[1].id), details = details)
        }
    }

    /** Next up: an episode that aired this week carries a NEW flag. */
    @Test fun home_nextUpNew() = shot("tv_03e_home_next_up_new", settleMs = 2_000) {
        val row = TvSamples.home.rows.first { it.id == app.ftbtv.core.model.RowIds.NEXT_UP }
        WithRail(TopDest.Home) { HomeContent(TvSamples.home, {}, {}, {}, {}, initialFocusKey = FocusKeys.card(row.id, row.items.first().id)) }
    }

    /** Continue watching: the top area previews the focused episode (show logo, episode, details, overview). */
    @Test fun home_continueFocused() = shot("tv_03g_home_continue_focused", settleMs = 2_000) {
        val row = TvSamples.home.rows.first { it.id == app.ftbtv.core.model.RowIds.CONTINUE }
        val card = row.items.first { app.ftbtv.core.model.ItemIds.kindOf(it.id) == app.ftbtv.core.model.ItemKind.Episode }
        val api = app.ftbtv.core.data.fake.FakeFtbtvApi(latencyMs = 0)
        val details = row.items.mapNotNull { c -> runCatching { kotlinx.coroutines.runBlocking { c.id to api.item(c.id) } }.getOrNull() }.toMap()
        WithRail(TopDest.Home) { HomeContent(TvSamples.home, {}, {}, {}, {}, initialFocusKey = FocusKeys.card(row.id, card.id), details = details) }
    }

    /** Coming soon: next episodes of shows you watch, flagged with their air day. */
    @Test fun home_comingSoon() = shot("tv_03f_home_coming_soon", settleMs = 2_000) {
        val row = TvSamples.home.rows.first { it.id == app.ftbtv.core.model.RowIds.UPCOMING }
        WithRail(TopDest.Home) { HomeContent(TvSamples.home, {}, {}, {}, {}, initialFocusKey = FocusKeys.card(row.id, row.items.first().id)) }
    }

    @Test fun home_loading() = shot("tv_04_home_loading") { WithRail(TopDest.Home) { HomeContent(HomeUiState(loading = true), {}, {}, {}, {}) } }

    @Test fun home_railExpanded() = shot("tv_05_home_rail_expanded") {
        WithRail(TopDest.Home, expanded = true) { HomeContent(TvSamples.home, {}, {}, {}, {}) }
    }

    @Test fun browse() = shot("tv_06_browse_movies") {
        WithRail(TopDest.Movies) { BrowseContent(TvSamples.browse, {}, {}, {}, {}, {}) }
    }

    @Test fun browse_genres() = shot("tv_07_browse_genre_panel") {
        WithRail(TopDest.Movies) { BrowseContent(TvSamples.browse, {}, {}, {}, {}, {}, genrePanelOpen = true) }
    }

    @Test fun search_results() = shot("tv_08_search_results") {
        WithRail(TopDest.Search) {
            SearchContent(TvSamples.search, listOf("dune", "breaking bad"), TvSamples.popular, {}, {}, {}, {},
                initialFocusKey = FocusKeys.grid(TvSamples.search.results.items.first().id), editOnFocus = false)
        }
    }

    @Test fun search_empty() = shot("tv_09_search_suggestions") {
        WithRail(TopDest.Search) {
            SearchContent(SearchUiState(), listOf("dune", "breaking bad", "the bear"), TvSamples.popular, {}, {}, {}, {}, editOnFocus = false,
                onVoice = {}, onClearRecent = {})
        }
    }

    /** My list (replaced Library): Continue watching, Watchlist, Shows you follow, Recently watched. */
    @Test fun myList() = shot("tv_10_my_list", settleMs = 2_000) {
        val state = HomeUiState(loading = false, rows = kotlinx.coroutines.runBlocking { app.ftbtv.core.data.fake.FakeFtbtvApi(latencyMs = 0).myList() }.rows)
        val row = state.rows.first { it.id == app.ftbtv.core.model.RowIds.FOLLOWING }
        WithRail(TopDest.MyList) { HomeContent(state, {}, {}, {}, {}, initialFocusKey = FocusKeys.card(row.id, row.items.first().id)) }
    }

    @Test fun myList_empty() = shot("tv_10b_my_list_empty") {
        WithRail(TopDest.MyList) {
            HomeContent(HomeUiState(loading = false), {}, {}, {}, {}, emptyTitle = "Your list is empty",
                emptyMessage = "Add titles to your watchlist or follow a show. What you watch shows up here too.")
        }
    }

    @Test fun movieDetail() = shot("tv_11_movie_detail") {
        DetailContent(TvSamples.movie, DetailActions(), bestSource = TvSamples.movieSources.first { it.playable })
    }

    @Test fun showDetail() = shot("tv_12_show_detail") { DetailContent(TvSamples.show, DetailActions()) }

    @Test fun person() = shot("tv_12b_person") { TvPersonContent(TvSamples.person, null, null, {}, {}) }

    @Test fun personBioExpanded() = shot("tv_12c_person_bio") {
        TvPersonContent(TvSamples.person, null, null, {}, {}, bioExpandedInitially = true)
    }

    @Test fun personLoading() = shot("tv_12d_person_loading") {
        TvPersonContent(app.ftbtv.core.ui.vm.PersonUiState(), "Keanu Reeves", null, {}, {})
    }

    @Test fun showDetail_episodes() = shot("tv_13_show_detail_episodes") {
        DetailContent(TvSamples.show, DetailActions(), initialFocusKey = FocusKeys.episode("s1399:1:3"))
    }

    /** Focusing an episode previews it at the top of the show's page (still, title, details, overview). */
    @Test fun showDetail_episodePreview() = shot("tv_13b_show_detail_episode_preview", settleMs = 2_000) {
        DetailContent(TvSamples.show, DetailActions(), initialFocusKey = FocusKeys.episode("s1399:1:4"))
    }

    @Test fun sourcesPanel() = shot("tv_14_sources_panel") {
        DetailContent(TvSamples.movie, DetailActions(), sources = TvSamples.sourcesOpen)
    }

    @Composable
    private fun FakeFrame() {
        FtImage(TvSamples.art.backdrop, null, Modifier.fillMaxSize())
    }

    @Test fun player_overlay() = shot("tv_15_player_overlay") {
        PlayerContent(TvSamples.playerPlaying, TvSamples.art, PlayerActions(), video = { FakeFrame() }, initialOverlay = true)
    }

    @Test fun player_audioPanel() = shot("tv_16_player_audio_panel") {
        PlayerContent(TvSamples.playerPlaying, TvSamples.art, PlayerActions(), video = { FakeFrame() }, initialOverlay = true, initialPanel = PlayerPanel.Audio)
    }

    @Test fun player_waiting() = shot("tv_17_player_waiting_202") {
        PlayerContent(TvSamples.playerWaiting, TvSamples.showArt, PlayerActions())
    }

    @Test fun player_upNext() = shot("tv_18_player_up_next") {
        PlayerContent(TvSamples.playerUpNext, TvSamples.art, PlayerActions(), video = { FakeFrame() })
    }

    @Test fun player_error() = shot("tv_19_player_error") {
        PlayerContent(TvSamples.playerError, TvSamples.errorArt, PlayerActions())
    }

    @Test fun requests() = shot("tv_20_requests") {
        WithRail(TopDest.Requests) { RequestsContent(TvSamples.requests, TvSamples.requestTitles, {}, {}) }
    }

    @Test fun settings() = shot("tv_21_settings") {
        WithRail(TopDest.Settings) { SettingsContent(TvSamples.settings, SettingsActions()) }
    }

    /** Tall canvas so the About section (update download in progress) is in view. */
    @Test @Config(qualifiers = "w960dp-h1600dp-port-television-night-xhdpi")
    fun settings_updateDownloading() = shot("tv_21b_settings_update_downloading") {
        val release = TvSamples.settings.update.let { (it as app.ftbtv.core.ui.vm.UpdateCheck.Available).release }
        WithRail(TopDest.Settings) {
            SettingsContent(TvSamples.settings.copy(install = app.ftbtv.core.data.update.UpdateProgress.Downloading(release, 0.42f)), SettingsActions())
        }
    }

    @Test @Config(qualifiers = "w960dp-h1600dp-port-television-night-xhdpi")
    fun settings_about() = shot("tv_21c_settings_about") {
        WithRail(TopDest.Settings) {
            val restorer = app.ftbtv.feature.tv.focus.rememberFocusRestorer().apply { memory.onFocused("notices") }
            SettingsContent(TvSamples.settings, SettingsActions(), restorer = restorer)
        }
    }

    @Test @Config(qualifiers = "w960dp-h1800dp-port-television-night-xhdpi")
    fun settings_updateRefused() = shot("tv_21d_settings_update_refused") {
        val release = (TvSamples.settings.update as app.ftbtv.core.ui.vm.UpdateCheck.Available).release
        WithRail(TopDest.Settings) {
            SettingsContent(
                TvSamples.settings.copy(
                    sourceUrl = "https://example.com/ftbtv", releasesUrl = "https://example.com/ftbtv/releases",
                    install = app.ftbtv.core.data.update.UpdateProgress.Failed(release, "The update is signed by someone else than the app you have, so it wasn't installed.", refused = true),
                ),
                SettingsActions(),
            )
        }
    }

    private val lists = app.ftbtv.core.ui.vm.ListsUiState(
        loading = false, mine = listOf(TvSamples.lists[1], TvSamples.lists[2]).map { it.copy(added = true) },
        found = TvSamples.lists.mapIndexed { i, l -> l.copy(added = i in 1..2) },
    )

    @Test fun lists() = shot("tv_30_lists") { app.ftbtv.feature.tv.account.ListsContent(lists, app.ftbtv.feature.tv.account.ListsActions(), onVoice = {}) }

    @Test fun lists_options() = shot("tv_30b_lists_options") {
        app.ftbtv.feature.tv.account.ListsContent(lists, app.ftbtv.feature.tv.account.ListsActions(), initialOptions = lists.mine[1].id)
    }

    @Test fun lists_withoutAKey() = shot("tv_30c_lists_unavailable") {
        app.ftbtv.feature.tv.account.ListsContent(app.ftbtv.core.ui.vm.ListsUiState(loading = false, available = false), app.ftbtv.feature.tv.account.ListsActions())
    }

    @Test fun licence() = shot("tv_21e_licence") {
        app.ftbtv.feature.tv.account.LicenceContent(app.ftbtv.core.ui.components.About.paragraphs(File("../../../LICENSE").readText()))
    }

    // ---- Ratings, reviews, subtitles

    @Test fun movieDetail_reviews() = shot("tv_22_movie_detail_reviews") {
        DetailContent(TvSamples.movie, DetailActions(), bestSource = TvSamples.movieSources.first { it.playable }, initialFocusKey = ReviewKeys.card(1))
    }

    @Test fun reviewPanel() = shot("tv_23_review_panel") {
        DetailContent(TvSamples.movie, DetailActions(), initialFocusKey = ReviewKeys.card(0), initialReview = 0)
    }

    @Test fun subtitleAppearance() = shot("tv_24_subtitle_appearance") {
        SubtitleAppearanceContent(SubtitleStyle(), {})
    }

    @Test fun subtitleAppearance_custom() = shot("tv_25_subtitle_appearance_custom") {
        SubtitleAppearanceContent(SubtitleStyle(SubtitleSize.Large, SubtitleColor.Yellow, SubtitleBackground.SemiTransparent, SubtitleEdge.None, bold = true), {}, focusKey = "sub:bg")
    }

    @Test fun player_subtitlesPanel() = shot("tv_26_player_subtitles_panel") {
        PlayerContent(TvSamples.playerSubtitles, TvSamples.art, PlayerActions(), video = { FakeFrame() }, initialOverlay = true, initialPanel = PlayerPanel.Subtitles)
    }

    @Test fun player_onlineSubtitles() = shot("tv_27_player_online_subtitles") {
        PlayerContent(TvSamples.playerOnline, TvSamples.art, PlayerActions(), video = { FakeFrame() }, initialOverlay = true, initialPanel = PlayerPanel.OnlineSubtitles)
    }

    @Test fun player_appearancePanel() = shot("tv_28_player_subtitle_appearance") {
        PlayerContent(TvSamples.playerPlaying, TvSamples.art, PlayerActions(), video = { FakeFrame() }, initialOverlay = true, initialPanel = PlayerPanel.Appearance)
    }

    /** Not shipped: checks every badge state (fresh/rotten, upright/spilled, Metacritic bands, TMDB fallback). */
    @Test fun player_syncPanel() = shot("tv_29_player_subtitle_sync") {
        val st = TvSamples.playerPlaying.let { it.copy(playback = it.playback.copy(subtitleDelayMs = -300)) }
        PlayerContent(st, TvSamples.art, PlayerActions(onSubtitleDelay = {}), video = { FakeFrame() }, initialOverlay = false, initialPanel = PlayerPanel.Sync)
    }

    @Test fun ratingBadges_gallery() = shot("tv_zz_rating_badges_gallery") {
        androidx.compose.foundation.layout.Column(
            Modifier.fillMaxSize().background(app.ftbtv.core.ui.theme.FtColors.Background).padding(app.ftbtv.core.ui.theme.FtSpacing.xxl),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(app.ftbtv.core.ui.theme.FtSpacing.xl),
        ) {
            val big = app.ftbtv.feature.tv.ui.TvType.meta
            RatingBadgesRow(listOf(RatingBadge.Tomatometer(83, true), RatingBadge.Audience(85, true), RatingBadge.Imdb(8.7), RatingBadge.Metacritic(73, MetacriticTier.Favorable)), height = 20.dp, textStyle = big)
            RatingBadgesRow(listOf(RatingBadge.Tomatometer(15, false), RatingBadge.Audience(45, false), RatingBadge.Imdb(5.2), RatingBadge.Metacritic(35, MetacriticTier.Unfavorable)), height = 20.dp, textStyle = big)
            RatingBadgesRow(listOf(RatingBadge.Metacritic(52, MetacriticTier.Mixed), RatingBadge.Tmdb(7.4)), height = 20.dp, textStyle = big)
            RatingBadgesRow(listOf(RatingBadge.Tomatometer(92, true), RatingBadge.Audience(95, true), RatingBadge.Tomatometer(15, false), RatingBadge.Audience(40, false)), height = 64.dp, textStyle = big.copy(fontSize = androidx.compose.ui.unit.TextUnit(28f, androidx.compose.ui.unit.TextUnitType.Sp)))
        }
    }
}
