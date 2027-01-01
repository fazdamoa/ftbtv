package app.ftbtv.feature.tv.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import app.ftbtv.core.model.MdbList
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.ListsUiState
import app.ftbtv.core.ui.vm.summary
import app.ftbtv.feature.tv.focus.FocusKeys
import app.ftbtv.feature.tv.focus.FocusRestorer
import app.ftbtv.feature.tv.focus.rememberFocusRestorer
import app.ftbtv.feature.tv.focus.restorableFocus
import app.ftbtv.feature.tv.focus.trapFocus
import app.ftbtv.feature.tv.ui.MessageState
import app.ftbtv.feature.tv.ui.PanelRow
import app.ftbtv.feature.tv.ui.SidePanel
import app.ftbtv.feature.tv.ui.Spinner
import app.ftbtv.feature.tv.ui.Toast
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvIconButton
import app.ftbtv.feature.tv.ui.TvIcons
import app.ftbtv.feature.tv.ui.TvTextField
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.feature.tv.ui.inherit
import kotlinx.coroutines.delay

class ListsActions(
    val onQuery: (String) -> Unit = {},
    val onAdd: (MdbList) -> Unit = {},
    val onAddLink: () -> Unit = {},
    val onRemove: (MdbList) -> Unit = {},
    val onMove: (MdbList, Int) -> Unit = { _, _ -> },
    val onRetry: () -> Unit = {},
    val onRetrySearch: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

private fun mineKey(id: Long) = "mine:$id"
private fun foundKey(id: Long) = "found:$id"

/** Settings → Lists: the lists on your Home (OK: move or remove), then a search for more. */
@Composable
fun ListsContent(
    state: ListsUiState,
    actions: ListsActions,
    modifier: Modifier = Modifier,
    restorer: FocusRestorer = rememberFocusRestorer(),
    /** Starts voice search; null: this TV has no speech recognizer. */
    onVoice: (() -> Unit)? = null,
    /** Tests: open the panel of this list. */
    initialOptions: Long? = null,
) {
    var options by remember { mutableStateOf(initialOptions) }
    // Where focus goes when the panel closes: the row it was opened from (found: a search result), or what's left.
    var refocus by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.loading) {
        if (!state.loading && options == null) restorer.restore(if (state.available && state.error == null) FocusKeys.button("search") else FocusKeys.button("retry"))
    }
    LaunchedEffect(refocus) {
        val key = refocus ?: return@LaunchedEffect
        if (!restorer.focus(key)) restorer.focus(FocusKeys.button("search"))
        refocus = null
    }
    Box(modifier.fillMaxSize().background(FtColors.Background)) {
        when {
            state.loading -> Spinner(Modifier.align(Alignment.Center))
            state.error != null -> MessageState(
                "Couldn't load your lists", state.error, Modifier.align(Alignment.Center), "Try again", actions.onRetry,
                Modifier.restorableFocus(restorer, FocusKeys.button("retry")), isError = true,
            )
            !state.available -> MessageState(
                "Lists aren't set up on this server", "They need a free MDBList key. Ask whoever runs the server to add MDBLIST_API_KEY.",
                Modifier.align(Alignment.Center),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = TvDims.safeStart, end = 200.dp, top = 27.dp, bottom = 64.dp),
                verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs),
            ) {
                item(key = "title") {
                    Column(Modifier.padding(bottom = FtSpacing.s)) {
                        Text("Lists", style = TvType.display)
                        Text("Public lists from mdblist.com, as rows on your Home", style = TvType.body)
                    }
                }
                item(key = "mine-title") { Heading(if (state.mine.isEmpty()) "On your Home" else "On your Home  ·  ${state.mine.size} of ${state.max}") }
                if (state.mine.isEmpty()) item(key = "mine-none") {
                    Text("None yet. Find one below.", Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), style = TvType.body)
                }
                items(state.mine, key = { mineKey(it.id) }) { l ->
                    ListRow(l, "Move or remove", { options = l.id }, Modifier.restorableFocus(restorer, mineKey(l.id)))
                }
                item(key = "find-title") { Heading("Add a list") }
                item(key = "field") {
                    Row(Modifier.padding(bottom = FtSpacing.s), horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
                        TvTextField(
                            value = state.query, onValueChange = actions.onQuery, label = "", placeholder = "Search lists, like “horror” or “oscars”",
                            imeAction = ImeAction.Search, leadingIcon = Icons.Default.Search,
                            modifier = Modifier.width(520.dp).restorableFocus(restorer, FocusKeys.button("search")),
                        )
                        if (onVoice != null) TvIconButton(TvIcons.Mic, "Voice search", onVoice, Modifier.restorableFocus(restorer, FocusKeys.button("voice")), size = 42.dp)
                    }
                }
                when {
                    state.isLink -> item(key = "link") {
                        PanelRow(actions.onAddLink, Modifier.restorableFocus(restorer, "link")) {
                            Text(if (ListsUiState.LINK in state.busy) "Adding…" else "Add this list", style = TvType.bodyStrong.inherit())
                        }
                    }
                    state.searchError != null -> item(key = "search-error") {
                        PanelRow(actions.onRetrySearch, Modifier.restorableFocus(restorer, "search-retry")) {
                            Column {
                                Text(state.searchError.orEmpty(), style = TvType.body.inherit())
                                Text("Press OK to try again", style = TvType.caption.inherit())
                            }
                        }
                    }
                    state.found.isEmpty() -> item(key = "none") {
                        Text(
                            if (state.searching) "Searching…" else "No lists found for “${state.query.trim()}”",
                            Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s), style = TvType.body,
                        )
                    }
                    else -> {
                        item(key = "found-title") {
                            Text(
                                if (state.query.isBlank()) "Popular lists" else "Results", Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.xs),
                                style = TvType.label.copy(color = FtColors.TextSecondary),
                            )
                        }
                        items(state.found, key = { foundKey(it.id) }) { l ->
                            val note = when {
                                l.id in state.busy -> if (l.added) "Removing…" else "Adding…"
                                l.added -> "✓ On your Home"
                                state.full -> "Home is full"
                                else -> "Add"
                            }
                            ListRow(l, note, { if (!l.added) actions.onAdd(l) }, Modifier.restorableFocus(restorer, foundKey(l.id)))
                        }
                    }
                }
            }
        }
        val open = state.mine.indexOfFirst { it.id == options }
        if (open >= 0) {
            val list = state.mine[open]
            BackHandler { options = null; refocus = mineKey(list.id) }
            OptionsPanel(
                list, open, state.mine.size,
                onMove = { actions.onMove(list, it) },
                onRemove = {
                    val next = state.mine.getOrNull(open + 1) ?: state.mine.getOrNull(open - 1)
                    options = null
                    refocus = next?.let { mineKey(it.id) } ?: FocusKeys.button("search")
                    actions.onRemove(list)
                },
            )
        }
        state.message?.let { msg ->
            Toast(msg, Modifier.align(Alignment.BottomCenter).padding(bottom = FtSpacing.xxl))
            LaunchedEffect(msg) { delay(3_000); actions.onMessageShown() }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text.uppercase(), Modifier.padding(start = FtSpacing.l, top = FtSpacing.l, bottom = FtSpacing.xs), style = TvType.badge.copy(color = FtColors.Accent))
}

