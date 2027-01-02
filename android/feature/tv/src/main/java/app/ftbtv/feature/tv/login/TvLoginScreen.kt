package app.ftbtv.feature.tv.login

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.ui.components.QrCode
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.vm.DeviceCodeStatus
import app.ftbtv.core.ui.vm.LoginMode
import app.ftbtv.core.ui.vm.LoginUiState
import app.ftbtv.feature.tv.focus.tryFocus
import app.ftbtv.feature.tv.ui.Spinner
import app.ftbtv.feature.tv.ui.TvButton
import app.ftbtv.feature.tv.ui.TvDims
import app.ftbtv.feature.tv.ui.TvTextField
import app.ftbtv.feature.tv.ui.TvType
import app.ftbtv.core.ui.components.FtLogo
import app.ftbtv.core.ui.components.FtLogoSize

class LoginActions(
    val onMode: (LoginMode) -> Unit = {},
    val onUsername: (String) -> Unit = {},
    val onPassword: (String) -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onNewCode: () -> Unit = {},
    val onChangeServer: () -> Unit = {},
    val onDemo: () -> Unit = {},
)

/**
 * TV sign-in. Device code first: the code, a QR of `verificationUrlComplete` and the short URL, large. Secondary:
 * password sign-in, another server, and Demo mode in debug builds.
 * [signOutMessage] explains a forced sign-out.
 */
@Composable
fun LoginContent(
    state: LoginUiState,
    actions: LoginActions,
    modifier: Modifier = Modifier,
    signOutMessage: String? = null,
) {
    TvLoginBackground(modifier) {
        when {
            state.mode == LoginMode.DeviceCode -> DeviceCodePane(state, actions, signOutMessage)
            else -> {
                BackHandler { actions.onMode(LoginMode.DeviceCode) }
                PasswordPane(state, actions)
            }
        }
    }
}

/** Near-black with a soft coral light: the backdrop of the signed-out screens. */
@Composable
internal fun TvLoginBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.fillMaxSize().background(FtColors.Background)
            .background(Brush.radialGradient(listOf(FtColors.Accent.copy(alpha = 0.10f), Color.Transparent), radius = 1400f)),
    ) { content() }
}

@Composable
internal fun Brand() {
    FtLogo(FtLogoSize.header)
}

@Composable
private fun DeviceCodePane(state: LoginUiState, actions: LoginActions, signOutMessage: String?) {
    val primary = remember { FocusRequester() }
    val code = state.deviceCode
    Row(
        Modifier.fillMaxSize().padding(horizontal = 72.dp, vertical = TvDims.safeStart),
        horizontalArrangement = Arrangement.spacedBy(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            Brand()
            Text("Sign in to start watching", style = TvType.display)
            signOutMessage?.let { Text(it, style = TvType.body.copy(color = FtColors.Warning)) }
            Spacer(Modifier.height(FtSpacing.s))
            Step(1, "On your phone, open") {
                Text(code?.verificationUrl?.let(ServerAddress::display) ?: "…", style = TvType.headline.copy(color = FtColors.TextPrimary))
            }
            Step(2, "Enter this code") {
                CodeBoxes(code?.userCode)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), modifier = Modifier.height(36.dp)) {
                when (state.deviceStatus) {
                    DeviceCodeStatus.Starting, DeviceCodeStatus.Idle -> { Spinner(size = 20.dp); Text("Getting a code…", style = TvType.body) }
                    DeviceCodeStatus.Waiting -> { Spinner(size = 20.dp); Text("Waiting for you to approve it…", style = TvType.body) }
                    DeviceCodeStatus.Expired -> Text("That code expired.", style = TvType.bodyStrong.copy(color = FtColors.Warning))
                    DeviceCodeStatus.Denied -> Text("Sign-in was denied on the phone.", style = TvType.bodyStrong.copy(color = FtColors.Error))
                    DeviceCodeStatus.Error -> Text(state.error ?: "Couldn't reach the server.", style = TvType.bodyStrong.copy(color = FtColors.Error))
                }
            }
            Spacer(Modifier.height(FtSpacing.s))
            Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
                val needsNewCode = state.deviceStatus in setOf(DeviceCodeStatus.Expired, DeviceCodeStatus.Denied, DeviceCodeStatus.Error)
                if (needsNewCode) TvButton("Get a new code", actions.onNewCode, Modifier.focusRequester(primary), icon = Icons.Default.Refresh, primary = true)
                TvButton("Use a password", { actions.onMode(LoginMode.Password) }, if (needsNewCode) Modifier else Modifier.focusRequester(primary), icon = Icons.Default.Lock)
                TvButton("Change server", actions.onChangeServer, icon = Icons.Default.Settings)
                if (state.demoAvailable) TvButton("Demo mode", actions.onDemo)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(FtSpacing.m)) {
            Box(Modifier.size(260.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(FtSpacing.m), contentAlignment = Alignment.Center) {
                if (code != null) QrCode(code.verificationUrlComplete, Modifier.size(236.dp)) else Spinner(color = FtColors.OnAccent)
            }
            Text("Or scan with your phone's camera", style = TvType.body, textAlign = TextAlign.Center)
            Text("In the $BRAND_NAME app: Settings › Sign in a TV", style = TvType.body.copy(color = FtColors.TextSecondary), textAlign = TextAlign.Center)
        }
    }
    LaunchedEffect(state.deviceStatus) { primary.tryFocus() }
}

