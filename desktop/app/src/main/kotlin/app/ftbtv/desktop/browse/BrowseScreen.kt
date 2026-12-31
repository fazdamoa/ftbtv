package app.ftbtv.desktop.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Genre
import app.ftbtv.core.model.LibrarySort
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.ui.di.browseViewModel
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.mediaTypeOf
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.BrowseUiState
import app.ftbtv.desktop.components.FtChip
import app.ftbtv.desktop.components.FtIconButton
import app.ftbtv.desktop.components.FtIcons
import app.ftbtv.desktop.components.PosterGrid
import app.ftbtv.desktop.components.ScreenHeader
import app.ftbtv.desktop.components.fullWidth

fun BrowseSort.label() = when (this) {
    BrowseSort.Popular -> "Popular"
    BrowseSort.Trending -> "Trending"
    BrowseSort.TopRated -> "Top rated"
    BrowseSort.New -> "New"
}

fun LibrarySort.label() = when (this) {
    LibrarySort.Added -> "Recently added"
    LibrarySort.Title -> "Title"
    LibrarySort.Year -> "Year"
}

@Composable
fun BrowseScreen(route: Route.Browse, onOpen: (Card) -> Unit, onBack: (() -> Unit)? = null) {
    val vm = ftViewModel(key = "browse:${route.type}:${route.path}") {
        browseViewModel(mediaTypeOf(route.type) ?: MediaType.Movie, route.path, route.title)
    }
    val s by vm.state.collectAsStateWithLifecycle()
    BrowseContent(s, onOpen, vm::setSort, vm::setGenre, vm::loadMore, vm::retry, onBack = onBack)
}

/**
 * Movies / Shows browse: sort chips + genre menu over an endless poster grid. A home row's "See all" ([BrowseUiState.fixedPath])
 * shows its title and a back button instead of the filters.
 */
@Composable
fun BrowseContent(
    state: BrowseUiState,
    onOpen: (Card) -> Unit,
    onSort: (BrowseSort) -> Unit,
    onGenre: (Int?) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    gridState: LazyGridState = rememberLazyGridState(),
) {
    val title = state.title ?: if (state.type == MediaType.Movie) "Movies" else "Shows"
    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        PosterGrid(
            list = state.list, onOpen = onOpen, onLoadMore = onLoadMore, onRetry = onRetry,
            emptyTitle = "No titles found", emptyMessage = "Try another genre or sort order.",
            state = gridState, tag = "browse.grid",
        ) {
            fullWidth("header") {
                Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.l), modifier = Modifier.padding(bottom = FtSpacing.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onBack != null) {
                            FtIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack, Modifier.testTag("browse.back"), size = 40.dp, tooltip = "Back (Backspace)")
                            Spacer(Modifier.width(FtSpacing.l))
                        }
                        ScreenHeader(title, subtitle = if (state.fixedPath != null) null else if (state.type == MediaType.Movie) "Films to stream right now" else "Series, seasons and episodes")
                    }
                    if (state.fixedPath == null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.s), verticalAlignment = Alignment.CenterVertically) {
                            BrowseSort.entries.forEach { s ->
                                FtChip(s.label(), s == state.sort, { onSort(s) }, Modifier.testTag("sort:${s.wire}"))
                            }
                            Spacer(Modifier.width(FtSpacing.m))
                            GenreMenu(state.genres, state.genreId, onGenre)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GenreMenu(genres: List<Genre>, selected: Int?, onGenre: (Int?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = genres.firstOrNull { it.id == selected }?.name
    Box {
        FtChip(
            if (name == null) "All genres" else "Genre: $name", selected != null, { open = true },
            Modifier.testTag("genre"), trailingIcon = FtIcons.ExpandMore,
        )
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 440.dp), containerColor = FtColors.SurfaceHighlight) {
            (listOf<Pair<Int?, String>>(null to "All genres") + genres.map { it.id to it.name }).forEach { (id, label) ->
                DropdownMenuItem(
                    text = { Text(label, style = FtType.bodyStrong) },
                    onClick = { open = false; onGenre(id) },
                    trailingIcon = if (id == selected) ({ Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = FtColors.Accent) }) else null,
                    modifier = Modifier.testTag("genre:${id ?: "all"}"),
                )
            }
        }
    }
}
