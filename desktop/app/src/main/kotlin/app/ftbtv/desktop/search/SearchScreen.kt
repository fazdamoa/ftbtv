package app.ftbtv.desktop.search

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.ui.di.browseViewModel
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.searchViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.PagedList
import app.ftbtv.core.ui.vm.SearchUiState
import app.ftbtv.desktop.components.FtChip
import app.ftbtv.desktop.components.FtIconButton
import app.ftbtv.desktop.components.FtIcons
import app.ftbtv.desktop.components.PosterGrid
import app.ftbtv.desktop.components.SectionHeader
import app.ftbtv.desktop.components.fullWidth

/** Ctrl+F while Search is already open re-focuses the field (the shell calls [request]). */
object SearchFocus {
    internal val tick = androidx.compose.runtime.mutableIntStateOf(0)
    fun request() { tick.intValue++ }
}

/** Minimum query length the SearchViewModel searches for. */
const val MIN_QUERY = 2

@Composable
fun SearchScreen(onOpen: (Card) -> Unit) {
    val vm = ftViewModel { searchViewModel() }
    val popularVm = ftViewModel(key = "popular") { browseViewModel(MediaType.Movie, "/v1/browse/movie?sort=trending", "Popular") }
    val s by vm.state.collectAsStateWithLifecycle()
    val popular by popularVm.state.collectAsStateWithLifecycle()
    SearchContent(
        s, popular.list, vm::onQuery, { card -> vm.rememberQuery(); onOpen(card) }, vm::loadMore, vm::retry,
        onClearRecent = vm::clearRecent,
    )
}

/**
 * Search: a big field (focused on open; typing is debounced by the ViewModel) over a results grid. Below
 * [MIN_QUERY] characters it shows what's popular right now.
 */
@Composable
fun SearchContent(
    state: SearchUiState,
    popular: PagedList<Card>,
    onQuery: (String) -> Unit,
    onOpen: (Card) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    autoFocus: Boolean = true,
    gridState: LazyGridState = rememberLazyGridState(),
    onClearRecent: () -> Unit = {},
) {
    // Local text state: the VM's query comes back through a combined flow, a frame late, which would fight the cursor.
    var text by rememberSaveable { mutableStateOf(state.query) }
    val q = text.trim()
    val searching = q.length >= MIN_QUERY
    // Between a keystroke and the debounced request the VM still holds the old (or no) results: show skeletons.
    val pending = searching && (state.query.trim() != q || (state.results.page == 0 && !state.results.loading && state.results.error == null))
    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        PosterGrid(
            list = when { pending -> PagedList(loading = true); searching -> state.results; else -> popular },
            onOpen = onOpen,
            onLoadMore = if (searching) onLoadMore else ({}),
            onRetry = onRetry,
            emptyTitle = "No results for “$q”",
            emptyMessage = "Check the spelling or try a different title.",
            emptyIcon = FtIcons.SearchOff,
            errorTitle = "Search failed",
            state = gridState,
            tag = "search.grid",
        ) {
            fullWidth("field") {
                Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.xl), modifier = Modifier.padding(top = FtSpacing.s)) {
                    SearchField(text, { text = it; onQuery(it) }, autoFocus)
                    if (!searching && state.recent.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                            Text("Recent searches", style = FtType.label.copy(color = FtColors.TextSecondary))
                            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), modifier = Modifier.testTag("search.recent")) {
                                state.recent.forEach { q -> FtChip(q, false, { text = q; onQuery(q) }, leadingIcon = Icons.Default.Search) }
                                FtChip("Clear", false, onClearRecent, leadingIcon = Icons.Default.Close)
                            }
                        }
                    }
                    SectionHeader(if (searching) "Results" else "Popular right now")
                }
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onValue: (String) -> Unit, autoFocus: Boolean) {
    val focus = remember { FocusRequester() }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val border by animateColorAsState(if (focused) FtColors.Accent else FtColors.Outline)
    val shape = RoundedCornerShape(14.dp)
    if (autoFocus) {
        // A frame later than the shell's own root-focus request, so the field ends up focused. Ctrl+F re-triggers it.
        val tick = SearchFocus.tick.intValue
        LaunchedEffect(tick) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    }
    BasicTextField(
        value = value,
        onValueChange = onValue,
        singleLine = true,
        interactionSource = source,
        textStyle = FtType.title.copy(fontSize = 20.sp, color = FtColors.TextPrimary),
        cursorBrush = SolidColor(FtColors.Accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().focusRequester(focus).testTag("search.field")
            // Esc clears a non-empty query first (an empty field lets Esc go Back).
            .onPreviewKeyEvent { e -> if (e.key == Key.Escape && value.isNotEmpty()) { if (e.type == KeyEventType.KeyDown) onValue(""); true } else false },
        decorationBox = { inner ->
            Row(
                Modifier.height(60.dp).clip(shape).background(FtColors.SurfaceRaised).border(if (focused) 2.dp else 1.dp, border, shape)
                    .padding(start = FtSpacing.l, end = FtSpacing.s),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FtSpacing.m),
            ) {
                Icon(Icons.Default.Search, null, Modifier.size(26.dp), tint = if (focused) FtColors.Accent else FtColors.TextSecondary)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text("Search movies and shows", style = FtType.title.copy(fontSize = 20.sp, color = FtColors.TextTertiary))
                    inner()
                }
                if (value.isNotEmpty()) FtIconButton(Icons.Default.Close, "Clear search", { onValue("") }, size = 36.dp, tooltip = "Clear (Esc)")
            }
        },
    )
}
