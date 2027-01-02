package app.ftbtv.core.data.fake

import app.ftbtv.core.data.api.ApiError
import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.model.AdminUser
import app.ftbtv.core.model.AdminUserPatch
import app.ftbtv.core.model.AppRelease
import app.ftbtv.core.model.AppUpdateResponse
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.DeviceKind
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.DeviceStartResponse
import app.ftbtv.core.model.Episode
import app.ftbtv.core.model.GenresResponse
import app.ftbtv.core.model.Health
import app.ftbtv.core.model.HomeResponse
import app.ftbtv.core.model.Images
import app.ftbtv.core.model.InviteResponse
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.PersonDetail
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.LoginRequest
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.MimeTypes
import app.ftbtv.core.model.Paged
import app.ftbtv.core.model.PlayPending
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.Progress
import app.ftbtv.core.model.ProgressEvent
import app.ftbtv.core.model.ProgressRequest
import app.ftbtv.core.model.RegisterRequest
import app.ftbtv.core.model.Resolution
import app.ftbtv.core.model.Row
import app.ftbtv.core.model.RowIds
import app.ftbtv.core.model.RowStyle
import app.ftbtv.core.model.SeasonDetail
import app.ftbtv.core.model.SeasonResponse
import app.ftbtv.core.model.SeasonSummary
import app.ftbtv.core.model.Session
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.model.SourcesRequest
import app.ftbtv.core.model.SourcesResponse
import app.ftbtv.core.model.SubtitleFetchRequest
import app.ftbtv.core.model.SubtitleFile
import app.ftbtv.core.model.SubtitleSearchRequest
import app.ftbtv.core.model.SubtitleSearchResponse
import app.ftbtv.core.model.SubtitleStatus
import app.ftbtv.core.model.Tokens
import app.ftbtv.core.model.ListSearchResponse
import app.ftbtv.core.model.ListsResponse
import app.ftbtv.core.model.AgentRequest
import app.ftbtv.core.model.AgentResponse
import app.ftbtv.core.model.Mood
import app.ftbtv.core.model.MoodResponse
import app.ftbtv.core.model.MoodsResponse
import app.ftbtv.core.model.MdbList
import app.ftbtv.core.model.User
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil

/**
 * In-memory implementation of the whole contract for demo mode, UI development and screenshots.
 *
 * Behaviours worth knowing (see android/README.md):
 * - Anything in the library plays at once (200). Anything else goes 202 → job queued/searching/downloading/ready
 *   over ~3 s → re-POST gives 200, as on the real server.
 * - [FakeData.NO_SOURCE_ITEM] (Everything Everywhere…) returns 404 `no_source`, so "Request" can be demoed.
 * - [FakeData.GONE_FIRST_SOURCE_ITEM] (Pulp Fiction) returns a 404ing stream first; the player's source_gone retry
 *   (with `excludeSourceIds`) then gets a working one.
 * - Streams are public sample MP4s; durations/resume positions are scaled to the sample's real length.
 * - Ratings/reviews: most titles have RT/IMDb/Metacritic scores, Morbius is the "rotten" example, The Boys has none
 *   (TMDB fallback); The Matrix, Dune: Part Two, Game of Thrones and Morbius have reviews.
 * - Subtitles: enabled with a daily quota of [SUBTITLE_QUOTA]; the first English result is a hash match when a
 *   playSessionId is sent; `fetch` returns a demo SRT as a `data:` URI (the player loads it like `/sub/{token}`).
 * - Login accepts any username; password "wrong" fails. Register needs invite code "DEMO". Device login code
 *   "DEMO-1234" is approved on the third poll.
 */
