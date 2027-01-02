package app.ftbtv.feature.mobile.login

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.ApproveDeviceUiState
import app.ftbtv.core.ui.vm.LoginMode
import app.ftbtv.core.ui.vm.LoginUiState
import app.ftbtv.feature.mobile.ui.PrimaryButton
import app.ftbtv.core.ui.components.FtLogo
import app.ftbtv.core.ui.components.FtLogoSize

class LoginActions(
    val onMode: (LoginMode) -> Unit = {},
    val onUsername: (String) -> Unit = {},
    val onPassword: (String) -> Unit = {},
    val onInviteCode: (String) -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onChangeServer: () -> Unit = {},
    val onDemo: () -> Unit = {},
)

/** The soft coral light in the corner of the signed-out screens. */
internal fun loginGlow() = Brush.radialGradient(listOf(Color(0x33FF7059), Color.Transparent), radius = 900f, center = Offset(0f, 0f))

/** Password sign-in / register with invite code, the server it's for, demo mode (debug). */
@Composable
fun LoginContent(state: LoginUiState, actions: LoginActions, notice: String? = null) {
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val register = state.mode == LoginMode.Register
    Box(
        Modifier.fillMaxSize().background(FtColors.Background).background(loginGlow()),
    ) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = FtSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(56.dp))
            BrandMark()
            Spacer(Modifier.height(FtSpacing.s))
            Text(if (register) "Create your account" else "Welcome back", style = FtType.body, textAlign = TextAlign.Center)
            Spacer(Modifier.height(FtSpacing.xxl))
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                notice?.let { Notice(it) }
                val segColors = SegmentedButtonDefaults.colors(
                    activeContainerColor = FtColors.Accent.copy(alpha = 0.16f), activeContentColor = FtColors.Accent, activeBorderColor = FtColors.Outline,
                    inactiveContainerColor = Color.Transparent, inactiveContentColor = FtColors.TextSecondary, inactiveBorderColor = FtColors.Outline,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(!register, { actions.onMode(LoginMode.Password) }, SegmentedButtonDefaults.itemShape(0, 2), colors = segColors) { Text("Sign in") }
                    SegmentedButton(register, { actions.onMode(LoginMode.Register) }, SegmentedButtonDefaults.itemShape(1, 2), colors = segColors) { Text("Register") }
                }
                if (register) {
                    OutlinedTextField(
                        state.inviteCode, actions.onInviteCode, Modifier.fillMaxWidth(), label = { Text("Invite code") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Next),
                    )
                }
                OutlinedTextField(
                    state.username, actions.onUsername, Modifier.fillMaxWidth(), label = { Text("Username") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    state.password, actions.onPassword, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
                    supportingText = if (register) ({ Text("At least 10 characters") }) else null,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { actions.onSubmit() }),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPassword) "Hide password" else "Show password")
                        }
                    },
                )
                state.error?.let { Text(it, style = FtType.body.copy(color = FtColors.Error)) }
                PrimaryButton(
                    text = when {
                        state.busy && register -> "Creating account…"
                        state.busy -> "Signing in…"
                        register -> "Create account"
                        else -> "Sign in"
                    },
                    icon = null, onClick = actions.onSubmit, enabled = state.canSubmit, modifier = Modifier.fillMaxWidth(),
                )
                ServerRow(state.serverUrl, actions.onChangeServer)
                if (state.demoAvailable) DemoButton(actions.onDemo, enabled = !state.busy)
            }
            Spacer(Modifier.height(FtSpacing.xxl))
        }
    }
}

@Composable
fun BrandMark(modifier: Modifier = Modifier) {
    FtLogo(FtLogoSize.hero, modifier)
}

@Composable
private fun Notice(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FtColors.Warning.copy(alpha = 0.12f)).padding(FtSpacing.m),
        style = FtType.body.copy(color = FtColors.Warning),
    )
}

/** Which server this signs in to; tap to change it. */
@Composable
private fun ServerRow(url: String, onChange: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Change server", onClick = onChange).padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Dns, null, Modifier.size(18.dp), tint = FtColors.TextSecondary)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("Server", style = FtType.label.copy(color = FtColors.TextSecondary))
            Text(ServerAddress.display(url).ifBlank { "Not set" }, style = FtType.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("Change", style = FtType.label.copy(color = FtColors.Accent))
    }
}

@Composable
internal fun DemoButton(onDemo: () -> Unit, enabled: Boolean) {
    OutlinedButton(onClick = onDemo, modifier = Modifier.fillMaxWidth().height(48.dp), enabled = enabled) { Text("Try demo mode") }
    Text("Debug build: demo mode uses built-in sample data, no server needed.", style = FtType.caption, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

// ------------------------------------------------------------------ Approve a TV

/**
 * Enter the code shown on the TV (`POST /v1/auth/device/approve`). Reached from Settings, or from a scanned
 * `…/link?code=` in builds with a baked-in server address.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApproveDeviceContent(state: ApproveDeviceUiState, onCode: (String) -> Unit, onApprove: () -> Unit, onBack: () -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().background(FtColors.Background)) {
        TopAppBar(
            title = { Text("Sign in a TV") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = FtColors.Background),
        )
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = FtSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(FtSpacing.xl))
            Box(Modifier.size(88.dp).clip(CircleShape).background(FtColors.SurfaceRaised), contentAlignment = Alignment.Center) {
                Icon(if (state.done) Icons.Rounded.CheckCircle else Icons.Rounded.Tv, null, Modifier.size(44.dp), tint = if (state.done) FtColors.Success else FtColors.Accent)
            }
            Spacer(Modifier.height(FtSpacing.xl))
            if (state.done) {
                Text("TV signed in", style = FtType.headline)
                Spacer(Modifier.height(FtSpacing.s))
                Text("Your TV will continue on its own in a few seconds.", style = FtType.body, textAlign = TextAlign.Center)
                Spacer(Modifier.height(FtSpacing.xl))
                PrimaryButton("Done", null, onDone, Modifier.widthIn(min = 200.dp))
            } else {
                Text("Enter the code on your TV", style = FtType.headline, textAlign = TextAlign.Center)
                Spacer(Modifier.height(FtSpacing.s))
                Text("Open $BRAND_NAME on the TV. It shows a code like ABCD-1234. Type it here to sign the TV in to your account.",
                    style = FtType.body, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
                Spacer(Modifier.height(FtSpacing.xl))
                OutlinedTextField(
                    state.code, onCode, Modifier.widthIn(max = 420.dp).fillMaxWidth(), singleLine = true,
                    label = { Text("TV code") }, placeholder = { Text("ABCD-1234") },
                    textStyle = FtType.headline.copy(fontFamily = FontFamily.Monospace, letterSpacing = 3.sp, textAlign = TextAlign.Center),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onApprove() }),
                    isError = state.error != null,
                    supportingText = state.error?.let { { Text(it) } },
                )
                Spacer(Modifier.height(FtSpacing.l))
                PrimaryButton(
                    if (state.busy) "Approving…" else "Approve TV", null, onApprove,
                    Modifier.widthIn(max = 420.dp).fillMaxWidth(), enabled = !state.busy && state.code.isNotBlank(),
                )
                if (state.busy) {
                    Spacer(Modifier.height(FtSpacing.m))
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                Spacer(Modifier.height(FtSpacing.l))
                TextButton(onClick = onBack) { Text("Cancel") }
            }
        }
    }
}
