package app.ftbtv.feature.tv.detail

import app.ftbtv.feature.tv.focus.holdOk
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Episode
import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.ItemIds
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.Person
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.components.FtImage
import app.ftbtv.core.ui.components.Format
import app.ftbtv.core.ui.components.ProgressLine
import app.ftbtv.core.ui.components.RatingBadges
import app.ftbtv.core.ui.components.RatingBadgesRow
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtDimens
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.DetailUiState
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import androidx.compose.ui.platform.LocalDensity
import app.ftbtv.feature.tv.ui.PageScroll
import app.ftbtv.feature.tv.ui.restSection
import app.ftbtv.feature.tv.focus.enterAt
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.ui.Backdrop
import app.ftbtv.feature.tv.ui.Badge
import app.ftbtv.feature.tv.ui.CardSkeleton
import app.ftbtv.feature.tv.ui.CardStyle
import app.ftbtv.feature.tv.ui.FocusCard
import app.ftbtv.feature.tv.ui.MediaCard
import app.ftbtv.feature.tv.ui.MessageState
import app.ftbtv.feature.tv.ui.PivotScroll
import app.ftbtv.feature.tv.ui.Skeleton
import app.ftbtv.feature.tv.ui.Toast
import app.ftbtv.feature.tv.ui.TvButton
import app.ftbtv.feature.tv.ui.TvChip
import app.ftbtv.feature.tv.ui.TvColors
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvIconButton
import app.ftbtv.feature.tv.ui.TvIcons
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.WatchedMark
import kotlinx.coroutines.delay

/** Everything the Detail screen can do; defaults are no-ops so previews/tests only pass what they need. */
class DetailActions(
    /** Play [itemId]; [startPositionMs] 0 = start over, null = resume. */
    val onPlay: (itemId: String, startPositionMs: Long?) -> Unit = { _, _ -> },
    val onVersions: () -> Unit = {},
    /** Versions of one episode (the buttons under a show's episodes). */
    val onEpisodeVersions: (String) -> Unit = {},
    val onCloseVersions: () -> Unit = {},
    val onPickSource: (SourceInfo) -> Unit = {},
    val onRetrySources: () -> Unit = {},
    val onToggleWatchlist: () -> Unit = {},
    val onToggleFollow: () -> Unit = {},
    val onToggleWatched: () -> Unit = {},
    val onSetWatched: (id: String, watched: Boolean) -> Unit = { _, _ -> },
    val onSelectSeason: (Int) -> Unit = {},
    val onRequest: () -> Unit = {},
    val onOpen: (Card) -> Unit = {},
    val onOpenShow: (String) -> Unit = {},
    /** Open a cast member's page (bio + filmography). */
    val onPerson: (Person) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

/**
 * Stateless movie/show/episode detail. [sources] non-null = the Versions panel is open. [bestSource] (when known)
 * adds the resolution/HDR badges to the metadata line.
 */
@Composable
fun DetailContent(
    state: DetailUiState,
    actions: DetailActions,
    modifier: Modifier = Modifier,
    sources: SourcesUiState? = null,
    bestSource: SourceInfo? = null,
    restorer: FocusRestorer = rememberFocusRestorer(),
    initialFocusKey: String? = null,
    /** Opens the review panel on this review (screenshots). */
    initialReview: Int? = null,
) {
    val item = state.item
    var openReview by remember { mutableStateOf(initialReview) }
    val scope = rememberCoroutineScope()
    BackHandler(enabled = openReview != null) {
        val i = openReview
        openReview = null
        if (i != null) scope.launch { restorer.focus(ReviewKeys.card(i)) }
    }
    // Closing the Versions panel puts focus back on the button that opened it.
    var panelWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(sources != null) {
        if (panelWasOpen && sources == null) restorer.restore(null)
        panelWasOpen = sources != null
    }
    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        when {
            item == null && state.error != null -> MessageState(
                "Couldn't load this title", state.error, Modifier.align(Alignment.Center), "Try again", actions.onRetry,
                Modifier.restorableFocus(restorer, FocusKeys.button("retry")), isError = true,
            ).also { LaunchedEffect(Unit) { restorer.restore(FocusKeys.button("retry")) } }
            item == null -> DetailSkeleton()
            else -> DetailLoaded(state, item, actions, bestSource, restorer, initialFocusKey, onOpenReview = { openReview = it })
        }
        if (sources != null) SourcesPanel(sources, actions.onPickSource, actions.onRetrySources)
        if (item != null && openReview != null) {
            ReviewPanel(item.reviews, openReview!!, item.title, onIndex = { openReview = it; restorer.memory.onFocused(ReviewKeys.card(it)) })
        }
        state.message?.let { msg ->
            Toast(msg, Modifier.align(Alignment.BottomCenter).padding(bottom = FtSpacing.xxl))
            LaunchedEffect(msg) { delay(3_000); actions.onMessageShown() }
        }
    }
}

