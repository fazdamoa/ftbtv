package app.ftbtv.desktop.server

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.ui.components.FtLogo
import app.ftbtv.core.ui.components.FtLogoSize
import app.ftbtv.core.ui.di.LocalAppContainer
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.loginViewModel
import app.ftbtv.core.ui.di.serverSetupViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.ServerSetupUiState
import app.ftbtv.core.ui.vm.ServerSetupViewModel

/** Callbacks of the server address form (one object so tests can pass [ServerSetupActions.None]). */
data class ServerSetupActions(
    val onAddress: (String) -> Unit = {},
    val onConnect: () -> Unit = {},
    val onUseHttp: () -> Unit = {},
) {
    companion object {
        val None = ServerSetupActions()
        fun of(vm: ServerSetupViewModel) = ServerSetupActions(vm::onAddress, vm::connect, vm::useHttp)
    }
}

object ServerSetupTags {
    const val FIELD = "server.address"
    const val CONNECT = "server.connect"
    const val USE_HTTP = "server.useHttp"
    const val ERROR = "server.error"
    const val CANCEL = "server.cancel"
    const val DEMO = "server.demo"
}

/**
 * The first screen when no server address is baked in, and "Change server" from the sign-in screen. [onClose] is null on
 * first run (there is nothing to go back to); the root moves on by itself once an address is saved.
 */
@Composable
fun ServerSetupScreen(onClose: (() -> Unit)? = null) {
    val vm = ftViewModel { serverSetupViewModel() }
    val state by vm.state.collectAsStateWithLifecycle()
    // The ViewModel outlives this screen, and Settings may have changed the address since: start and end clean.
    DisposableEffect(vm) {
        vm.reset()
        onDispose { vm.reset() }
    }
    LaunchedEffect(state.connected) { if (state.connected) onClose?.invoke() }
    val demo = if (LocalAppContainer.current.buildInfo.debug) ftViewModel { loginViewModel() } else null
    ServerSetupContent(state, ServerSetupActions.of(vm), onCancel = onClose, onDemo = demo?.let { it::enterDemoMode })
}

@Composable
fun ServerSetupContent(
    state: ServerSetupUiState,
    actions: ServerSetupActions = ServerSetupActions.None,
    onCancel: (() -> Unit)? = null,
    onDemo: (() -> Unit)? = null,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { } // the field misses a focus change in its first frame: its label would cover the example address
        runCatching { focus.requestFocus() }
    }
    Box(
        Modifier.fillMaxSize().background(FtColors.Background).onPreviewKeyEvent { e ->
            val cancel = onCancel != null && e.type == KeyEventType.KeyDown && e.key == Key.Escape
            if (cancel) onCancel?.invoke()
            cancel
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(460.dp).verticalScroll(rememberScrollState()).padding(vertical = FtSpacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FtLogo(FtLogoSize.hero)
            Spacer(Modifier.height(FtSpacing.xxl))
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(FtColors.Surface, FtShapes.cardLarge)
                    .border(1.dp, FtColors.Outline, FtShapes.cardLarge)
                    .padding(FtSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
            ) {
                Text(if (state.firstRun) "Connect to your server" else "Change server", style = FtType.headline)
                Text(
                    if (state.firstRun) "ftbtv plays from a server that you or someone you know runs. Enter its address; whoever runs it can tell you."
                    else "You'll sign in again on the new server.",
                    style = FtType.body,
                )
                ServerAddressField(state, actions, Modifier.fillMaxWidth().focusRequester(focus))
                ServerAddressProblem(state, actions)
                Button(
                    onClick = actions.onConnect,
                    enabled = state.canConnect,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FtColors.Accent, contentColor = FtColors.OnAccent,
                        disabledContentColor = FtColors.TextSecondary,
                    ),
                    modifier = Modifier.fillMaxWidth().height(44.dp).testTag(ServerSetupTags.CONNECT),
                ) {
                    if (state.checking) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = FtColors.Accent, strokeWidth = 2.dp)
                        Spacer(Modifier.width(FtSpacing.s))
                    }
                    Text(if (state.checking) "Checking…" else "Connect", style = FtType.bodyStrong, color = LocalContentColor.current)
                }
                onCancel?.let {
                    TextButton(onClick = it, modifier = Modifier.fillMaxWidth().testTag(ServerSetupTags.CANCEL)) {
                        Text("Cancel", style = FtType.label.copy(color = FtColors.TextSecondary))
                    }
                }
                onDemo?.let {
                    OutlinedButton(onClick = it, enabled = !state.checking, modifier = Modifier.fillMaxWidth().testTag(ServerSetupTags.DEMO)) {
                        Text("Demo mode (no server)", style = FtType.bodyStrong)
                    }
                }
            }
        }
    }
}

/** The address field itself; Enter connects. Also used in Settings → Server. */
@Composable
fun ServerAddressField(state: ServerSetupUiState, actions: ServerSetupActions, modifier: Modifier = Modifier, canSubmit: Boolean = state.canConnect) {
    OutlinedTextField(
        value = state.address,
        onValueChange = actions.onAddress,
        label = { Text("Server address") },
        placeholder = { Text(ServerAddress.EXAMPLE, style = FtType.body.copy(color = FtColors.TextSecondary)) },
        singleLine = true,
        isError = state.error != null,
        enabled = !state.checking,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onGo = { if (canSubmit) actions.onConnect() }),
        modifier = modifier.testTag(ServerSetupTags.FIELD),
    )
}

/** Why the address didn't work, and the http:// version as one button when that may be the fix. */
@Composable
fun ServerAddressProblem(state: ServerSetupUiState, actions: ServerSetupActions) {
    state.error?.let { Text(it, style = FtType.body.copy(color = FtColors.Error), modifier = Modifier.testTag(ServerSetupTags.ERROR)) }
    state.httpSuggestion?.let {
        OutlinedButton(onClick = actions.onUseHttp, enabled = !state.checking, modifier = Modifier.fillMaxWidth().testTag(ServerSetupTags.USE_HTTP)) {
            Text("Try $it", style = FtType.bodyStrong)
        }
    }
}