class FakeFtbtvApi(
    private val latencyMs: Long = 250,
    private val clock: () -> Long = System::currentTimeMillis,
) : FtbtvApi {

    private val mutex = Mutex()
    private val library = FakeData.initialLibrary.toMutableSet()
    private val watchlist = linkedSetOf("m157336", "s100088", "m496243", "s94605", "s126308")
    private val follows = linkedSetOf("s95396", "s100088", "s82856")
    private val progress = mutableMapOf<String, Progress>()
    private val dismissed = mutableSetOf<String>()
    private val myListIds = mutableListOf(14L)
    private val jobs = linkedMapOf<String, FakeJob>()
    private val sessions = mutableListOf(
        Session("sess_tv", "Living room TV", DeviceKind.Tv, iso(-30L * DAY), iso(-2 * HOUR), current = false),
        Session("sess_tablet", "Galaxy Tab S9", DeviceKind.Tablet, iso(-60L * DAY), iso(-5L * DAY), current = false),
    )
    private var devicePolls = 0
    private var subtitleDownloads = 0
    private val fetchedSubtitles = mutableSetOf<String>()
    private val user = User(1, "demo", isAdmin = true)

    private data class FakeJob(val id: String, val itemId: String, val kind: JobKind, val createdAt: Long, val failMessage: String? = null)

    init {
        val now = clock()
        fun watchedUpTo(showId: String, season: Int, episode: Int) {
            val t = FakeData.byId.getValue(showId)
            for (s in 1..season) for (e in 1..(if (s < season) t.seasons[s - 1] else episode)) {
                val d = t.runtimeMin * MIN
                progress[ItemIds.episode(showId, s, e)] = Progress(d, d, true, 100f, iso(-(10L * DAY) + s * HOUR + e))
            }
        }
        fun partial(id: String, percent: Float, agoMs: Long) {
            val d = durationOf(id)
            progress[id] = Progress((d * percent / 100).toLong(), d, false, percent, isoAt(now - agoMs))
        }
        watchedUpTo("s1399", 1, 2)
        partial("s1399:1:3", 41f, 2 * HOUR)
        watchedUpTo("s1396", 2, 4)
        partial("s1396:2:5", 12f, 26 * HOUR)
        watchedUpTo("s82856", 1, 8)
        partial("m603", 35f, 30 * MIN)
        partial("m693134", 62f, 3 * DAY)
        partial("m27205", 88f, 6 * DAY)
        progress["m155"] = Progress(152 * MIN, 152 * MIN, true, 100f, iso(-20L * DAY))

        jobs["job_seed_ready"] = FakeJob("job_seed_ready", "s66732:5:1", JobKind.Request, now - 2 * DAY)
        jobs["job_seed_failed"] = FakeJob("job_seed_failed", "m414906", JobKind.Request, now - 1 * DAY, failMessage = "No cached release found; will retry when one appears")
        jobs["job_seed_follow"] = FakeJob("job_seed_follow", "s95396:3:4", JobKind.Follow, now - 30 * MIN)
    }

    // ---------------------------------------------------------------- Auth

    override suspend fun register(body: RegisterRequest): Tokens = op {
        if (!body.inviteCode.equals("DEMO", ignoreCase = true)) fail(ErrorType.InviteInvalid, 400, "That invite code isn't valid (demo: use DEMO)")
        if (body.password.length < 10) fail(ErrorType.Validation, 400, "Password must be at least 10 characters")
        tokens(body.username)
    }

    override suspend fun login(body: LoginRequest): Tokens = op {
        if (body.password == "wrong") fail(ErrorType.InvalidCredentials, 401, "Wrong username or password")
        tokens(body.username)
    }

    override suspend fun refresh(refreshToken: String): Tokens = op { tokens(user.username) }
    override suspend fun logout() = op { }

    override suspend fun deviceStart(deviceName: String) = op {
        devicePolls = 0
        DeviceStartResponse("dc_demo", "DEMO-1234", "https://media.example.com/link", "https://media.example.com/link?code=DEMO-1234", 600, 2)
    }

    override suspend fun devicePoll(deviceCode: String): Tokens = op {
        if (++devicePolls < 3) fail(ErrorType.AuthorizationPending, 400, "Waiting for approval")
        tokens(user.username)
    }

    override suspend fun deviceApprove(userCode: String) = op {
        if (userCode.uppercase() != "DEMO-1234") fail(ErrorType.NotFound, 404, "Unknown or expired code")
    }

    override suspend fun me() = op { user }
    override suspend fun sessions() = op {
        listOf(Session("sess_this", "This device", DeviceKind.Phone, iso(-1L * DAY), iso(0), current = true)) + sessions
    }
    override suspend fun revokeSession(sessionId: String) = op { sessions.removeAll { it.sessionId == sessionId }; Unit }
    override suspend fun adminCreateInvite(expiresInDays: Int) = op {
        InviteResponse("INV-" + UUID.randomUUID().toString().take(6).uppercase(), iso(expiresInDays * DAY))
    }
    override suspend fun adminUsers() = op {
        listOf(AdminUser(1, "demo", true, iso(-90L * DAY), iso(0)), AdminUser(2, "guest", false, iso(-12L * DAY), iso(-3L * DAY)))
    }
    override suspend fun adminPatchUser(id: Long, patch: AdminUserPatch) = op { User(id, if (id == 1L) "demo" else "guest", patch.isAdmin ?: (id == 1L)) }

    private fun tokens(username: String) = Tokens(
        accessToken = "demo-access-" + UUID.randomUUID(),
        refreshToken = "demo-refresh-" + UUID.randomUUID(),
        expiresIn = 900,
        user = user.copy(username = username.ifBlank { "demo" }),
    )

    // ---------------------------------------------------------------- Catalog

    override suspend fun home(): HomeResponse = op {
        val movies = FakeData.titles.filter { it.kind == ItemKind.Movie }
        val shows = FakeData.titles.filter { it.kind == ItemKind.Show }
        val continueItems = progress.filter { !it.value.watched && it.value.percent > 0 && (ItemIds.showIdOf(it.key) ?: it.key) !in dismissed }
            .entries.sortedByDescending { it.value.updatedAt }.mapNotNull { cardOf(it.key) }
        val nextUp = shows.mapNotNull { show ->
            val any = progress.keys.any { it.startsWith(show.id + ":") }
            if (!any || show.id in dismissed) return@mapNotNull null
            nextUpEpisode(show)?.takeIf { ep -> progress[ep]?.let { !it.watched && it.percent > 0 } != true }?.let(::cardOf)
        }
        val recentlyAdded = library.toList().reversed().mapNotNull { cardOf(it) }
        // Demo: the first Next up episode came out this week (NEW); returning shows' next episodes are Coming soon.
        val today = LocalDate.now()
        val nextUpShown = nextUp.mapIndexed { i, c -> if (i == 0) c.copy(isNew = true, airDate = today.minusDays(2).toString()) else c }
        val upcoming = shows.filter { it.status == "Returning Series" }.mapNotNull { t ->
            val s = t.seasons.size
            (1..t.seasons.last()).firstOrNull { !aired(t, s, it) }?.let { cardOf(ItemIds.episode(t.id, s, it)) }
        }.take(4).mapIndexed { i, c -> c.copy(airDate = today.plusDays(listOf(1L, 3L, 6L, 12L)[i]).toString()) }
        val rows = listOf(
            Row(RowIds.CONTINUE, "Continue Watching", RowStyle.Landscape, continueItems),
            Row(RowIds.NEXT_UP, "Next Up", RowStyle.Landscape, nextUpShown),
            Row(RowIds.PICKS_PREFIX + "for-you", "Picked for you", RowStyle.Poster, picks()),
            Row(RowIds.RECENTLY_ADDED, "Recently Added", RowStyle.Poster, recentlyAdded, "/v1/library?sort=added"),
            Row(RowIds.WATCHLIST, "My Watchlist", RowStyle.Poster, watchlist.toList().mapNotNull { cardOf(it) }, "/v1/watchlist"),
            Row(RowIds.UPCOMING, "Coming soon", RowStyle.Landscape, upcoming),
            *myLists().map { l -> Row("mdblist:${l.id}", l.name, RowStyle.Poster, listCards(l.id), "/v1/lists/${l.id}/items") }.toTypedArray(),
            Row(RowIds.TRENDING_MOVIES, "Trending Movies", RowStyle.Poster, movies.sortedByDescending { it.trending }.map(::card), "/v1/browse/movie?sort=trending"),
            Row(RowIds.TRENDING_SHOWS, "Trending Shows", RowStyle.Poster, shows.sortedByDescending { it.trending }.map(::card), "/v1/browse/show?sort=trending"),
            Row(RowIds.POPULAR_MOVIES, "Popular Movies", RowStyle.Poster, movies.sortedByDescending { it.popularity }.map(::card), "/v1/browse/movie?sort=popular"),
            Row(RowIds.POPULAR_SHOWS, "Popular Shows", RowStyle.Poster, shows.sortedByDescending { it.popularity }.map(::card), "/v1/browse/show?sort=popular"),
            Row(RowIds.TOP_RATED_MOVIES, "Top Rated Movies", RowStyle.Poster, movies.sortedByDescending { it.rating }.map(::card), "/v1/browse/movie?sort=topRated"),
            Row(RowIds.TOP_RATED_SHOWS, "Top Rated Shows", RowStyle.Poster, shows.sortedByDescending { it.rating }.map(::card), "/v1/browse/show?sort=topRated"),
        ).filter { it.items.isNotEmpty() }
        val hero = listOf("m693134", "s100088", "m872585", "s82856", "m157336", "m335984").map { card(FakeData.byId.getValue(it)) }
        HomeResponse(hero, rows)
    }

    override suspend fun browse(type: MediaType, sort: BrowseSort, genre: Int?, page: Int): Paged<Card> = op {
        val kind = if (type == MediaType.Movie) ItemKind.Movie else ItemKind.Show
        val list = FakeData.titles.filter { it.kind == kind && (genre == null || genre in it.genreIds) }.let { l ->
            when (sort) {
                BrowseSort.Popular -> l.sortedByDescending { it.popularity }
                BrowseSort.Trending -> l.sortedByDescending { it.trending }
                BrowseSort.TopRated -> l.sortedByDescending { it.rating }
                BrowseSort.New -> l.sortedByDescending { it.year }
            }
        }
        page(list.map(::card), page)
    }

    override suspend fun genres() = op { GenresResponse(FakeData.movieGenres, FakeData.showGenres) }

    override suspend fun search(query: String, page: Int): Paged<Card> = op {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@op Paged(emptyList(), 1, 1)
        val hits = FakeData.titles.filter { q in it.title.lowercase() || q in it.overview.lowercase() }
            .sortedByDescending { if (it.title.lowercase().startsWith(q)) 1000 + it.popularity else it.popularity }
        page(hits.map(::card), page)
    }

    override suspend fun library(type: MediaType?, sort: LibrarySort, page: Int): Paged<Card> = op {
        val kinds = when (type) { MediaType.Movie -> setOf(ItemKind.Movie); MediaType.Show -> setOf(ItemKind.Show); null -> setOf(ItemKind.Movie, ItemKind.Show) }
        val inLib = library.toList().reversed().mapNotNull { FakeData.byId[it] }.filter { it.kind in kinds }
        val sorted = when (sort) {
            LibrarySort.Added -> inLib
            LibrarySort.Title -> inLib.sortedBy { it.title.removePrefix("The ") }
            LibrarySort.Year -> inLib.sortedByDescending { it.year }
        }
        page(sorted.map(::card), page)
    }

    override suspend fun item(id: String): ItemDetail = op {
        when (ItemIds.kindOf(id)) {
            ItemKind.Episode -> episodeDetail(id)
            else -> titleDetail(FakeData.byId[id] ?: notFound(id))
        }
    }

    override suspend fun person(id: String): PersonDetail = op {
        val roles = FakeData.titles.mapNotNull { t -> t.cast.firstOrNull { it.id == id }?.let { t to it } }
        if (roles.isEmpty()) notFound(id)
        val name = roles.first().second.name
        PersonDetail(
            id = id, name = name, image = null,
            biography = "$name is an actor known for ${roles.joinToString { it.first.title }}. " +
                "This is sample data from demo mode.",
            birthday = "1970-01-01", age = 56, placeOfBirth = "London, England, UK", knownFor = "Acting",
            credits = roles.map { (t, p) -> card(t).copy(subtitle = listOfNotNull(p.character, t.year.toString()).joinToString(" · ")) },
        )
    }

    override suspend fun season(showId: String, number: Int): SeasonResponse = op {
        val t = FakeData.byId[showId]?.takeIf { it.kind == ItemKind.Show } ?: notFound(showId)
        if (number !in 1..t.seasons.size) notFound("$showId:$number")
        val s = seasonSummary(t, number)
        SeasonResponse(
            SeasonDetail(s.id, s.number, s.name, s.episodeCount, s.airDate, s.poster, s.watchedCount,
                overview = "Season $number of ${t.title}. ${t.overview}"),
            (1..t.seasons[number - 1]).map { episode(t, number, it) },
        )
    }

    override suspend fun watchlist(page: Int) = op { page(watchlist.toList().reversed().mapNotNull { cardOf(it) }, page) }
    override suspend fun addToWatchlist(id: String) = op { watchlist.add(id); Unit }
    override suspend fun removeFromWatchlist(id: String) = op { watchlist.remove(id); Unit }
    override suspend fun myList(): HomeResponse {
        val cont = home().rows.firstOrNull { it.id == RowIds.CONTINUE }?.items.orEmpty()
        return op {
            val today = LocalDate.now()
            val following = follows.toList().mapNotNull { FakeData.byId[it] }.mapIndexed { i, t ->
                val c = card(t)
                if (t.status == "Returning Series") {
                    c.copy(subtitle = "Next: S${t.seasons.size} · E${t.seasons.last() - 1}", airDate = today.plusDays(2L + 4 * i).toString())
                } else c.copy(subtitle = if (t.status == "Ended") "Ended" else "Returning series")
            }.sortedBy { it.airDate ?: "9999" }
            val history = progress.entries.filter { it.value.watched }.map { ItemIds.showIdOf(it.key) ?: it.key }.distinct().mapNotNull { cardOf(it) }
            HomeResponse(rows = listOf(
                Row(RowIds.CONTINUE, "Continue watching", RowStyle.Landscape, cont),
                Row(RowIds.WATCHLIST, "Watchlist", RowStyle.Poster, watchlist.toList().mapNotNull { cardOf(it) }, "/v1/watchlist"),
                Row(RowIds.FOLLOWING, "Shows you follow", RowStyle.Landscape, following),
                Row(RowIds.HISTORY, "Recently watched", RowStyle.Poster, history),
            ).filter { it.items.isNotEmpty() })
        }
    }

    override suspend fun follow(showId: String) = op { follows.add(showId); Unit }
    override suspend fun unfollow(showId: String) = op { follows.remove(showId); Unit }
    override suspend fun follows() = op { follows.mapNotNull { cardOf(it) } }

    override suspend fun browsePath(path: String, page: Int): Paged<Card> {
        val base = path.trimStart('/').substringBefore('?')
        val query = path.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val sort = BrowseSort.entries.firstOrNull { it.wire == query["sort"] } ?: BrowseSort.Popular
        return when {
            base == "v1/browse/movie" -> browse(MediaType.Movie, sort, query["genre"]?.toIntOrNull(), page)
            base == "v1/browse/show" -> browse(MediaType.Show, sort, query["genre"]?.toIntOrNull(), page)
            base == "v1/watchlist" -> watchlist(page)
            base == "v1/library" -> library(MediaType.entries.firstOrNull { it.wire == query["kind"] },
                LibrarySort.entries.firstOrNull { it.wire == query["sort"] } ?: LibrarySort.Added, page)
            FAKE_LIST_PATH.matches(base) -> op { page(listCards(base.split('/')[2].toLong()), page) }
            else -> op { notFound(path) }
        }
    }

    // ---------------------------------------------------------------- Moods and the agent

    private var picksSet = 0 // grows with every "New picks"

    private fun picks(): List<Card> = FakeData.byId.values.toList().let { all -> List(8) { all[(picksSet * 5 + it * 3) % all.size] } }
        .distinctBy { it.id }.map(::card)

    override suspend fun moods() = op { MoodsResponse(FAKE_MOODS) }
    override suspend fun mood(id: String) = op {
        val i = FAKE_MOODS.indexOfFirst { it.id == id }
        if (i < 0) notFound(id)
        MoodResponse(id, FAKE_MOODS[i].name, FakeData.byId.values.filterIndexed { n, _ -> n % 4 == i % 4 }.map(::card))
    }
    override suspend fun agent() = op { AgentResponse(listOf(AgentRequest.REFRESH_PICKS)) }
    override suspend fun askAgent(action: String) = op { picksSet++; AgentRequest(picksSet.toLong(), action, "done") }

    // ---------------------------------------------------------------- Lists (MDBList)

    private fun listCards(id: Long): List<Card> = FakeData.byId.values.filterIndexed { i, _ -> i % 3 == (id % 3).toInt() }.map(::card)
    private fun myLists() = myListIds.mapNotNull { id -> FAKE_LISTS.firstOrNull { it.id == id }?.copy(added = true) }

    override suspend fun lists() = op { ListsResponse(available = true, lists = myLists()) }
    override suspend fun searchLists(query: String) = op {
        ListSearchResponse(FAKE_LISTS.filter { it.name.contains(query.trim(), ignoreCase = true) }.map { it.copy(added = it.id in myListIds) })
    }
    override suspend fun addList(list: String) = op {
        val found = FAKE_LISTS.firstOrNull { it.id.toString() == list.trim() || it.url == list.trim() } ?: notFound(list)
        if (found.id !in myListIds) myListIds += found.id
        found.copy(added = true)
    }
    override suspend fun removeList(id: Long) = op { myListIds.remove(id); Unit }
    override suspend fun orderLists(ids: List<Long>) = op {
        myListIds.sortBy { id -> ids.indexOf(id).let { if (it < 0) Int.MAX_VALUE else it } }
    }

    // ---------------------------------------------------------------- Playback

    override suspend fun play(body: PlayRequest): PlayResult = op {
        val itemId = resolvePlayable(body.itemId)
        if (itemId == FakeData.NO_SOURCE_ITEM && itemId !in library) {
            fail(ErrorType.NoSource, 404, "No cached release that this device can play. You can request it.")
        }
        val titleId = ItemIds.showIdOf(itemId) ?: itemId
        if (titleId !in library) {
            val job = jobs.values.lastOrNull { it.itemId == itemId && it.kind == JobKind.Play }
                ?: FakeJob("job_" + UUID.randomUUID().toString().take(8), itemId, JobKind.Play, clock()).also { jobs[it.id] = it }
            val dto = jobDto(job)
            if (dto.status != JobStatus.Ready) return@op PlayResult.Pending(PlayPending(job = dto, pollAfterMs = 1000))
            library.add(titleId)
        }
        val sources = sourcesFor(itemId, body.device).filter { it.playable && it.sourceId !in body.excludeSourceIds.orEmpty() }
        val source = body.sourceId?.let { id -> sourcesFor(itemId, body.device).firstOrNull { it.sourceId == id } } ?: sources.firstOrNull()
            ?: fail(ErrorType.NoSource, 404, "Every playable source failed. Try requesting a new one.")
        val (sampleUrl, sampleDuration) = FakeData.sampleStreams[abs(itemId.hashCode()) % FakeData.sampleStreams.size]
        val gone = itemId == FakeData.GONE_FIRST_SOURCE_ITEM && source.sourceId == sourcesFor(itemId, body.device).first { it.playable }.sourceId
        val p = progress[itemId]
        val resume = if (p == null || p.watched) 0L else (sampleDuration * p.percent / 100).toLong()
        PlayResult.Ready(
            Playback(
                playSessionId = "ps_" + UUID.randomUUID().toString().take(8),
                streamUrl = if (gone) FakeData.BROKEN_STREAM else sampleUrl,
                expiresAt = iso(12 * HOUR),
                mimeType = MimeTypes.MP4,
                source = source,
                resumePositionMs = resume,
                durationMs = sampleDuration,
                item = cardOf(itemId)!!,
                showLogo = null,
                next = nextEpisodeAfter(itemId)?.let(::cardOf),
            ),
        )
    }

    override suspend fun sources(itemId: String, body: SourcesRequest) = op {
        SourcesResponse(sourcesFor(resolvePlayable(itemId), body.device, body.purpose))
    }

    override suspend fun createRequest(itemId: String) = op {
        val job = FakeJob("job_" + UUID.randomUUID().toString().take(8), itemId, JobKind.Request, clock())
        jobs[job.id] = job
        jobDto(job)
    }

    override suspend fun requests() = op { jobs.values.sortedByDescending { it.createdAt }.map(::jobDto) }
    override suspend fun job(jobId: String) = op { jobDto(jobs[jobId] ?: notFound(jobId)) }

    override suspend fun progress(body: ProgressRequest) = op {
        if (body.durationMs <= 0) return@op
        val real = durationOf(body.itemId)
        val percent = (body.positionMs.toFloat() / body.durationMs * 100).coerceIn(0f, 100f)
        val watched = body.event == ProgressEvent.End || percent >= 90f
        progress[body.itemId] = Progress((real * percent / 100).toLong(), real, watched, if (watched) 100f else percent, iso(0))
        dismissed -= ItemIds.showIdOf(body.itemId) ?: body.itemId // watching again brings it back
    }

    override suspend fun setWatched(id: String) = op { markWatched(id, true) }
    override suspend fun clearWatched(id: String) = op { markWatched(id, false) }
    override suspend fun dismiss(id: String) = op { dismissed += ItemIds.showIdOf(id) ?: id }
    override suspend fun undismiss(id: String) = op { dismissed -= ItemIds.showIdOf(id) ?: id }

    // ---------------------------------------------------------------- Subtitles

    override suspend fun subtitleStatus() = op { SubtitleStatus(true, (SUBTITLE_QUOTA - subtitleDownloads).coerceAtLeast(0)) }

    override suspend fun searchSubtitles(body: SubtitleSearchRequest) = op {
        val itemId = resolvePlayable(body.itemId)
        val t = FakeData.byId[ItemIds.showIdOf(itemId) ?: itemId] ?: notFound(body.itemId)
        val languages = body.languages.ifEmpty { listOf("en") }
        SubtitleSearchResponse(languages.flatMap { FakeExtras.subtitleResults(itemId, releaseBase(t, itemId), it, body.playSessionId != null) })
    }

    override suspend fun fetchSubtitle(body: SubtitleFetchRequest) = op {
        val itemId = resolvePlayable(body.itemId)
        val t = FakeData.byId[ItemIds.showIdOf(itemId) ?: itemId] ?: notFound(body.itemId)
        val lang = body.subtitleId.split('_').getOrNull(2) ?: fail(ErrorType.NotFound, 404, "Unknown subtitle")
        if (body.subtitleId !in fetchedSubtitles) {
            if (subtitleDownloads >= SUBTITLE_QUOTA) fail(ErrorType.RateLimited, 429, "Daily subtitle download limit reached. Try again tomorrow.")
            subtitleDownloads++
            fetchedSubtitles += body.subtitleId
        }
        val duration = FakeData.sampleStreams[abs(itemId.hashCode()) % FakeData.sampleStreams.size].second
        SubtitleFile(
            url = FakeExtras.srtDataUri(lang, t.title, duration),
            language = lang,
            label = FakeExtras.languageName(lang) + " · OpenSubtitles",
        )
    }

    private fun releaseBase(t: FakeTitle, itemId: String) = t.title.replace(Regex("[^A-Za-z0-9]+"), ".").trim('.') +
        (ItemIds.seasonEpisodeOf(itemId)?.let { (s, e) -> ".S%02dE%02d".format(s, e) } ?: ".${t.year}")

    // ---------------------------------------------------------------- App

    override suspend fun health() = op { Health(true, "demo") }
    override suspend fun appUpdate(versionCode: Int) = op {
        AppUpdateResponse(
            AppRelease(versionCode + 1, "demo-${versionCode + 1}", "https://media.example.com/downloads/ftbtv-${versionCode + 1}-demo.apk",
                "0".repeat(64), "Demo release notes: smoother scrolling, new Versions sheet."),
        )
    }

    // ---------------------------------------------------------------- helpers

    private suspend fun <T> op(block: suspend () -> T): T {
        if (latencyMs > 0) delay(latencyMs)
        return mutex.withLock { block() }
    }

    private fun fail(type: ErrorType, status: Int, detail: String): Nothing =
        throw ApiException(ApiError(type, status, type.name, detail, type.slug))

    private fun notFound(id: String): Nothing = fail(ErrorType.NotFound, 404, "No item $id")

    private fun page(all: List<Card>, page: Int): Paged<Card> {
        val total = maxOf(1, ceil(all.size / PAGE_SIZE.toDouble()).toInt())
        val p = page.coerceIn(1, total)
        return Paged(all.drop((p - 1) * PAGE_SIZE).take(PAGE_SIZE), p, total)
    }

    private fun card(t: FakeTitle) = Card(
        id = t.id, kind = t.kind, title = t.title, subtitle = t.year.toString(), year = t.year, overview = t.overview,
        rating = t.rating, images = Images(posterUrl(t.poster), backdropUrl(t.backdrop), null, null),
        progress = if (t.kind == ItemKind.Movie) progress[t.id] else null,
        inLibrary = t.id in library, onWatchlist = t.id in watchlist,
    )

    private fun cardOf(id: String): Card? = when (ItemIds.kindOf(id)) {
        ItemKind.Episode -> {
            val t = FakeData.byId[ItemIds.showIdOf(id)] ?: return null
            val (s, e) = ItemIds.seasonEpisodeOf(id) ?: return null
            val ep = episode(t, s, e)
            Card(id, ItemKind.Episode, ep.title, "S$s · E$e · ${t.title}", t.year + s - 1, ep.overview, t.rating,
                Images(posterUrl(t.poster), backdropUrl(t.backdrop), null, ep.images.still), ep.progress, ep.inLibrary, id in watchlist)
        }
        else -> FakeData.byId[id]?.let(::card)
    }

    private fun durationOf(id: String): Long {
        val t = FakeData.byId[ItemIds.showIdOf(id) ?: id] ?: return 60 * MIN
        return t.runtimeMin * MIN
    }

    private fun airDate(t: FakeTitle, season: Int, episode: Int): LocalDate {
        val start = LocalDate.of(t.year + season - 1, 4, 1)
        return start.plusWeeks(episode - 1L)
    }

    private fun aired(t: FakeTitle, season: Int, episode: Int): Boolean =
        !(t.status == "Returning Series" && season == t.seasons.size && episode > t.seasons.last() - 2)

    private fun episode(t: FakeTitle, season: Int, number: Int): Episode {
        val id = ItemIds.episode(t.id, season, number)
        val aired = aired(t, season, number)
        val stills = listOfNotNull(t.backdrop, t.poster)
        return Episode(
            id = id, number = number,
            title = t.episodeTitles["$season:$number"] ?: "Episode $number",
            overview = "Season $season, episode $number of ${t.title}.",
            airDate = if (aired) airDate(t, season, number).toString() else LocalDate.of(2027, 2, 1).plusWeeks(number.toLong()).toString(),
            aired = aired, runtimeMin = t.runtimeMin,
            images = Images(still = stillUrl(stills.getOrNull((season + number) % maxOf(1, stills.size)))),
            progress = progress[id], inLibrary = aired && t.id in library, rating = if (aired) 7.8 + (number % 10) * 0.1 else null,
        )
    }

    private fun seasonSummary(t: FakeTitle, n: Int) = SeasonSummary(
        id = ItemIds.season(t.id, n), number = n, name = "Season $n", episodeCount = t.seasons[n - 1],
        airDate = airDate(t, n, 1).toString(), poster = posterUrl(t.poster),
        watchedCount = (1..t.seasons[n - 1]).count { progress[ItemIds.episode(t.id, n, it)]?.watched == true },
        rating = 8.1 + n * 0.1,
    )

    /** As on the server: watched once every aired episode is, else null. */
    private fun showProgress(t: FakeTitle): Progress? {
        val ids = t.seasons.flatMapIndexed { si, n -> (1..n).filter { aired(t, si + 1, it) }.map { ItemIds.episode(t.id, si + 1, it) } }
        return if (ids.isNotEmpty() && ids.all { progress[it]?.watched == true }) Progress(0, 0, true, 100f, null) else null
    }

    private fun nextUpEpisode(t: FakeTitle): String? {
        val all = t.seasons.flatMapIndexed { si, count -> (1..count).map { Triple(si + 1, it, ItemIds.episode(t.id, si + 1, it)) } }
        val lastWatched = all.indexOfLast { progress[it.third]?.watched == true }
        return all.drop(lastWatched + 1).firstOrNull { aired(t, it.first, it.second) }?.third
    }

    private fun nextEpisodeAfter(id: String): String? {
        val t = FakeData.byId[ItemIds.showIdOf(id) ?: return null] ?: return null
        val (s, e) = ItemIds.seasonEpisodeOf(id) ?: return null
        val next = if (e < t.seasons[s - 1]) s to e + 1 else if (s < t.seasons.size) s + 1 to 1 else return null
        return if (aired(t, next.first, next.second)) ItemIds.episode(t.id, next.first, next.second) else null
    }

    /** Show/season ids resolve to their next-up episode, as on the server. */
    private fun resolvePlayable(id: String): String = when {
        ItemIds.kindOf(id) == ItemKind.Show -> FakeData.byId[id]?.let(::nextUpEpisode) ?: ItemIds.episode(id, 1, 1)
        id.startsWith("s") && id.count { it == ':' } == 1 -> ItemIds.episode(id.substringBefore(':'), id.substringAfter(':').toInt(), 1)
        else -> id
    }

    private fun titleDetail(t: FakeTitle): ItemDetail {
        val c = card(t)
        val similar = FakeData.titles.filter { it.kind == t.kind && it.id != t.id && it.genreIds.any { g -> g in t.genreIds } }
            .sortedByDescending { it.popularity }.take(10).map(::card)
        val genreNames = (FakeData.movieGenres + FakeData.showGenres).associate { it.id to it.name }
        return ItemDetail(
            id = c.id, kind = c.kind, title = c.title, subtitle = c.subtitle, year = c.year, overview = c.overview, rating = c.rating,
            images = c.images, progress = if (t.kind == ItemKind.Show) showProgress(t) else c.progress, inLibrary = c.inLibrary, onWatchlist = c.onWatchlist,
            originalTitle = t.title, tagline = t.tagline, genres = t.genreIds.mapNotNull { genreNames[it] }.distinct(),
            runtimeMin = t.runtimeMin, contentRating = t.contentRating, releaseDate = "${t.year}-04-01", status = t.status ?: "Released",
            trailerYoutubeKey = t.trailer, cast = t.cast,
            seasons = if (t.kind == ItemKind.Show) t.seasons.indices.map { seasonSummary(t, it + 1) } else null,
            nextUp = if (t.kind == ItemKind.Show) nextUpEpisode(t)?.let(::cardOf) else null,
            followed = if (t.kind == ItemKind.Show) t.id in follows else null,
            similar = similar,
            ratings = FakeExtras.ratings[t.id],
            reviews = FakeExtras.reviews[t.id].orEmpty(),
            pickReason = FakeExtras.pickReasons[t.id],
        )
    }

    private fun episodeDetail(id: String): ItemDetail {
        val t = FakeData.byId[ItemIds.showIdOf(id)] ?: notFound(id)
        val (s, e) = ItemIds.seasonEpisodeOf(id) ?: notFound(id)
        if (s !in 1..t.seasons.size || e !in 1..t.seasons[s - 1]) notFound(id)
        val ep = episode(t, s, e)
        val c = cardOf(id)!!
        return ItemDetail(
            id = id, kind = ItemKind.Episode, title = ep.title, subtitle = c.subtitle, year = c.year, overview = ep.overview,
            rating = t.rating, images = c.images, progress = ep.progress, inLibrary = ep.inLibrary, onWatchlist = c.onWatchlist,
            runtimeMin = ep.runtimeMin, contentRating = t.contentRating, releaseDate = ep.airDate, cast = t.cast,
            showId = t.id, seasonNumber = s, episodeNumber = e,
            ratings = FakeExtras.ratings[t.id],
        )
    }

    private fun markWatched(id: String, watched: Boolean) {
        val ids = when {
            ItemIds.kindOf(id) == ItemKind.Show -> FakeData.byId[id]?.let { t ->
                t.seasons.flatMapIndexed { si, n -> (1..n).filter { aired(t, si + 1, it) }.map { ItemIds.episode(id, si + 1, it) } }
            }.orEmpty()
            id.startsWith("s") && id.count { it == ':' } == 1 -> {
                val t = FakeData.byId[id.substringBefore(':')]
                val s = id.substringAfter(':').toInt()
                t?.let { (1..it.seasons[s - 1]).filter { e -> aired(it, s, e) }.map { e -> ItemIds.episode(it.id, s, e) } }.orEmpty()
            }
            else -> listOf(id)
        }
        ids.forEach { itemId ->
            if (watched) {
                val d = durationOf(itemId)
                progress[itemId] = Progress(d, d, true, 100f, iso(0))
            } else {
                progress.remove(itemId)
            }
        }
    }

    private fun sourcesFor(itemId: String, device: DeviceProfile, purpose: PlayPurpose = PlayPurpose.Local): List<SourceInfo> {
        val showId = ItemIds.showIdOf(itemId)
        val t = FakeData.byId[showId ?: itemId] ?: return emptyList()
        val base = t.title.replace(Regex("[^A-Za-z0-9]+"), ".").trim('.') +
            (ItemIds.seasonEpisodeOf(itemId)?.let { (s, e) -> ".S%02dE%02d".format(s, e) } ?: ".${t.year}")
        val inLib = t.id in library
        val runtimeFactor = t.runtimeMin / 120.0
        fun gb(x: Double) = (x * runtimeFactor * 1_000_000_000L).toLong()
        data class Raw(val res: String, val codec: String, val hdr: List<String>, val audio: List<String>, val container: String,
                       val label: String, val name: String, val size: Long, val cached: Boolean)
        val raws = listOf(
            Raw(Resolution.P2160, "hevc", listOf("dv", "hdr10"), listOf("truehd", "atmos"), "mkv", "2160p · DV · HDR10 · TrueHD Atmos 7.1",
                "$base.2160p.UHD.BluRay.REMUX.DV.HDR10.HEVC.TrueHD.7.1.Atmos", gb(62.0), true),
            Raw(Resolution.P2160, "hevc", listOf("hdr10"), listOf("eac3", "atmos"), "mkv", "2160p · HDR10 · E-AC3 Atmos 5.1",
                "$base.2160p.WEB-DL.DDP5.1.Atmos.HDR10.H.265", gb(18.5), true),
            Raw(Resolution.P1080, "hevc", emptyList(), listOf("dtshd"), "mkv", "1080p · HEVC · DTS-HD MA 5.1",
                "$base.1080p.BluRay.x265.DTS-HD.MA.5.1", gb(11.2), false),
            Raw(Resolution.P1080, "h264", emptyList(), listOf("eac3"), "mkv", "1080p · H.264 · E-AC3 5.1",
                "$base.1080p.WEB-DL.DDP5.1.H.264", gb(6.4), true),
            Raw(Resolution.P720, "h264", emptyList(), listOf("aac"), "mp4", "720p · H.264 · AAC 2.0",
                "$base.720p.WEB-DL.AAC2.0.H.264", gb(2.1), true),
        )
        return raws.mapIndexed { i, r ->
            val reason = when {
                purpose == PlayPurpose.Cast && r.container == "mkv" && r.audio.any { it in setOf("truehd", "dtshd", "dts") } ->
                    "Chromecast can't play ${r.audio.first().uppercase()} audio"
                r.res == Resolution.P2160 && device.maxHeight < 2160 -> "Display is ${device.maxHeight}p"
                "dv" in r.hdr && "dv" !in device.hdr && "hdr10" !in device.hdr -> "Needs an HDR display"
                "hdr10" in r.hdr && "hdr10" !in device.hdr -> "Needs an HDR10 display"
                r.codec !in device.videoCodecs -> "${r.codec.uppercase()} isn't hardware-decodable here"
                r.audio.first() !in device.audioDecode && r.audio.first() !in device.audioPassthrough -> "Can't decode ${r.audio.first().uppercase()}"
                else -> null
            }
            SourceInfo(
                sourceId = "v_${itemId}_$i", label = r.label, releaseName = r.name, sizeBytes = r.size, resolution = r.res,
                videoCodec = r.codec, hdr = r.hdr, audio = r.audio, container = r.container, cached = r.cached,
                inLibrary = inLib && i == 3, playable = reason == null, reason = reason, rank = 1000 - i * 100,
            )
        }.sortedByDescending { it.playable }
    }

    private fun jobDto(job: FakeJob): Job {
        val elapsed = clock() - job.createdAt
        val (status, prog, msg) = when {
            job.failMessage != null -> Triple(JobStatus.Failed, null, job.failMessage)
            job.kind == JobKind.Play -> when {
                elapsed < 1_000 -> Triple(JobStatus.Searching, null, "Searching releases…")
                elapsed < 3_000 -> Triple(JobStatus.Downloading, ((elapsed - 1_000) / 2_000f).coerceIn(0f, 1f), "Adding cached release to TorBox…")
                else -> Triple(JobStatus.Ready, 1f, null)
            }
            else -> when {
                elapsed < 2_000 -> Triple(JobStatus.Queued, null, "Queued")
                elapsed < 5_000 -> Triple(JobStatus.Searching, null, "Searching releases…")
                elapsed < 25_000 -> Triple(JobStatus.Downloading, ((elapsed - 5_000) / 20_000f).coerceIn(0f, 1f), "Downloading on TorBox")
                else -> Triple(JobStatus.Ready, 1f, null)
            }
        }
        if (status == JobStatus.Ready) library.add(ItemIds.showIdOf(job.itemId) ?: job.itemId)
        return Job(job.id, job.itemId, job.kind, status, msg, prog, isoAt(job.createdAt), isoAt(job.createdAt + minOf(elapsed, 25_000)))
    }

    private fun iso(offsetMs: Long): String = isoAt(clock() + offsetMs)
    private fun isoAt(epochMs: Long): String = Instant.ofEpochMilli(epochMs).toString()

    companion object {
        const val PAGE_SIZE = 8
        const val SUBTITLE_QUOTA = 20
        private const val MIN = 60_000L
        private const val HOUR = 60 * MIN
        private const val DAY = 24 * HOUR
    }
}

