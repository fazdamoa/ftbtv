package app.ftbtv.desktop.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.material3.Text
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.ftbtv.core.ui.theme.FtType
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Person
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.ui.components.TmdbSize
import app.ftbtv.core.ui.di.detailViewModel
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.sourcesViewModel
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.DetailUiState
import app.ftbtv.core.ui.vm.SourcesUiState
import app.ftbtv.desktop.components.Backdrop
import app.ftbtv.desktop.components.CardSizes
import app.ftbtv.desktop.components.CardStyle
import app.ftbtv.desktop.components.ContentWidth
import app.ftbtv.desktop.components.FtIconButton
import app.ftbtv.desktop.components.FtScrollbarStyle
import app.ftbtv.desktop.components.Gutter
import app.ftbtv.desktop.components.MaxContentWidth
import app.ftbtv.desktop.components.MediaRow
import app.ftbtv.desktop.components.MessageState
import app.ftbtv.desktop.components.Skeleton
import app.ftbtv.desktop.components.Toast
import app.ftbtv.desktop.shell.playRoute
import app.ftbtv.desktop.shell.sourceRoute

/** Everything Detail can do; defaults are no-ops so screenshots/tests pass only what they need. */
class DetailActions(
    /** Play [itemId]; [startPositionMs] 0 = start over, null = resume. */
    val onPlay: (itemId: String, startPositionMs: Long?) -> Unit = { _, _ -> },
    val onSources: () -> Unit = {},
    /** Versions of one episode of a show. */
    val onEpisodeSources: (String) -> Unit = {},
    val onCloseSources: () -> Unit = {},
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
    val onBack: (() -> Unit)? = null,
)

/** Stateful Detail: the shared DetailViewModel, plus SourcesViewModel while the Sources panel is open. */
@Composable
fun DetailScreen(itemId: String, onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val vm = ftViewModel(key = itemId) { detailViewModel(itemId) }
    val s by vm.state.collectAsStateWithLifecycle()
    var sourcesOf by rememberSaveable { mutableStateOf<String?>(null) } // this title or one of its episodes
    val item = s.item
    // Playable kinds already in the library: fetch versions up front for the resolution/HDR badges (cheap, no search).
    val prefetch = item != null && item.kind != ItemKind.Show && item.inLibrary
    val sourcesId = sourcesOf ?: itemId.takeIf { prefetch }
    val sourcesVm = sourcesId?.let { id -> ftViewModel(key = "sources:$id") { sourcesViewModel(id) } }
    val sources = sourcesVm?.state?.collectAsStateWithLifecycle()?.value
    DetailContent(
        state = s,
        sources = if (sourcesOf != null) sources ?: SourcesUiState() else null,
        bestSource = if (sourcesId == itemId) sources?.sources?.firstOrNull { it.playable } else null,
        actions = DetailActions(
            onPlay = { id, start -> onNavigate(playRoute(id, start)) },
            onSources = { sourcesOf = itemId },
            onEpisodeSources = { sourcesOf = it },
            onCloseSources = { sourcesOf = null },
            onPickSource = { src ->
                val id = sourcesOf ?: itemId
                sourcesOf = null
                onNavigate(sourceRoute(id, src))
            },
            onRetrySources = { sourcesVm?.retry() },
            onToggleWatchlist = vm::toggleWatchlist,
            onToggleFollow = vm::toggleFollow,
            onToggleWatched = vm::toggleWatched,
            onSetWatched = vm::setWatched,
            onSelectSeason = vm::selectSeason,
            onRequest = vm::request,
            onOpen = { onNavigate(Route.Detail(it.id)) },
            onOpenShow = { onNavigate(Route.Detail(it)) },
            onPerson = { p -> p.id?.let { onNavigate(Route.Person(it, p.name, p.image)) } },
            onRetry = vm::retry,
            onMessageShown = vm::messageShown,
            onBack = onBack,
        ),
    )
}

/**
 * Stateless movie/show/episode detail. [sources] non-null = the Sources panel is open. [bestSource] (when known) adds
 * resolution/HDR badges to the meta line. [initialReview] opens the reviews panel (screenshots).
 */
