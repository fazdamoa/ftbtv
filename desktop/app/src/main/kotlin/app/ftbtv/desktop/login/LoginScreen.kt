package app.ftbtv.desktop.login

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.ui.components.FtLogo
import app.ftbtv.core.ui.components.FtLogoSize
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.di.loginViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.LoginMode
import app.ftbtv.core.ui.vm.LoginUiState

/** Callbacks of [LoginContent] (one object so previews/tests can pass [LoginActions.None]). */
data class LoginActions(
    val onMode: (LoginMode) -> Unit = {},
    val onUsername: (String) -> Unit = {},
    val onPassword: (String) -> Unit = {},
    val onInviteCode: (String) -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onChangeServer: () -> Unit = {},
    val onDemo: () -> Unit = {},
) {
    companion object {
        val None = LoginActions()
    }
}

/** Stateful login: the shared LoginViewModel (password / register with invite / demo in dev builds). */
@Composable
fun LoginScreen(signedOutMessage: String? = null, onChangeServer: () -> Unit = {}) {
    val vm = ftViewModel { loginViewModel() }
    val state by vm.state.collectAsStateWithLifecycle()
    LoginContent(
        state = state,
        signedOutMessage = signedOutMessage,
        actions = LoginActions(
            onMode = vm::setMode,
            onUsername = vm::onUsername,
            onPassword = vm::onPassword,
            onInviteCode = vm::onInviteCode,
            onSubmit = vm::submit,
            onChangeServer = onChangeServer,
            onDemo = vm::enterDemoMode,
        ),
    )
}

object LoginTags {
    const val USERNAME = "login.username"
    const val PASSWORD = "login.password"
    const val INVITE = "login.invite"
    const val SUBMIT = "login.submit"
    const val DEMO = "login.demo"
    const val SERVER = "login.server"
    const val CHANGE_SERVER = "login.changeServer"
    const val ERROR = "login.error"
}

@Composable
fun LoginContent(
    state: LoginUiState,
    signedOutMessage: String? = null,
    actions: LoginActions = LoginActions.None,
) {
    val register = state.mode == LoginMode.Register
    Box(Modifier.fillMaxSize().background(FtColors.Background), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(420.dp)
                .verticalScroll(rememberScrollState())
                .padding(vertical = FtSpacing.xxl),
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
                Text(if (register) "Create your account" else "Sign in", style = FtType.headline)
                ModeSwitch(register, enabled = !state.busy, onMode = actions.onMode)
                signedOutMessage?.let { Text(it, style = FtType.body.copy(color = FtColors.Warning)) }

                if (register) {
                    OutlinedTextField(
                        value = state.inviteCode,
                        onValueChange = actions.onInviteCode,
                        label = { Text("Invite code") },
                        singleLine = true,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().testTag(LoginTags.INVITE),
                    )
                }
                OutlinedTextField(
                    value = state.username,
                    onValueChange = actions.onUsername,
                    label = { Text("Username") },
                    singleLine = true,
                    enabled = !state.busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag(LoginTags.USERNAME),
                )
                OutlinedTextField(
                    value = state.password,
                    onValueChange = actions.onPassword,
                    label = { Text("Password") },
                    supportingText = if (register) ({ Text("At least 10 characters") }) else null,
                    singleLine = true,
                    enabled = !state.busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (state.canSubmit) actions.onSubmit() }),
                    modifier = Modifier.fillMaxWidth().testTag(LoginTags.PASSWORD),
                )
                state.error?.let { Text(it, style = FtType.body.copy(color = FtColors.Error), modifier = Modifier.testTag(LoginTags.ERROR)) }

                Button(
                    onClick = actions.onSubmit,
                    enabled = state.canSubmit,
                    colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent),
                    modifier = Modifier.fillMaxWidth().height(44.dp).testTag(LoginTags.SUBMIT),
                ) {
                    if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), color = FtColors.OnAccent, strokeWidth = 2.dp)
                    else Text(if (register) "Create account" else "Sign in", style = FtType.bodyStrong.copy(color = FtColors.OnAccent))
                }

                if (state.demoAvailable) {
                    OutlinedButton(
                        onClick = actions.onDemo,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().testTag(LoginTags.DEMO),
                    ) { Text("Demo mode (no server)", style = FtType.bodyStrong) }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Server: ${ServerAddress.display(state.serverUrl)}",
                        style = FtType.label.copy(color = FtColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).testTag(LoginTags.SERVER),
                    )
                    TextButton(onClick = actions.onChangeServer, enabled = !state.busy, modifier = Modifier.testTag(LoginTags.CHANGE_SERVER)) {
                        Text("Change server", style = FtType.label.copy(color = FtColors.Accent))
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeSwitch(register: Boolean, enabled: Boolean, onMode: (LoginMode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(FtColors.SurfaceRaised, FtShapes.pill).padding(FtSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(FtSpacing.xs),
    ) {
        Segment("I have an account", selected = !register, enabled = enabled, modifier = Modifier.weight(1f)) { onMode(LoginMode.Password) }
        Segment("I have an invite", selected = register, enabled = enabled, modifier = Modifier.weight(1f)) { onMode(LoginMode.Register) }
    }
}

@Composable
private fun Segment(text: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = FtShapes.pill,
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (selected) FtColors.SurfaceHighlight else FtColors.SurfaceRaised,
            contentColor = if (selected) FtColors.TextPrimary else FtColors.TextSecondary,
        ),
        modifier = modifier,
    ) { Text(text, style = FtType.label) }
}
