package app.ftbtv.feature.mobile.catalog

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.InputChip
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.History
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.player.CastState
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.BrowseUiState
import app.ftbtv.core.ui.vm.LibraryUiState
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.SearchUiState
import app.ftbtv.feature.mobile.ui.CastButton
import app.ftbtv.feature.mobile.ui.ErrorState
import app.ftbtv.feature.mobile.ui.MessageState
import app.ftbtv.feature.mobile.ui.PosterCard
import app.ftbtv.feature.mobile.ui.Skeleton
import app.ftbtv.core.ui.theme.FtDimens

// ------------------------------------------------------------------ Shared grid

private val GridMin = 104.dp

/** Adaptive poster grid with infinite paging (loads more when the last ~6 items are visible). */
@Composable
fun PagedPosterGrid(
    list: PagedList<Card>,
    onOpen: (Card) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
    empty: @Composable () -> Unit,
    header: (LazyGridScope.() -> Unit)? = null,
) {
    val grid = rememberLazyGridState()
    LaunchedEffect(grid, list.items.size) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (list.items.isNotEmpty() && last >= grid.layoutInfo.totalItemsCount - 6) onLoadMore()
        }
    }
    LazyVerticalGrid(
        GridCells.Adaptive(GridMin),
        modifier.fillMaxSize(),
        state = grid,
        contentPadding = PaddingValues(start = FtSpacing.l, end = FtSpacing.l, top = FtSpacing.s, bottom = bottomPadding + FtSpacing.xl),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.l),
    ) {
        header?.invoke(this)
        when {
            list.loading -> items(12) {
                Column {
                    Skeleton(Modifier.fillMaxWidth().aspectRatio(FtDimens.POSTER_ASPECT))
                    Spacer(Modifier.height(6.dp))
                    Skeleton(Modifier.fillMaxWidth(0.8f).height(12.dp), RoundedCornerShape(3.dp))
                }
            }
            list.error != null && list.items.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(list.error!!, onRetry) }
            list.isEmpty -> item(span = { GridItemSpan(maxLineSpan) }) { empty() }
            else -> {
                items(list.items, key = { it.id }) { card -> PosterCard(card, { onOpen(card) }, width = null) }
                if (list.loadingMore) item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(FtSpacing.l), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp) }
                }
                if (list.error != null) item(span = { GridItemSpan(maxLineSpan) }) { ErrorState(list.error!!, onRetry) }
            }
        }
    }
}

@Composable
fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit, leading: ImageVector? = null) {
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(label) },
        leadingIcon = leading?.let { { Icon(it, null, Modifier.size(16.dp)) } },
        shape = FtShapes.pill,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = FtColors.Surface, labelColor = FtColors.TextPrimary,
            selectedContainerColor = FtColors.Accent, selectedLabelColor = FtColors.OnAccent, selectedLeadingIconColor = FtColors.OnAccent,
        ),
        border = FilterChipDefaults.filterChipBorder(true, selected, borderColor = FtColors.Outline, selectedBorderColor = FtColors.Accent),
    )
}

/** A chip that opens a dropdown of options. */
@Composable
fun <T> MenuChip(label: String, options: List<Pair<T, String>>, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ChoiceChip(label, false, { open = true }, Icons.AutoMirrored.Rounded.Sort)
        DropdownMenu(open, { open = false }) {
            options.forEach { (value, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { open = false; onSelect(value) }) }
        }
    }
}

// ------------------------------------------------------------------ Search

class SearchActions(
    val onQuery: (String) -> Unit = {},
    val onOpen: (Card) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetry: () -> Unit = {},
    /** Browse shortcut: type + optional browse path + title. */
    val onBrowse: (MediaType, String?, String) -> Unit = { _, _, _ -> },
    val onCast: () -> Unit = {},
    /** Voice search; null hides the mic (no speech recognizer on this phone). */
    val onVoice: (() -> Unit)? = null,
    val onRemoveRecent: (String) -> Unit = {},
    val onClearRecent: () -> Unit = {},
)

private data class Shortcut(val title: String, val type: MediaType, val path: String?, val icon: ImageVector, val colors: List<Color>)

private val shortcuts = listOf(
    Shortcut("Movies", MediaType.Movie, null, Icons.Rounded.Movie, listOf(Color(0xFF5B3A12), Color(0xFF231708))),
    Shortcut("TV shows", MediaType.Show, null, Icons.Rounded.Tv, listOf(Color(0xFF134A46), Color(0xFF0A1F1D))),
    Shortcut("Trending movies", MediaType.Movie, "/v1/browse/movie?sort=trending", Icons.Rounded.Movie, listOf(Color(0xFF4A1E3A), Color(0xFF1C0B16))),
    Shortcut("Trending shows", MediaType.Show, "/v1/browse/show?sort=trending", Icons.Rounded.Tv, listOf(Color(0xFF1E2E5C), Color(0xFF0B1124))),
    Shortcut("Top rated movies", MediaType.Movie, "/v1/browse/movie?sort=topRated", Icons.Rounded.Movie, listOf(Color(0xFF3D3D12), Color(0xFF181807))),
    Shortcut("New releases", MediaType.Movie, "/v1/browse/movie?sort=new", Icons.Rounded.Movie, listOf(Color(0xFF4A2A1E), Color(0xFF1C100B))),
)