/** Sections below the header end this far above the bottom of the screen: room for a growing card, and a hint of what's next. */
private val SectionBottom = 40.dp

/** The episodes need the room: the preview of the focused one sits above them. */
private val EpisodesBottom = 18.dp

@Composable
private fun DetailLoaded(
    state: DetailUiState,
    item: ItemDetail,
    actions: DetailActions,
    bestSource: SourceInfo?,
    restorer: FocusRestorer,
    initialFocusKey: String?,
    onOpenReview: (Int) -> Unit,
) {
    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 120 } }
    // The focused episode (shows): the top of the page previews it instead of the show.
    var previewId by remember { mutableStateOf<String?>(null) }
    val preview = previewId?.let { id -> state.currentSeason?.episodes?.firstOrNull { it.id == id } }
    // Debounced, so scrolling along the row doesn't reload the backdrop for every episode passed.
    var backdropEp by remember { mutableStateOf<Episode?>(null) }
    LaunchedEffect(preview?.id) {
        if (preview != null && backdropEp != null) delay(250)
        backdropEp = preview
    }
    val dim by animateFloatAsState(if (scrolled && preview == null) 0.55f else 0f, label = "dim")
    val headerAlpha by animateFloatAsState(if (preview == null) 1f else 0f, tween(180), label = "header")
    val latest by rememberUpdatedState(state)
    // One scroll per section change, always to the same place (again when the episodes have loaded: the section grows).
    var section by remember { mutableStateOf<String?>(null) }
    val sections = listOfNotNull(
        "header",
        "episodes".takeIf { item.kind == ItemKind.Show && !item.seasons.isNullOrEmpty() },
        "cast".takeIf { item.cast.isNotEmpty() },
        "reviews".takeIf { item.reviews.isNotEmpty() && item.kind != ItemKind.Episode },
        "similar".takeIf { item.similar.isNotEmpty() },
    )
    val bottomMargin = with(LocalDensity.current) { SectionBottom.toPx() }
    val episodesMargin = with(LocalDensity.current) { EpisodesBottom.toPx() }
    LaunchedEffect(section, state.currentSeason?.episodes?.isNotEmpty()) { section?.let { listState.restSection(sections.indexOf(it), if (it == "episodes") episodesMargin else bottomMargin) } }
    fun Modifier.section(key: String) = onFocusChanged { if (it.hasFocus) section = key }

    LaunchedEffect(Unit) {
        initialFocusKey?.let { restorer.memory.onFocused(it) }
        // Opened on an episode (Next up): wait for its season to load and its card to be composed.
        if (initialFocusKey?.startsWith("ep:") == true) {
            withTimeoutOrNull(5_000) {
                while (!restorer.isAttached(initialFocusKey) && latest.currentSeason?.let { it.loading || it.episodes.isNotEmpty() } != false) withFrameNanos { }
            }
        }
        // A remembered review card is far down the page: bring its row into composition first.
        if (initialFocusKey?.startsWith("review:") == true) {
            val index = 1 + (if (item.kind == ItemKind.Show && !item.seasons.isNullOrEmpty()) 1 else 0) + (if (item.cast.isNotEmpty()) 1 else 0)
            listState.scrollToItem(index - 1)
        }
        restorer.restore(if (state.playAction != null) FocusKeys.button("play") else FocusKeys.button("watchlist"))
    }

    Crossfade(
        TmdbSize.resize(backdropEp?.images?.still ?: item.images.backdrop ?: item.images.still, TmdbSize.W1280),
        animationSpec = tween(350), label = "backdrop",
    ) { url -> Backdrop(url, Modifier.fillMaxSize().graphicsLayer { }) }
    if (dim > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
    preview?.let { EpisodePreview(item, it, state.playAction?.itemId == it.id) }

    PageScroll {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(FtSpacing.xl),
        ) {
            item(key = "header") {
                Header(state, item, actions, bestSource, restorer, Modifier.section("header").graphicsLayer { alpha = headerAlpha })
            }
            if ("episodes" in sections) {
                item(key = "episodes") {
                    EpisodesSection(
                        state, item, actions, restorer,
                        initialEpisode = initialFocusKey?.takeIf { it.startsWith("ep:") }?.removePrefix("ep:"),
                        onPreview = { previewId = it },
                        modifier = Modifier.section("episodes"),
                    )
                }
            }
            if ("cast" in sections) item(key = "cast") { CastRow(item.cast, restorer, actions.onPerson, Modifier.section("cast")) }
            if ("reviews" in sections) {
                item(key = "reviews") { ReviewsRow(item.reviews, onOpenReview, restorer, Modifier.section("reviews"), item.ratings) }
            }
            if ("similar" in sections) item(key = "similar") { SimilarRow(item.similar, actions.onOpen, restorer, Modifier.section("similar")) }
        }
    }
}