@Composable
fun DetailContent(
    state: DetailUiState,
    actions: DetailActions,
    modifier: Modifier = Modifier,
    sources: SourcesUiState? = null,
    bestSource: SourceInfo? = null,
    initialReview: Int? = null,
    listState: LazyListState = rememberLazyListState(),
) {
    val item = state.item
    var openReview by remember { mutableStateOf(initialReview) }
    BoxWithConstraints(modifier.fillMaxSize().background(FtColors.Background).testTag("detail")) {
        val heroMin = (maxHeight * 0.70f).coerceIn(440.dp, 780.dp)
        val sizes = CardSizes.forWidth(minOf(maxWidth, MaxContentWidth) - Gutter * 2)
        when {
            item == null && state.error != null -> MessageState(
                "Couldn't load this title", state.error, Modifier.align(Alignment.Center), actionLabel = "Try again", onAction = actions.onRetry, isError = true,
            )
            item == null -> DetailSkeleton(heroMin)
            else -> {
                val list = listState
                val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 240 } }
                val dim by animateFloatAsState(if (scrolled) 0.84f else 0f, tween(250))
                Backdrop(
                    TmdbSize.resize(item.images.backdrop ?: item.images.still, TmdbSize.W1280),
                    Modifier.fillMaxWidth().height(heroMin + 140.dp),
                    topScrim = true,
                )
                // Past the header the backdrop fades back so episode lists and rows stay readable.
                if (dim > 0f) Box(Modifier.fillMaxWidth().height(heroMin + 140.dp).background(FtColors.Background.copy(alpha = dim)))
                LazyColumn(
                    Modifier.fillMaxSize().testTag("detail.list"),
                    state = list,
                    contentPadding = PaddingValues(bottom = 72.dp),
                    verticalArrangement = Arrangement.spacedBy(FtSpacing.xxl),
                ) {
                    item("header") {
                        ContentWidth { DetailHeader(state, item, actions, bestSource, Modifier.padding(horizontal = Gutter).fillMaxWidth(), heroMin) }
                    }
                    if (item.kind == ItemKind.Show && !item.seasons.isNullOrEmpty()) {
                        episodesSection(state, item, actions)
                    }
                    if (item.cast.isNotEmpty()) item("cast") { ContentWidth { CastRow(item.cast, actions.onPerson) } }
                    if (item.reviews.isNotEmpty() && item.kind != ItemKind.Episode) {
                        item("reviews") { ContentWidth { ReviewsRow(item.reviews, item.ratings) { openReview = it } } }
                    }
                    if (item.similar.isNotEmpty()) {
                        item("similar") {
                            ContentWidth {
                                MediaRow("More like this", item.similar, CardStyle.Poster, sizes, actions.onOpen, horizontalPadding = Gutter, tag = "row:similar")
                            }
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(4.dp), style = FtScrollbarStyle)
                // Sticky title bar once the header has scrolled away (the back button sits on it).
                AnimatedVisibility(scrolled, enter = fadeIn(tween(180)), exit = fadeOut(tween(150))) {
                    Box(
                        Modifier.fillMaxWidth().height(72.dp).background(
                            Brush.verticalGradient(0f to FtColors.Background, 0.75f to FtColors.Background.copy(alpha = 0.94f), 1f to FtColors.Background.copy(alpha = 0f)),
                        ).testTag("detail.topBar"),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            item.title, Modifier.padding(start = 72.dp, end = Gutter, bottom = FtSpacing.s),
                            style = FtType.title.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        actions.onBack?.let { back ->
            FtIconButton(
                Icons.AutoMirrored.Filled.ArrowBack, "Back", back, Modifier.align(Alignment.TopStart).padding(FtSpacing.l).testTag("detail.back"),
                size = 40.dp, background = FtColors.Background.copy(alpha = 0.55f), tooltip = "Back (Backspace)",
            )
        }
        if (sources != null) {
            SourcesPanel(sources, actions.onPickSource, actions.onRetrySources, actions.onCloseSources, title = item?.title)
        }
        if (item != null && openReview != null) {
            ReviewsPanel(item.reviews, openReview!!, item.title, onClose = { openReview = null })
        }
        state.message?.let { Toast(it, actions.onMessageShown, Modifier.align(Alignment.BottomCenter)) }
    }
}

@Composable
private fun DetailSkeleton(heroMin: androidx.compose.ui.unit.Dp) {
    Column(Modifier.fillMaxSize().testTag("detail.loading")) {
        Box(Modifier.fillMaxWidth().height(heroMin)) {
            Column(Modifier.align(Alignment.BottomStart).padding(start = Gutter, bottom = FtSpacing.xxl), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                Skeleton(Modifier.width(420.dp).height(64.dp))
                Skeleton(Modifier.width(300.dp).height(18.dp))
                Skeleton(Modifier.width(640.dp).height(84.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                    Skeleton(Modifier.width(150.dp).height(44.dp))
                    repeat(3) { Skeleton(Modifier.size(44.dp), CircleShape) }
                }
            }
        }
    }
}