@Composable
fun SearchContent(state: SearchUiState, castState: CastState, actions: SearchActions, bottomPadding: Dp = 0.dp) {
    Column(Modifier.fillMaxSize().background(FtColors.Background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = FtSpacing.l, end = FtSpacing.xs, top = FtSpacing.s, bottom = FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = state.query, onValueChange = actions.onQuery, modifier = Modifier.weight(1f),
                placeholder = { Text("Movies, shows…") }, singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = when {
                    state.query.isNotEmpty() -> ({ IconButton(onClick = { actions.onQuery("") }) { Icon(Icons.Rounded.Close, "Clear") } })
                    actions.onVoice != null -> ({ IconButton(onClick = actions.onVoice) { Icon(Icons.Rounded.Mic, "Voice search") } })
                    else -> null
                },
                shape = FtShapes.pill,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = FtColors.SurfaceRaised, unfocusedContainerColor = FtColors.SurfaceRaised,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            CastButton(castState, actions.onCast)
        }
        val q = state.query.trim()
        if (q.length < 2) {
            SearchSuggestions(state.recent, actions, bottomPadding)
        } else {
            PagedPosterGrid(
                state.results, actions.onOpen, actions.onLoadMore, actions.onRetry, bottomPadding = bottomPadding,
                empty = { MessageState(Icons.Rounded.SearchOff, "No results for “$q”", body = "Check the spelling, or try the original title.") },
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SearchSuggestions(recent: List<String>, actions: SearchActions, bottomPadding: Dp) {
    LazyVerticalGrid(
        GridCells.Adaptive(160.dp),
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = FtSpacing.l, end = FtSpacing.l, top = FtSpacing.s, bottom = bottomPadding + FtSpacing.xl),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
    ) {
        if (recent.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "recent") {
                Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent searches", Modifier.weight(1f), style = FtType.rowTitle)
                        TextButton(onClick = actions.onClearRecent) { Text("Clear", style = FtType.label) }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                        recent.forEach { q ->
                            InputChip(
                                selected = false,
                                onClick = { actions.onQuery(q) },
                                label = { Text(q) },
                                leadingIcon = { Icon(Icons.Rounded.History, null, Modifier.size(18.dp)) },
                                trailingIcon = {
                                    Icon(Icons.Rounded.Close, "Remove “$q”", Modifier.size(18.dp).clickable { actions.onRemoveRecent(q) })
                                },
                                shape = FtShapes.pill,
                            )
                        }
                    }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Browse", Modifier.padding(top = FtSpacing.s, bottom = FtSpacing.xs), style = FtType.rowTitle)
        }
        items(shortcuts, key = { it.title }) { s ->
            Box(
                Modifier.fillMaxWidth().height(84.dp).clip(FtShapes.cardLarge).background(Brush.linearGradient(s.colors))
                    .clickable { actions.onBrowse(s.type, s.path, s.title) }.padding(FtSpacing.m),
            ) {
                Text(s.title, Modifier.align(Alignment.TopStart), style = FtType.title)
                Icon(s.icon, null, Modifier.align(Alignment.BottomEnd).size(28.dp), tint = Color(0x99FFFFFF))
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "Search all of TMDB. Anything you find can be played: cached releases start in seconds, others can be requested.",
                Modifier.padding(top = FtSpacing.l), style = FtType.body,
            )
        }
    }
}

// ------------------------------------------------------------------ Browse

class BrowseActions(
    val onType: (MediaType) -> Unit = {},
    val onSort: (BrowseSort) -> Unit = {},
    val onGenre: (Int?) -> Unit = {},
    val onOpen: (Card) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onBack: () -> Unit = {},
    val onCast: () -> Unit = {},
)

fun BrowseSort.label() = when (this) {
    BrowseSort.Popular -> "Popular"
    BrowseSort.Trending -> "Trending"
    BrowseSort.TopRated -> "Top rated"
    BrowseSort.New -> "New"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseContent(state: BrowseUiState, castState: CastState, actions: BrowseActions, bottomPadding: Dp = 0.dp) {
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        TopAppBar(
            title = { Text(state.title ?: if (state.type == MediaType.Movie) "Movies" else "TV shows") },
            navigationIcon = { IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            actions = { CastButton(castState, actions.onCast) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = FtColors.Background),
        )
        if (state.fixedPath == null) {
            LazyRow(contentPadding = PaddingValues(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                item { ChoiceChip("Movies", state.type == MediaType.Movie, { actions.onType(MediaType.Movie) }) }
                item { ChoiceChip("Shows", state.type == MediaType.Show, { actions.onType(MediaType.Show) }) }
                item { MenuChip(state.sort.label(), BrowseSort.entries.map { it to it.label() }, actions.onSort) }
            }
            if (state.genres.isNotEmpty()) {
                LazyRow(
                    Modifier.padding(top = FtSpacing.xs),
                    contentPadding = PaddingValues(horizontal = FtSpacing.l), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s),
                ) {
                    item { ChoiceChip("All genres", state.genreId == null, { actions.onGenre(null) }) }
                    items(state.genres, key = { it.id }) { g -> ChoiceChip(g.name, state.genreId == g.id, { actions.onGenre(g.id) }) }
                }
            }
        }
        PagedPosterGrid(
            state.list, actions.onOpen, actions.onLoadMore, actions.onRetry, bottomPadding = bottomPadding,
            empty = { MessageState(Icons.Rounded.SearchOff, "Nothing matches", body = "Try another genre or sort order.") },
        )
    }
}
