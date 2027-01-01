package app.ftbtv.desktop.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.ftbtv.core.model.MdbList
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.ListsUiState
import app.ftbtv.core.ui.vm.ListsViewModel
import app.ftbtv.core.ui.vm.summary

data class ListActions(
    val onQuery: (String) -> Unit = {},
    val onAdd: (MdbList) -> Unit = {},
    val onAddLink: () -> Unit = {},
    val onRemove: (MdbList) -> Unit = {},
    val onMove: (MdbList, Int) -> Unit = { _, _ -> },
    val onRetry: () -> Unit = {},
    val onRetrySearch: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
) {
    companion object {
        fun of(vm: ListsViewModel) =
            ListActions(vm::onQuery, vm::add, vm::addLink, vm::remove, vm::move, vm::retry, vm::retrySearch, vm::messageShown)
    }
}

/** Public MDBList lists as rows on Home: yours on top, then a field to search or paste an address. */
@Composable
internal fun ListsSection(state: ListsUiState, actions: ListActions) {
    when {
        state.loading -> CircularProgressIndicator(Modifier.size(28.dp), color = FtColors.Accent, strokeWidth = 3.dp)
        state.error != null -> Problem(state.error.orEmpty(), actions.onRetry)
        !state.available -> Text(
            "Lists aren't set up on this server. They need a free MDBList key: ask whoever runs the server to add MDBLIST_API_KEY.",
            style = FtType.body,
        )
        else -> {
            state.message?.let { MessageBanner(it, actions.onMessageShown) }
            SettingsCard("On your Home", "Public lists from mdblist.com, as rows. ${state.mine.size} of ${state.max} used.") {
                if (state.mine.isEmpty()) SettingRow("None yet", "Find one below.")
                state.mine.forEachIndexed { i, l ->
                    if (i > 0) RowDivider()
                    SettingRow(l.name, l.summary()) {
                        Row {
                            if (state.mine.size > 1) {
                                IconButton({ actions.onMove(l, -1) }, Modifier.testTag(SettingsTags.listUp(l.id)), enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Move ${l.name} up") }
                                IconButton({ actions.onMove(l, 1) }, Modifier.testTag(SettingsTags.listDown(l.id)), enabled = i < state.mine.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, "Move ${l.name} down") }
                            }
                            IconButton({ actions.onRemove(l) }, Modifier.testTag(SettingsTags.listRemove(l.id)), enabled = l.id !in state.busy) { Icon(Icons.Filled.Close, "Remove ${l.name}") }
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                    OutlinedTextField(
                        value = state.query, onValueChange = actions.onQuery, singleLine = true,
                        placeholder = { Text("Search, or paste a list's address", style = FtType.body) },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (state.isLink) actions.onAddLink() }),
                        modifier = Modifier.weight(1f).testTag(SettingsTags.LIST_FIELD),
                    )
                    if (state.isLink) {
                        Button(actions.onAddLink, Modifier.testTag(SettingsTags.LIST_ADD_LINK), enabled = ListsUiState.LINK !in state.busy) {
                            Text(if (ListsUiState.LINK in state.busy) "Adding…" else "Add this list")
                        }
                    }
                }
                when {
                    state.isLink -> Unit
                    state.searchError != null -> Problem(state.searchError.orEmpty(), actions.onRetrySearch)
                    state.found.isEmpty() -> Text(if (state.searching) "Searching…" else "No lists found for “${state.query.trim()}”", style = FtType.body)
                    else -> SettingsCard(if (state.query.isBlank()) "Popular lists" else "Results") {
                        state.found.forEachIndexed { i, l ->
                            if (i > 0) RowDivider()
                            SettingRow(l.name, l.summary()) {
                                when {
                                    l.id in state.busy -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    l.added -> Text("Added", style = FtType.label.copy(color = FtColors.TextSecondary))
                                    else -> TextButton({ actions.onAdd(l) }, Modifier.testTag(SettingsTags.listAdd(l.id)), enabled = !state.full) { Text("Add") }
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
private fun Problem(text: String, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = FtSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = FtType.body.copy(color = FtColors.Error))
        TextButton(onRetry) { Text("Try again") }
    }
}