@Composable
private fun Header(
    state: DetailUiState,
    item: ItemDetail,
    actions: DetailActions,
    bestSource: SourceInfo?,
    restorer: FocusRestorer,
    modifier: Modifier = Modifier,
) {
    var hint by remember { mutableStateOf<String?>(null) }
    Column(
        modifier.fillMaxWidth().heightIn(min = 380.dp).padding(start = TvDims.safeStart, top = 52.dp, end = 300.dp),
        // Sits on the bottom of its space: the buttons stay close to the first row, whatever the length of the text.
        verticalArrangement = Arrangement.spacedBy(FtSpacing.s, Alignment.Bottom),
    ) {
        if (item.kind == ItemKind.Episode) {
            val code = Format.episodeCode(item.seasonNumber, item.episodeNumber)
            Text(listOfNotNull(code, item.subtitle?.substringAfterLast(" · ")?.takeIf { code == null || !it.startsWith("S") }).joinToString("  ·  "), style = TvType.label.copy(color = FtColors.Accent))
        }
        val logo = item.images.logo
        if (logo != null) {
            AsyncImage(
                TmdbSize.resize(logo, TmdbSize.W500), item.title, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                modifier = Modifier.height(72.dp).width(360.dp),
            )
        } else {
            Text(item.title, style = TvType.hero, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        DetailMeta(item, bestSource)
        RatingBadgesRow(
            RatingBadges.of(item.ratings, item.rating), Modifier.padding(vertical = FtSpacing.xxs),
            height = 20.dp, textStyle = TvType.meta.copy(color = FtColors.TextPrimary, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
            spacing = FtSpacing.l,
        )
        item.pickReason?.let {
            Text(it, Modifier.width(500.dp), style = TvType.body.copy(color = FtColors.Accent), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(
            item.overview.orEmpty(), Modifier.width(500.dp),
            style = TvType.body, maxLines = if (item.pickReason == null) 4 else 3, overflow = TextOverflow.Ellipsis,
        )
        state.requestJob?.let { job ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                Badge("REQUESTED", color = FtColors.Teal)
                Text(jobStatusText(job.status, job.progress, job.message), style = TvType.label.copy(color = FtColors.Teal))
            }
        }
        Spacer(Modifier.height(FtSpacing.s))
        val pa = state.playAction
        if (pa?.progressPercent != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                ProgressLine(pa.progressPercent!!, Modifier.width(200.dp))
                pa.remaining?.let { Text(it, style = TvType.label.copy(color = FtColors.TextSecondary)) }
            }
        }
        // Coming back up lands on Play, not on whichever button happens to be above.
        Row(Modifier.enterAt(restorer) { FocusKeys.button("play") }, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
            if (pa != null) {
                TvButton(pa.label, { actions.onPlay(pa.itemId, null) }, Modifier.restorableFocus(restorer, FocusKeys.button("play")), icon = Icons.Default.PlayArrow, primary = true)
                if (pa.canStartOver) {
                    TvButton("Start over", { actions.onPlay(pa.itemId, 0L) }, Modifier.restorableFocus(restorer, FocusKeys.button("startover")), icon = TvIcons.Replay)
                }
            }
            fun Modifier.hinted(key: String, text: String) = restorableFocus(restorer, FocusKeys.button(key)).onFocusChanged { if (it.hasFocus) hint = text else if (hint == text) hint = null }
            state.airs?.let { Badge(it.uppercase(), color = FtColors.Accent, outlined = false) }
            if (item.kind != ItemKind.Show && state.airs == null) {
                TvIconButton(TvIcons.Layers, "Versions", actions.onVersions, Modifier.hinted("versions", "Versions"))
            }
            TvIconButton(
                if (item.onWatchlist) TvIcons.Bookmark else TvIcons.BookmarkBorder, "Watchlist", actions.onToggleWatchlist,
                Modifier.hinted("watchlist", if (item.onWatchlist) "Remove from watchlist" else "Add to watchlist"),
            )
            if (item.kind == ItemKind.Show) {
                TvIconButton(
                    if (item.followed == true) Icons.Default.Check else Icons.Default.Notifications, "Follow", actions.onToggleFollow,
                    Modifier.hinted("follow", if (item.followed == true) "Following · get new episodes automatically" else "Follow · get new episodes automatically"),
                )
            }
            val watched = item.progress?.watched == true
            TvIconButton(
                if (watched) Icons.Default.CheckCircle else Icons.Default.Check, "Watched", actions.onToggleWatched,
                Modifier.hinted("watched", if (watched) "Mark as unwatched" else "Mark as watched"),
            )
            if (!item.inLibrary && state.requestJob == null && item.kind != ItemKind.Show && state.airs == null) {
                TvIconButton(TvIcons.Download, "Request", actions.onRequest, Modifier.hinted("request", "Request · download it to your library"))
            }
            if (item.kind == ItemKind.Episode && item.showId != null) {
                TvIconButton(TvIcons.Tv, "Go to show", { actions.onOpenShow(item.showId!!) }, Modifier.hinted("show", "Go to show"))
            }
        }
        Text(hint ?: " ", style = TvType.label.copy(color = FtColors.TextSecondary), modifier = Modifier.padding(start = FtSpacing.xs))
    }
}

/** "Movie · 2023 · [R] · 3h 1m · [4K] [DOLBY VISION] · [IN LIBRARY]" (ratings are the badges row below it). */
@Composable
private fun DetailMeta(item: ItemDetail, best: SourceInfo?) {
    Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
        val text = listOfNotNull(
            when (item.kind) { ItemKind.Show -> "Series"; ItemKind.Movie -> "Movie"; else -> null },
            item.year?.toString(),
        ).joinToString("  ·  ")
        if (text.isNotEmpty()) Text(text, style = TvType.meta)
        if (item.genres.isNotEmpty()) Text(item.genres.take(2).joinToString(", "), style = TvType.meta)
        item.contentRating?.takeIf { it.isNotBlank() }?.let { Badge(it) }
        Format.runtime(item.runtimeMin)?.let { Text(it, style = TvType.meta) }
        item.seasons?.count { it.number > 0 }?.takeIf { it > 0 }?.let { Text(if (it == 1) "1 season" else "$it seasons", style = TvType.meta) }
        best?.let { b ->
            resolutionLabel(b.resolution)?.let { Badge(it) }
            b.hdr.take(1).forEach { Badge(hdrLabel(it)) }
            b.audio.firstOrNull()?.let { Badge(it.uppercase()) }
        }
        if (item.inLibrary) Badge("IN LIBRARY", color = FtColors.Teal)
    }
}

fun jobStatusText(status: JobStatus, progress: Float?, message: String?): String = when (status) {
    JobStatus.Queued -> "Queued"
    JobStatus.Searching -> "Searching for a release…"
    JobStatus.Downloading -> "Downloading" + (progress?.let { " · ${(it * 100).toInt()}%" } ?: "…")
    JobStatus.Ready -> "Ready to play"
    JobStatus.Failed -> message ?: "Failed"
    JobStatus.Unknown -> message ?: "Working on it…"
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = TvDims.safeStart), style = TvType.rowTitle)
}

