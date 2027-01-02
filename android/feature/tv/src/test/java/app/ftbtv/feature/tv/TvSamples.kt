package app.ftbtv.feature.tv

import app.ftbtv.core.data.api.ApiError
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Session
import app.ftbtv.core.model.SourcesRequest
import app.ftbtv.core.model.User
import app.ftbtv.core.player.PlaybackPhase
import app.ftbtv.core.player.PlaybackState
import app.ftbtv.core.player.TrackInfo
import app.ftbtv.core.player.TrackLists
import app.ftbtv.core.player.TrackType
import app.ftbtv.core.ui.vm.BrowseUiState
import app.ftbtv.core.ui.vm.DetailUiState
import app.ftbtv.core.ui.vm.DetailViewModel
import app.ftbtv.core.ui.vm.DeviceCodeStatus
import app.ftbtv.core.ui.vm.DeviceCodeUi
import app.ftbtv.core.ui.vm.HomeUiState
import app.ftbtv.core.ui.vm.LoginMode
import app.ftbtv.core.ui.vm.LoginUiState
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.PlayerUiState
import app.ftbtv.core.ui.vm.RequestsUiState
import app.ftbtv.core.ui.vm.SearchUiState
import app.ftbtv.core.ui.vm.SeasonUi
import app.ftbtv.core.ui.vm.SettingsUiState
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.core.ui.vm.UpNextUi
import app.ftbtv.core.ui.vm.OnlineSubtitlesUi
import app.ftbtv.core.model.SubtitleSearchRequest
import app.ftbtv.core.ui.vm.UpdateCheck
import app.ftbtv.feature.tv.player.ArtHint
import app.ftbtv.core.ui.vm.PersonUiState
import app.ftbtv.core.model.Card
import kotlinx.coroutines.runBlocking

/** Realistic UI states built from [FakeFtbtvApi] (the demo-mode data: real TMDB art and ids). */
object TvSamples {
    private val api = FakeFtbtvApi(latencyMs = 0)

    /** A 1080p SDR TV (Chromecast with Google TV HD-like), so the Versions list shows playable and unplayable rows. */
    val profile = DeviceProfile(
        model = "Chromecast HD", formFactor = FormFactor.Tv, maxWidth = 1920, maxHeight = 1080,
        videoCodecs = listOf("h264", "hevc"), audioDecode = listOf("aac", "ac3", "eac3", "mp3", "opus", "flac"),
        audioPassthrough = listOf("ac3", "eac3"),
    )

    val login = LoginUiState(
        mode = LoginMode.DeviceCode,
        deviceStatus = DeviceCodeStatus.Waiting,
        deviceCode = DeviceCodeUi("DEMO-1234", "https://media.example.com/link", "https://media.example.com/link?code=DEMO-1234", 0),
        serverUrl = "https://media.example.com",
        demoAvailable = true,
    )

    val home: HomeUiState = runBlocking { api.home().let { HomeUiState(loading = false, hero = it.hero, rows = it.rows) } }

    fun homeWithMoods(open: String?): HomeUiState = runBlocking {
        val row = open?.let { api.mood(it) }?.let { m -> app.ftbtv.core.model.Row("mood:${m.id}", m.name, items = m.items) }
        val at = home.rows.indexOfFirst { it.id.startsWith("picks:") }
        home.copy(
            rows = home.rows.take(at) + listOfNotNull(app.ftbtv.core.model.Row("moods", "What do you feel like watching?"), row) + home.rows.drop(at),
            moods = api.moods().moods, openMood = open, canRefreshPicks = true,
        )
    }

    val lists = runBlocking { api.searchLists("").items }

    val browse: BrowseUiState = runBlocking {
        val p1 = api.browse(MediaType.Movie, BrowseSort.Popular, null, 1)
        val p2 = api.browse(MediaType.Movie, BrowseSort.Popular, null, 2)
        BrowseUiState(
            type = MediaType.Movie, sort = BrowseSort.Popular, genres = api.genres().movie,
            list = PagedList(p1.items + p2.items, 2, p1.totalPages),
        )
    }

    val search: SearchUiState = runBlocking {
        val r = api.search("the", 1)
        SearchUiState("the", PagedList(r.items, r.page, r.totalPages))
    }

    val popular: PagedList<app.ftbtv.core.model.Card> = runBlocking {
        val r = api.browse(MediaType.Movie, BrowseSort.Trending, null, 1)
        PagedList(r.items, 1, r.totalPages)
    }

    val movieSources: List<app.ftbtv.core.model.SourceInfo> = runBlocking { api.sources("m693134", SourcesRequest(profile)).sources }

    /** Keanu Reeves with a real-looking bio and a filmography built from demo titles. */
    val person: PersonUiState = runBlocking {
        val matrix = api.item("m603")
        val p = api.person(matrix.cast.first().id!!)
        val roles = listOf("Neo", "John Wick", "Johnny Utah", "Jack Traven", "Kevin Lomax", "John Constantine", "Ted", "Shane")
        val credits = (listOf(matrix) + matrix.similar).distinctBy { it.id }.mapIndexed { i, c ->
            Card(c.id, c.kind, c.title, "${roles[i % roles.size]} · ${c.year}", c.year, images = c.images, inLibrary = c.inLibrary)
        }
        PersonUiState(
            loading = false,
            person = p.copy(
                biography = "Keanu Charles Reeves is a Canadian actor. Reeves is known for his roles in Bill & Ted's " +
                    "Excellent Adventure, Speed, Point Break, and The Matrix franchise as Neo. He has collaborated with " +
                    "major directors such as Stephen Frears, Gus Van Sant and Bernardo Bertolucci. He is the recipient " +
                    "of numerous accolades, including a star on the Hollywood Walk of Fame. Reeves was born in Beirut " +
                    "and grew up in Toronto, where he began acting in theatre and television before moving to Los Angeles.",
                image = "https://image.tmdb.org/t/p/h632/8RZLOyYGsoRe9p44q3xin9QkMHv.jpg", birthday = "1964-09-02", age = 62, placeOfBirth = "Beirut, Lebanon", credits = credits,
            ),
        )
    }

