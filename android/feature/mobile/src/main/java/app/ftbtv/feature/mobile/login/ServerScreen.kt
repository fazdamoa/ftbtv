package app.ftbtv.feature.mobile.login

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.feature.mobile.ui.PrimaryButton

class ServerActions(
    val onAddress: (String) -> Unit = {},
    val onConnect: () -> Unit = {},
    /** Try the http:// version of a local address. */
    val onUseHttp: () -> Unit = {},
    /** Null on first run: there is nothing to go back to. */
    val onBack: (() -> Unit)? = null,
    /** Debug builds only. */
    val onDemo: (() -> Unit)? = null,
)

/** The server's address: the first thing a new install asks for, and "Change server" later. */
@Composable
fun ServerContent(state: ServerSetupUiState, actions: ServerActions, signedIn: Boolean = false) {
    val keyboard = LocalSoftwareKeyboardController.current
    val connect = { keyboard?.hide(); actions.onConnect() }
    Box(Modifier.fillMaxSize().background(FtColors.Background).background(loginGlow())) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = FtSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(56.dp))
            BrandMark()
            Spacer(Modifier.height(FtSpacing.xxl))
            Text(if (state.firstRun) "Connect to your server" else "Change server", style = FtType.headline, textAlign = TextAlign.Center)
            Spacer(Modifier.height(FtSpacing.s))
            Text(
                when {
                    state.firstRun -> "$BRAND_NAME plays from a server that you, or someone you know, runs. Enter its address to begin."
                    signedIn -> "You'll be signed out of ${ServerAddress.display(state.current)}."
                    else -> "Enter the address of the server you want to sign in to."
                },
                style = FtType.body, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 440.dp),
            )
            Spacer(Modifier.height(FtSpacing.xl))
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                OutlinedTextField(
                    state.address, actions.onAddress, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Server address") }, placeholder = { Text(ServerAddress.EXAMPLE) },
                    leadingIcon = { Icon(Icons.Rounded.Dns, null, Modifier.size(20.dp)) },
                    isError = state.error != null,
                    supportingText = {
                        state.error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = FtType.body.copy(color = FtColors.Error)) }
                            ?: Text("For example ${ServerAddress.EXAMPLE}")
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { connect() }),
                )
                PrimaryButton(if (state.checking) "Checking…" else "Connect", null, connect, Modifier.fillMaxWidth(), enabled = state.canConnect)
                if (state.checking) {
                    val spinner = Modifier.size(24.dp).align(Alignment.CenterHorizontally)
                    // Static in screenshots: an endless animation never settles.
                    if (LocalInspectionMode.current) CircularProgressIndicator({ 0.7f }, spinner, strokeWidth = 2.dp)
                    else CircularProgressIndicator(spinner, strokeWidth = 2.dp)
                }
                state.httpSuggestion?.let { url ->
                    OutlinedButton(actions.onUseHttp, Modifier.fillMaxWidth().height(48.dp)) { Text("Try $url", maxLines = 1) }
                    Text(
                        "Home servers often don't use https. That's fine on a network you trust, but the connection isn't encrypted.",
                        style = FtType.caption, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                    )
                }
                actions.onDemo?.let { onDemo -> DemoButton(onDemo, enabled = !state.checking) }
            }
            Spacer(Modifier.height(FtSpacing.xxl))
        }
        actions.onBack?.let { onBack ->
            IconButton(onBack, Modifier.safeDrawingPadding().padding(4.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        }
    }
}