@Composable
private fun EpisodesSection(
    state: DetailUiState,
    item: ItemDetail,
    actions: DetailActions,
    restorer: FocusRestorer,
    /** Scroll the row to this episode once it has loaded (the page was opened on it). */
    initialEpisode: String? = null,
    /** The focused episode's id, null when focus leaves the episodes. */
    onPreview: (String?) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val seasons = item.seasons.orEmpty().sortedWith(compareBy { if (it.number == 0) Int.MAX_VALUE else it.number })
    val rowState = rememberLazyListState()
    val episodes = state.currentSeason?.episodes.orEmpty()
    // A season opens on the episode the page was opened on, else the one Play would start, else its first.
    val startAt = listOf(initialEpisode, state.playAction?.itemId).firstOrNull { id -> id != null && episodes.any { it.id == id } } ?: episodes.firstOrNull()?.id
    var placedSeason by rememberSaveable { mutableStateOf<Int?>(null) }
    var lastFocused by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.selectedSeason, episodes.isNotEmpty()) {
        if (episodes.isEmpty() || placedSeason == state.selectedSeason) return@LaunchedEffect
        placedSeason = state.selectedSeason
        rowState.scrollToItem(episodes.indexOfFirst { it.id == startAt }.coerceAtLeast(0))
    }
    val chipState = rememberLazyListState()
    LaunchedEffect(Unit) { chipState.scrollToItem(seasons.indexOfFirst { it.number == state.selectedSeason }.coerceAtLeast(0)) }
    Column(modifier.onFocusChanged { if (!it.hasFocus) onPreview(null) }, verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
            SectionTitle("Episodes")
            seasons.firstOrNull { it.number == state.selectedSeason }?.let { s ->
                Format.tmdbRating(s.rating)?.let { Text("${if (s.number == 0) "Specials" else "Season ${s.number}"}  ·  $it", Modifier.padding(bottom = 1.dp), style = TvType.caption) }
            }
        }
        PivotScroll(pivot = TvDims.safeStart) { LazyRow(
            Modifier.onFocusChanged { if (it.hasFocus) onPreview(null) }.enterAt(restorer) { "season:${state.selectedSeason}" },
            state = chipState,
            contentPadding = PaddingValues(horizontal = TvDims.safeStart), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s),
        ) {
            items(seasons, key = { it.id }) { s ->
                val label = if (s.number == 0) "Specials" else "Season ${s.number}"
                val watchedAll = s.episodeCount > 0 && s.watchedCount >= s.episodeCount
                TvChip(if (watchedAll) "$label ✓" else label, s.number == state.selectedSeason, { actions.onSelectSeason(s.number) }, Modifier.restorableFocus(restorer, "season:${s.number}"))
            }
        } }
        val season = state.currentSeason
        PivotScroll(pivot = TvDims.safeStart) {
            LazyRow(
                state = rowState,
                modifier = Modifier
                    .enterAt(restorer) { (lastFocused?.takeIf { id -> episodes.any { it.id == id } } ?: startAt)?.let(FocusKeys::episode) },
                contentPadding = PaddingValues(start = TvDims.safeStart, end = TvDims.safeStart, top = FtSpacing.xs, bottom = FtSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(FtSpacing.l),
            ) {
                when {
                    season == null || (season.loading && season.episodes.isEmpty()) -> items(4) { CardSkeleton(CardStyle.Landscape) }
                    season.error != null && season.episodes.isEmpty() -> item {
                        TvButton("Couldn't load episodes · Try again", { state.selectedSeason?.let(actions.onSelectSeason) }, Modifier.restorableFocus(restorer, "season-retry"))
                    }
                    else -> items(season.episodes, key = { it.id }) { ep ->
                        EpisodeCard(ep, state.playAction?.itemId == ep.id, { if (ep.aired) actions.onPlay(ep.id, null) }, {
                            actions.onSetWatched(ep.id, ep.progress?.watched != true)
                        }, Modifier.restorableFocus(restorer, FocusKeys.episode(ep.id)) { lastFocused = ep.id; onPreview(ep.id) })
                    }
                }
            }
        }
        val selected = episodes.firstOrNull { it.id == lastFocused } ?: episodes.firstOrNull { it.id == startAt }
        EpisodeActions(selected, episodes, actions, restorer, Modifier.onFocusChanged { if (it.hasFocus) onPreview(selected?.id) })
    }
}