@Composable
private fun ListRow(list: MdbList, note: String, onClick: () -> Unit, modifier: Modifier) {
    PanelRow(onClick, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
            Column(Modifier.weight(1f)) {
                Text(list.name, style = TvType.bodyStrong.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(list.summary(), style = TvType.caption.inherit(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(note, style = TvType.label.inherit(), maxLines = 1)
        }
    }
}

/** Stays open while you move the list, so it takes one press per place. */
@Composable
private fun OptionsPanel(list: MdbList, index: Int, count: Int, onMove: (Int) -> Unit, onRemove: () -> Unit) {
    val restorer = rememberFocusRestorer()
    SidePanel(list.name, subtitle = if (count > 1) "${index + 1} of $count on your Home" else "On your Home") {
        Column(Modifier.fillMaxSize().trapFocus(), verticalArrangement = Arrangement.spacedBy(FtSpacing.xxs)) {
            if (count > 1) {
                PanelRow({ onMove(-1) }, Modifier.restorableFocus(restorer, "up"), enabled = index > 0) { Text("Move up", style = TvType.bodyStrong.inherit()) }
                PanelRow({ onMove(1) }, Modifier.restorableFocus(restorer, "down"), enabled = index < count - 1) { Text("Move down", style = TvType.bodyStrong.inherit()) }
            }
            PanelRow(onRemove, Modifier.restorableFocus(restorer, "remove")) { Text("Remove from Home", style = TvType.bodyStrong.inherit()) }
        }
    }
    LaunchedEffect(Unit) { restorer.restore(if (count > 1) "up" else "remove") }
}
