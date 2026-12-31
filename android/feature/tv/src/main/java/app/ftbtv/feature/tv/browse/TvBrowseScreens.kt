package app.ftbtv.feature.tv.browse

import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import app.ftbtv.feature.tv.ui.TvIcons
import app.ftbtv.feature.tv.ui.TvIconButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.BrowseUiState
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.SearchUiState
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.focus.trapFocus
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.SidePanel
import app.ftbtv.feature.tv.ui.TvChip
import app.ftbtv.feature.tv.ui.TvTextField
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.inherit

fun BrowseSort.label() = when (this) {
    BrowseSort.Popular -> "Popular"
    BrowseSort.Trending -> "Trending"
    BrowseSort.TopRated -> "Top rated"
    BrowseSort.New -> "New"
}

/** Grid focus on entry: the remembered card, else the first card, else the first chip. */
@Composable
private fun GridInitialFocus(restorer: FocusRestorer, list: PagedList<Card>, firstChip: String?, initialFocusKey: String?) {
    val ready = !list.loading
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        initialFocusKey?.let { restorer.memory.onFocused(it) }
        restorer.restore(list.items.firstOrNull()?.let { FocusKeys.grid(it.id) } ?: firstChip)
    }
}

@Composable
private fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = TvType.display, maxLines = 1)
}

/** Movies / Shows browse: sort chips + genre picker (side panel) over an endless poster grid. */
@Composable
fun BrowseContent(
    state: BrowseUiState,
    onOpen: (Card) -> Unit,
    onSort: (BrowseSort) -> Unit,
    onGenre: (Int?) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    restorer: FocusRestorer = rememberFocusRestorer(),
    initialFocusKey: String? = null,
    genrePanelOpen: Boolean = false,
) {
    var panel by rememberSaveable { mutableStateOf(genrePanelOpen) }
    var refocus by remember { mutableStateOf(false) }
    val title = state.title ?: if (state.type == MediaType.Movie) "Movies" else "Shows"
    val genreName = state.genres.firstOrNull { it.id == state.genreId }?.name ?: "All genres"
    GridInitialFocus(restorer, state.list, if (state.fixedPath == null) FocusKeys.button("sort:${state.sort.wire}") else null, initialFocusKey)

    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        PosterGrid(
            list = state.list, restorer = restorer, onOpen = onOpen, onLoadMore = onLoadMore, onRetry = onRetry,
            emptyTitle = "No titles found", emptyMessage = "Try another genre or sort order.",
        ) {
            fullWidth("header") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                    ScreenTitle(title, Modifier.padding(end = FtSpacing.l))
                    if (state.fixedPath == null) {
                        BrowseSort.entries.forEach { s ->
                            TvChip(s.label(), s == state.sort, { onSort(s) }, Modifier.restorableFocus(restorer, FocusKeys.button("sort:${s.wire}")))
                        }
                        Spacer(Modifier.width(FtSpacing.s))
                        TvChip("Genre: $genreName", state.genreId != null, { panel = true }, Modifier.restorableFocus(restorer, FocusKeys.button("genre")))
                    }
                }
            }
        }
        if (panel) {
            BackHandler { panel = false; refocus = true }
            GenrePanel(
                genres = listOf<Pair<Int?, String>>(null to "All genres") + state.genres.map { it.id to it.name },
                selected = state.genreId,
                onPick = { onGenre(it); panel = false; refocus = true },
            )
        }
        LaunchedEffect(panel) {
            if (!panel && refocus) {
                refocus = false
                restorer.focus(FocusKeys.button("genre"))
            }
        }
    }
}

@Composable
private fun GenrePanel(genres: List<Pair<Int?, String>>, selected: Int?, onPick: (Int?) -> Unit) {
    val restorer = rememberFocusRestorer()
    SidePanel("Genre") {
        LazyColumn(Modifier.fillMaxSize().trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
            items(genres, key = { it.first ?: -1 }) { (id, name) ->
                PanelRow(onClick = { onPick(id) }, modifier = Modifier.restorableFocus(restorer, "genre:$id")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), style = TvType.bodyStrong.inherit())
                        if (id == selected) Icon(Icons.Default.Check, null, Modifier.size(20.dp))
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { restorer.restore("genre:$selected") }
}

/**
 * Search: a TV text field (Select opens the keyboard) and a results grid. With fewer than 2 characters it shows
 * recent searches and what's popular right now.
 */
@Composable
fun SearchContent(
    state: SearchUiState,
    recent: List<String>,
    popular: PagedList<Card>,
    onQuery: (String) -> Unit,
    onOpen: (Card) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    restorer: FocusRestorer = rememberFocusRestorer(),
    initialFocusKey: String? = null,
    /** False in screenshots (no IME on focus). */
    editOnFocus: Boolean = true,
    /** Starts voice search (null: no speech recognizer on this TV → no mic button). The remote's Search key does it too. */
    onVoice: (() -> Unit)? = null,
    onClearRecent: (() -> Unit)? = null,
) {
    val searching = state.query.trim().length >= 2
    LaunchedEffect(Unit) {
        initialFocusKey?.let { restorer.memory.onFocused(it) }
        restorer.restore(FocusKeys.button("search"))
    }
    Box(
        modifier.fillMaxSize().background(FtColors.Background).onPreviewKeyEvent { e ->
            val code = e.nativeKeyEvent.keyCode
            if (onVoice != null && (code == android.view.KeyEvent.KEYCODE_SEARCH || code == android.view.KeyEvent.KEYCODE_VOICE_ASSIST)) {
                if (e.type == KeyEventType.KeyUp) onVoice()
                true
            } else false
        },
    ) {
        PosterGrid(
            list = if (searching) state.results else popular,
            restorer = restorer, onOpen = onOpen,
            onLoadMore = if (searching) onLoadMore else ({}),
            onRetry = onRetry,
            emptyTitle = "No results for “${state.query.trim()}”",
            emptyMessage = "Check the spelling or try a different title.",
        ) {
            fullWidth("field") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
                        TvTextField(
                            value = state.query,
                            onValueChange = onQuery,
                            label = "",
                            placeholder = if (onVoice != null) "Search movies and shows, or press the mic" else "Search movies and shows",
                            imeAction = ImeAction.Search,
                            leadingIcon = Icons.Default.Search,
                            editOnFocus = editOnFocus,
                            modifier = Modifier.width(560.dp).restorableFocus(restorer, FocusKeys.button("search")),
                        )
                        if (onVoice != null) {
                            TvIconButton(TvIcons.Mic, "Voice search", onVoice, Modifier.restorableFocus(restorer, FocusKeys.button("voice")), size = 42.dp)
                        }
                    }
                    if (!searching && recent.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                            Text("Recent searches", style = TvType.label.copy(color = FtColors.TextSecondary))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                                items(recent, key = { it }) { q ->
                                    TvChip(q, false, { onQuery(q) }, Modifier.restorableFocus(restorer, "recent:$q"))
                                }
                                if (onClearRecent != null) {
                                    item(key = "clear") { TvChip("Clear", false, onClearRecent, Modifier.restorableFocus(restorer, "recent:clear")) }
                                }
                            }
                        }
                    }
                    Text(
                        if (searching) "Results" else "Popular right now",
                        Modifier.padding(top = FtSpacing.xs),
                        style = TvType.rowTitle,
                    )
                }
            }
        }
    }
}