/** Buttons for the episode you were last on, one press below it: nothing here needs a button to be held. */
@Composable
private fun EpisodeActions(ep: Episode?, episodes: List<Episode>, actions: DetailActions, restorer: FocusRestorer, modifier: Modifier = Modifier) {
    Row(
        modifier.padding(start = TvDims.safeStart).heightIn(min = 26.dp).enterAt(restorer) { FocusKeys.button("ep-versions") },
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ep == null || !ep.aired) return@Row
        val season = ItemIds.seasonEpisodeOf(ep.id)?.first
        Text(Format.episodeCode(season, ep.number).orEmpty(), Modifier.width(52.dp), style = TvType.label.copy(color = FtColors.Accent), maxLines = 1)
        TvButton("Versions", { actions.onEpisodeVersions(ep.id) }, Modifier.restorableFocus(restorer, FocusKeys.button("ep-versions")), icon = TvIcons.Layers, compact = true)
        val p = ep.progress
        if (p != null && !p.watched && p.percent > 0) {
            TvButton("Start over", { actions.onPlay(ep.id, 0L) }, Modifier.restorableFocus(restorer, FocusKeys.button("ep-startover")), icon = TvIcons.Replay, compact = true)
        }
        val watched = p?.watched == true
        TvButton(
            if (watched) "Mark as unwatched" else "Mark as watched", { actions.onSetWatched(ep.id, !watched) },
            Modifier.restorableFocus(restorer, FocusKeys.button("ep-watched")), icon = if (watched) Icons.Default.CheckCircle else Icons.Default.Check, compact = true,
        )
        val seasonId = ep.id.substringBeforeLast(':')
        val all = episodes.filter { it.aired }.all { it.progress?.watched == true }
        TvButton(
            if (all) "Mark season as unwatched" else "Mark season as watched", { actions.onSetWatched(seasonId, !all) },
            Modifier.restorableFocus(restorer, FocusKeys.button("ep-season")), compact = true,
        )
    }
}