private val FAKE_LIST_PATH = Regex("v1/lists/[0-9]+/items")

private fun fakeList(id: Long, name: String, owner: String, slug: String, items: Int, type: String?) =
    MdbList(id, name, owner, items, type, "https://mdblist.com/lists/$owner/$slug")

private val FAKE_MOODS = listOf(
    Mood("action", "Action"), Mood("comedy", "Comedy"), Mood("thriller", "Thriller"), Mood("horror", "Horror"),
    Mood("sci-fi", "Science fiction"), Mood("drama", "Drama"), Mood("crime", "Crime"), Mood("romance", "Romance"),
    Mood("documentary", "Documentary"), Mood("family", "Family night"), Mood("feel-good", "Feel-good"),
)

private val FAKE_LISTS = listOf(
    fakeList(14, "Top Watched Movies of The Week", "sam", "top-watched-movies-of-the-week", 71, "movie"),
    fakeList(15, "Latest TV Shows", "garden", "latest-tv-shows", 300, "show"),
    fakeList(16, "Horror, 1960 to today", "nightowl", "horror-1960-to-today", 909, "movie"),
    fakeList(17, "Best of everything", "sam", "best-of-everything", 1234, null),
    fakeList(18, "Oscar winners", "goldie", "oscar-winners", 98, "movie"),
)
