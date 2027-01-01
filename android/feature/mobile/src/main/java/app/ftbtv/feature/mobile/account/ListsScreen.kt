package app.ftbtv.feature.mobile.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ftbtv.core.model.MdbList
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.ListsUiState
import app.ftbtv.core.ui.vm.summary

class ListsActions(
    val onBack: () -> Unit = {},
    val onQuery: (String) -> Unit = {},
    val onAdd: (MdbList) -> Unit = {},
    val onAddLink: () -> Unit = {},
    val onRemove: (MdbList) -> Unit = {},
    val onMove: (MdbList, Int) -> Unit = { _, _ -> },
    val onRetry: () -> Unit = {},
    val onRetrySearch: () -> Unit = {},
    /** Null: no speech recognizer on this phone. */
    val onVoice: (() -> Unit)? = null,
)

/** Settings → Lists: public MDBList lists as rows on Home. Paste a list's address, or search. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsContent(state: ListsUiState, actions: ListsActions, bottomPadding: Dp = 0.dp) {
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        TopAppBar(
            title = { Text("Lists") },
            navigationIcon = { IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = FtColors.Background),
        )
        when {
            state.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            state.error != null -> Note("Couldn't load your lists", state.error.orEmpty(), actions.onRetry)
            !state.available -> Note("Lists aren't set up on this server", "They need a free MDBList key. Ask whoever runs the server to add MDBLIST_API_KEY.")
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding + FtSpacing.xl)) {
                item("intro") {
                    Text("Public lists from mdblist.com, as rows on your Home.", Modifier.padding(horizontal = FtSpacing.l), style = FtType.body)
                }
                item("mine-title") { Heading(if (state.mine.isEmpty()) "On your Home" else "On your Home · ${state.mine.size} of ${state.max}") }
                if (state.mine.isEmpty()) item("mine-none") { Text("None yet. Find one below.", Modifier.padding(horizontal = FtSpacing.l), style = FtType.body) }
                itemsIndexed(state.mine, key = { _, l -> "mine:${l.id}" }) { i, l ->
                    ListRow(l, Modifier.animateItem()) {
                        if (state.mine.size > 1) {
                            IconButton(onClick = { actions.onMove(l, -1) }, enabled = i > 0, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.KeyboardArrowUp, "Move ${l.name} up") }
                            IconButton(onClick = { actions.onMove(l, 1) }, enabled = i < state.mine.lastIndex, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.KeyboardArrowDown, "Move ${l.name} down") }
                        }
                        IconButton(onClick = { actions.onRemove(l) }, enabled = l.id !in state.busy, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.Close, "Remove ${l.name}") }
                    }
                }
                item("find-title") { Heading("Add a list") }
                item("field") { Field(state, actions) }
                when {
                    state.isLink -> item("link") {
                        Button(onClick = actions.onAddLink, enabled = ListsUiState.LINK !in state.busy, modifier = Modifier.padding(horizontal = FtSpacing.l, vertical = FtSpacing.s)) {
                            Text(if (ListsUiState.LINK in state.busy) "Adding…" else "Add this list")
                        }
                    }
                    state.searchError != null -> item("search-error") { Note(null, state.searchError.orEmpty(), actions.onRetrySearch) }
                    state.found.isEmpty() -> item("none") {
                        Text(
                            if (state.searching) "Searching…" else "No lists found for “${state.query.trim()}”",
                            Modifier.padding(FtSpacing.l), style = FtType.body,
                        )
                    }
                    else -> {
                        item("found-title") {
                            Text(
                                if (state.query.isBlank()) "Popular lists" else "Results",
                                Modifier.padding(start = FtSpacing.l, top = FtSpacing.m, bottom = FtSpacing.xs), style = FtType.label.copy(color = FtColors.TextSecondary),
                            )
                        }
                        items(state.found, key = { "found:${it.id}" }) { l ->
                            ListRow(l) {
                                when {
                                    l.id in state.busy -> CircularProgressIndicator(Modifier.padding(end = FtSpacing.m).size(20.dp), strokeWidth = 2.dp)
                                    l.added -> Text("Added", Modifier.padding(end = FtSpacing.m), style = FtType.label.copy(color = FtColors.TextSecondary))
                                    else -> TextButton(onClick = { actions.onAdd(l) }, enabled = !state.full) { Text("Add") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Field(state: ListsUiState, actions: ListsActions) {
    OutlinedTextField(
        value = state.query, onValueChange = actions.onQuery, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = FtSpacing.l),
        placeholder = { Text("Search, or paste a list's address", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (state.query.isNotEmpty()) IconButton(onClick = { actions.onQuery("") }) { Icon(Icons.Rounded.Close, "Clear") }
            else actions.onVoice?.let { IconButton(onClick = it) { Icon(Icons.Rounded.Mic, "Voice search") } }
        },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = if (state.isLink) ImeAction.Done else ImeAction.Search),
        keyboardActions = KeyboardActions(onDone = { actions.onAddLink() }, onSearch = { defaultKeyboardAction(ImeAction.Done) }),
    )
}

@Composable
private fun Heading(text: String) {
    Text(text.uppercase(), Modifier.padding(start = FtSpacing.l, top = FtSpacing.xl, bottom = FtSpacing.s), style = FtType.badge.copy(color = FtColors.Accent))
}

@Composable
private fun ListRow(list: MdbList, modifier: Modifier = Modifier, trailing: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().padding(start = FtSpacing.l, end = FtSpacing.xs, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = FtSpacing.s)) {
            Text(list.name, style = FtType.bodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(list.summary(), style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun Note(title: String?, text: String, onRetry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(FtSpacing.xl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
        title?.let { Text(it, style = FtType.title, textAlign = TextAlign.Center) }
        Text(text, style = FtType.body, textAlign = TextAlign.Center)
        onRetry?.let { TextButton(onClick = it) { Text("Try again") } }
    }
}
