package app.ftbtv.feature.tv.login

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.feature.tv.focus.tryFocus
import app.ftbtv.feature.tv.ui.Spinner
import app.ftbtv.feature.tv.ui.TvButton
import app.ftbtv.feature.tv.ui.TvTextField
import app.ftbtv.feature.tv.ui.TvType

class ServerActions(
    val onAddress: (String) -> Unit = {},
    val onConnect: () -> Unit = {},
    /** Try the http:// version of a local address. */
    val onUseHttp: () -> Unit = {},
    /** Null on first run: there is nothing to go back to. */
    val onCancel: (() -> Unit)? = null,
    /** Debug builds only. */
    val onDemo: (() -> Unit)? = null,
)

/**
 * The server's address: the first thing a new install asks for, and "Change server" later. Everything that matters is in
 * the top half, because the on-screen keyboard covers the bottom half. The keyboard's Go key connects.
 */
@Composable
fun ServerContent(state: ServerSetupUiState, actions: ServerActions, modifier: Modifier = Modifier, signedIn: Boolean = false) {
    val field = remember { FocusRequester() }
    val connect = remember { FocusRequester() }
    TvLoginBackground(modifier) {
        Column(
            Modifier.fillMaxSize().padding(start = 72.dp, end = 72.dp, top = 40.dp, bottom = 27.dp),
            verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
        ) {
            Brand()
            Text(if (state.firstRun) "Connect to your server" else "Change server", style = TvType.display)
            Text(
                when {
                    state.firstRun -> "$BRAND_NAME plays from a server that you, or someone you know, runs. Enter its address to begin."
                    signedIn -> "You'll be signed out of ${ServerAddress.display(state.current)}."
                    else -> "Enter the address of the server you want to sign in to."
                },
                style = TvType.title.copy(color = FtColors.TextSecondary),
            )
            TvTextField(
                state.address, actions.onAddress, "Server address", Modifier.width(560.dp).focusRequester(field),
                placeholder = "Press OK to type, for example ${ServerAddress.EXAMPLE}",
                keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, onImeAction = actions.onConnect,
                highlightError = state.error != null, textStyle = TvType.title,
            )
            state.error?.let {
                Row(Modifier.width(620.dp), horizontalArrangement = Arrangement.spacedBy(FtSpacing.s)) {
                    Icon(Icons.Default.Warning, null, tint = FtColors.Error)
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = TvType.title.copy(color = FtColors.Error))
                }
            }
            Row(
                // Down from the wide field goes to the first button, not to the one under the field's middle.
                Modifier.focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Down) connect.requestFocus() } }.focusGroup(),
                horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically,
            ) {
                // Always enabled: disabling or removing the focused button would lose the D-pad focus.
                TvButton(if (state.checking) "Checking…" else "Connect", actions.onConnect, Modifier.focusRequester(connect), primary = true)
                state.httpSuggestion?.let { TvButton("Try $it", { field.requestFocus(); actions.onUseHttp() }) }
                actions.onCancel?.let { TvButton("Cancel", it) }
                actions.onDemo?.let { TvButton("Demo mode", it) }
                if (state.checking) Spinner(size = 24.dp)
            }
            if (state.httpSuggestion != null) {
                Text(
                    "Home servers often don't use https. That's fine on a network you trust, but the connection isn't encrypted.",
                    style = TvType.body.copy(color = FtColors.TextSecondary),
                )
            }
            Spacer(Modifier.height(FtSpacing.s))
        }
    }
    LaunchedEffect(Unit) { field.tryFocus() }
}