/**
 * Top of a show's page while an episode is focused: the show's logo, "Season 1 · Episode 3", the
 * episode's title, air date, runtime and progress, and its overview. Drawn over the (faded-out) show header.
 */
@Composable
private fun EpisodePreview(show: ItemDetail, ep: Episode, isNext: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(start = TvDims.safeStart, top = 44.dp, end = 340.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val logo = show.images.logo
        if (logo != null) {
            AsyncImage(
                TmdbSize.resize(logo, TmdbSize.W500), show.title, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart,
                modifier = Modifier.height(40.dp).width(260.dp),
            )
        } else {
            Text(show.title, style = TvType.title.copy(color = TvColors.TextMeta), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val season = ItemIds.seasonEpisodeOf(ep.id)?.first
        Text(
            listOfNotNull(season?.let { if (it == 0) "Specials" else "Season $it" }, "Episode ${ep.number}").joinToString("  ·  "),
            Modifier.padding(top = FtSpacing.xs), style = TvType.label.copy(color = FtColors.Accent),
        )
        Text(ep.title, style = TvType.display, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
            val parts = listOfNotNull(Format.date(ep.airDate)?.takeIf { ep.aired }, Format.runtime(ep.runtimeMin), Format.tmdbRating(ep.rating))
            if (parts.isNotEmpty()) Text(parts.joinToString("  ·  "), style = TvType.meta)
            val p = ep.progress
            when {
                !ep.aired -> Badge(ep.airDate?.let { "AIRS ${Format.date(it) ?: it}".uppercase() } ?: "UPCOMING", color = FtColors.Accent, outlined = false)
                p?.watched == true -> Badge("WATCHED", color = FtColors.Accent)
                p != null && p.percent > 0 -> Format.remaining(p.positionMs, p.durationMs)?.let { Text("·  $it", style = TvType.meta) }
                isNext -> Badge("UP NEXT", color = FtColors.Accent)
            }
        }
        ep.progress?.takeIf { !it.watched && it.percent > 0 }?.let { ProgressLine(it.percent, Modifier.width(200.dp).padding(vertical = FtSpacing.xxs)) }
        ep.overview?.takeIf { it.isNotBlank() }?.let {
            Text(it, Modifier.width(500.dp).padding(top = FtSpacing.xs), style = TvType.body, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EpisodeCard(ep: Episode, isNext: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, focusModifier: Modifier) {
    Column(Modifier.width(FtDimens.tvLandscapeWidth), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        Surface(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = focusModifier.holdOk(onClick, onLongClick).fillMaxWidth().aspectRatio(FtDimens.LANDSCAPE_ASPECT),
            shape = ClickableSurfaceDefaults.shape(app.ftbtv.core.ui.theme.FtShapes.card),
            colors = ClickableSurfaceDefaults.colors(containerColor = FtColors.SurfaceRaised, focusedContainerColor = FtColors.SurfaceRaised),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(3.dp, TvColors.FocusFill), shape = app.ftbtv.core.ui.theme.FtShapes.card),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        ) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (ep.aired) 1f else 0.45f }) {
                FtImage(TmdbSize.resize(ep.images.still, TmdbSize.W500), ep.title, Modifier.fillMaxSize())
                val p = ep.progress
                if (p?.watched == true) WatchedMark(Modifier.align(Alignment.TopEnd).padding(FtSpacing.s))
                else if (p != null && p.percent > 0) ProgressLine(p.percent, Modifier.align(Alignment.BottomCenter).padding(horizontal = FtSpacing.m, vertical = FtSpacing.s))
            }
            if (!ep.aired) Badge(ep.airDate?.let { "AIRS $it" } ?: "UPCOMING", Modifier.align(Alignment.BottomStart).padding(FtSpacing.s), outlined = false)
            if (isNext && ep.aired) Badge("UP NEXT", Modifier.align(Alignment.TopStart).padding(FtSpacing.s), color = FtColors.Accent, outlined = false)
        }
        Column(Modifier.padding(horizontal = FtSpacing.xxs)) {
            Text("${ep.number}. ${ep.title}", style = TvType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(Format.runtime(ep.runtimeMin), ep.airDate?.takeIf { ep.aired }).joinToString("  ·  "),
                style = TvType.caption, maxLines = 1,
            )
        }
    }
}

@Composable
private fun CastRow(cast: List<Person>, restorer: FocusRestorer, onPerson: (Person) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        SectionTitle("Cast")
        PivotScroll(pivot = TvDims.safeStart) { LazyRow(contentPadding = PaddingValues(horizontal = TvDims.safeStart, vertical = FtSpacing.xs), horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            items(cast.size, key = { "cast$it" }) { i ->
                val p = cast[i]
                Column(Modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                    Surface(
                        onClick = { onPerson(p) },
                        modifier = Modifier.size(80.dp).restorableFocus(restorer, "cast:$i"),
                        shape = ClickableSurfaceDefaults.shape(CircleShape),
                        colors = ClickableSurfaceDefaults.colors(containerColor = FtColors.SurfaceHighlight, focusedContainerColor = FtColors.SurfaceHighlight),
                        border = ClickableSurfaceDefaults.border(focusedBorder = androidx.tv.material3.Border(androidx.compose.foundation.BorderStroke(3.dp, TvColors.FocusFill), shape = CircleShape)),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
                    ) {
                        if (p.image != null) FtImage(TmdbSize.resize(p.image, TmdbSize.W185), p.name, Modifier.fillMaxSize().clip(CircleShape))
                        else Text(initials(p.name), Modifier.align(Alignment.Center), style = TvType.title.copy(color = FtColors.TextSecondary))
                    }
                    Text(p.name, style = TvType.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    p.character?.let { Text(it, style = TvType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        } }
    }
}

fun initials(name: String): String = name.split(' ').filter { it.isNotBlank() }.let { parts ->
    (parts.firstOrNull()?.take(1).orEmpty() + (if (parts.size > 1) parts.last().take(1) else "")).uppercase()
}

@Composable
private fun SimilarRow(similar: List<Card>, onOpen: (Card) -> Unit, restorer: FocusRestorer, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        SectionTitle("More like this")
        PivotScroll(pivot = TvDims.safeStart) {
            LazyRow(contentPadding = PaddingValues(horizontal = TvDims.safeStart, vertical = FtSpacing.xs), horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
                items(similar, key = { it.id }) { c ->
                    MediaCard(c, CardStyle.Poster, { onOpen(c) }, focusModifier = Modifier.restorableFocus(restorer, "sim:${c.id}"))
                }
            }
        }
    }
}

@Composable
private fun DetailSkeleton() {
    Column(Modifier.fillMaxSize().padding(start = TvDims.safeStart, top = 64.dp), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
        Skeleton(Modifier.width(420.dp).height(48.dp))
        Skeleton(Modifier.width(300.dp).height(18.dp))
        Skeleton(Modifier.width(600.dp).height(80.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            Skeleton(Modifier.width(150.dp).height(42.dp))
            repeat(3) { Skeleton(Modifier.size(44.dp), CircleShape) }
        }
    }
}