    val movie: DetailUiState = runBlocking {
        val item = api.item("m693134")
        DetailUiState(loading = false, item = item, playAction = DetailViewModel.playActionFor(item))
    }

    val show: DetailUiState = runBlocking {
        val item = api.item("s1399")
        val season = api.season("s1399", 1)
        DetailUiState(
            loading = false, item = item, playAction = DetailViewModel.playActionFor(item), selectedSeason = 1,
            seasons = mapOf(1 to SeasonUi(false, season.season, season.episodes)),
        )
    }

    val sourcesOpen = SourcesUiState(loading = false, sources = movieSources)

    private val playback = runBlocking { (api.play(PlayRequest("s1399:1:3", profile)) as PlayResult.Ready).playback }

    val tracks = TrackLists(
        audio = listOf(
            TrackInfo("a1", TrackType.Audio, "English · E-AC3 5.1", "en", "E-AC3", 6, selected = true),
            TrackInfo("a2", TrackType.Audio, "English · TrueHD 7.1 Atmos", "en", "TrueHD", 8, supported = false),
            TrackInfo("a3", TrackType.Audio, "Spanish · AC3 5.1", "es", "AC3", 6),
        ),
        subtitles = listOf(
            TrackInfo("s1", TrackType.Text, "English · SRT", "en", "SRT"),
            TrackInfo("s2", TrackType.Text, "English · SDH · PGS", "en", "PGS"),
            TrackInfo("s3", TrackType.Text, "French · SRT", "fr", "SRT"),
        ),
    )

    val playerPlaying = PlayerUiState(
        playback = PlaybackState(
            phase = PlaybackPhase.Playing, itemId = playback.item.id, playback = playback,
            positionMs = 1_517_000, durationMs = 3_720_000, bufferedPositionMs = 1_790_000,
        ),
        tracks = tracks,
    )

    val art = ArtHint(playback.item.title, playback.item.subtitle, playback.item.images.backdrop)
    val showArt = runBlocking { api.item("m872585").let { ArtHint(it.title, "2023  ·  Movie", it.images.backdrop) } }

    private val onlineResults = runBlocking { api.searchSubtitles(SubtitleSearchRequest(playback.item.id, playback.playSessionId, listOf("en"))).results }

    val online = OnlineSubtitlesUi(
        available = true, language = "en", languages = listOf("en", "es", "fr", "de", "it", "pt", "nl", "sv"),
        searched = true, results = onlineResults, downloadsRemaining = 17,
    )

    /** Subtitles panel: an OpenSubtitles download is attached and selected. */
    val playerSubtitles = playerPlaying.copy(
        tracks = tracks.copy(
            subtitles = tracks.subtitles + TrackInfo("9:0", TrackType.Text, "English · OpenSubtitles", "en", "SRT", selected = true, externalId = onlineResults.first().subtitleId),
        ),
        online = online.copy(attachedIds = setOf(onlineResults.first().subtitleId)),
    )

    /** Online results while the second one downloads. */
    val playerOnline = playerPlaying.copy(online = online.copy(fetchingId = onlineResults[1].subtitleId))

    val playerWaiting = PlayerUiState(
        playback = PlaybackState(
            phase = PlaybackPhase.Waiting, itemId = "m872585",
            job = Job("job_1", "m872585", JobKind.Play, JobStatus.Downloading, "Adding to TorBox", 0.42f),
        ),
    )

    val playerUpNext = playerPlaying.copy(
        playback = playerPlaying.playback.copy(positionMs = 3_698_000),
        upNext = playback.next?.let { UpNextUi(it, 7) },
    )

    val playerError = PlayerUiState(
        playback = PlaybackState(
            phase = PlaybackPhase.Error, itemId = "m545611",
            error = ApiError(ErrorType.NoSource, 404, detail = "No cached release that this device can play. You can request it."),
        ),
    )
    val errorArt = runBlocking { api.item("m545611").let { ArtHint(it.title, null, it.images.backdrop) } }

    val requests: RequestsUiState = runBlocking { RequestsUiState(false, api.requests()) }
    val requestTitles = runBlocking { requests.jobs.associate { it.itemId to api.item(it.itemId).toCard() } }

    val settings: SettingsUiState = runBlocking {
        SettingsUiState(
            settings = AppSettings(serverUrl = "https://media.example.com"),
            user = User(1, "demo", isAdmin = true),
            sessions = listOf(Session("sess_me", "Chromecast with Google TV", DeviceKind.Tv, null, "2026-12-27T10:00:00Z", current = true)) + api.sessions(),
            appVersion = "1.0.0 (1)",
            demoAvailable = true,
            deviceProfile = profile,
            update = UpdateCheck.Available(api.appUpdate(1).latest!!),
        )
    }
}