@Composable
private fun Step(n: Int, title: String, content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.l)) {
        Box(Modifier.size(28.dp).clip(RoundedCornerShape(50)).background(FtColors.SurfaceHighlight), contentAlignment = Alignment.Center) {
            Text(n.toString(), style = TvType.label.copy(color = FtColors.Accent))
        }
        Column(verticalArrangement = Arrangement.spacedBy(FtSpacing.xs)) {
            Text(title, style = TvType.body)
            content()
        }
    }
}

/** "ABCD-1234" as big monospaced tiles. */
@Composable
private fun CodeBoxes(code: String?) {
    val text = code ?: "····-····"
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        text.forEach { ch ->
            if (ch == '-') {
                Text("–", Modifier.padding(horizontal = 4.dp), style = TvType.display.copy(color = FtColors.TextTertiary))
            } else {
                Box(
                    Modifier.width(44.dp).height(58.dp).clip(RoundedCornerShape(8.dp)).background(FtColors.SurfaceRaised),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(ch.toString(), style = TvType.display.copy(color = FtColors.Accent, fontFamily = FontFamily.Monospace, fontSize = 34.sp))
                }
            }
        }
    }
}

@Composable
private fun PasswordPane(state: LoginUiState, actions: LoginActions) {
    val first = remember { FocusRequester() }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 72.dp, vertical = TvDims.safeStart),
        verticalArrangement = Arrangement.spacedBy(FtSpacing.l, Alignment.CenterVertically),
    ) {
        Brand()
        Text("Sign in with your password", style = TvType.display)
        TvTextField(state.username, actions.onUsername, "Username", Modifier.width(480.dp).focusRequester(first), placeholder = "Your username", imeAction = ImeAction.Next)
        TvTextField(
            state.password, actions.onPassword, "Password", Modifier.width(480.dp), placeholder = "Your password",
            password = true, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, onImeAction = actions.onSubmit,
            error = state.error,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FtSpacing.m), verticalAlignment = Alignment.CenterVertically) {
            TvButton(if (state.busy) "Signing in…" else "Sign in", actions.onSubmit, enabled = state.canSubmit, primary = true)
            TvButton("Use a code instead", { actions.onMode(LoginMode.DeviceCode) })
            if (state.busy) Spinner(size = 24.dp)
        }
    }
    LaunchedEffect(Unit) { first.tryFocus() }
}
