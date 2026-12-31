package app.ftbtv.desktop.settings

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.ui.di.approveDeviceViewModel
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtShapes
import app.ftbtv.core.ui.theme.FtSpacing
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.core.ui.vm.ApproveDeviceUiState
import app.ftbtv.desktop.player.PlayerIcons

/** Route.ApproveDevice: sign a TV in as you by approving the code it shows. */
@Composable
fun ApproveDeviceScreen(userCode: String?, onBack: () -> Unit) {
    val vm = ftViewModel(key = "approve:${userCode.orEmpty()}") { approveDeviceViewModel(userCode) }
    val state by vm.state.collectAsStateWithLifecycle()
    ApproveDeviceContent(state, onCode = vm::onCode, onApprove = vm::approve, onBack = onBack)
}

@Composable
fun ApproveDeviceContent(state: ApproveDeviceUiState, onCode: (String) -> Unit, onApprove: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(FtColors.Background).padding(FtSpacing.xl)) {
        PageHeader("Sign in a TV", "Approve the code your TV shows, and it signs in with your account.", onBack)
        Spacer(Modifier.height(FtSpacing.xxl))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.width(520.dp).background(FtColors.Surface, FtShapes.cardLarge).border(1.dp, FtColors.Outline, FtShapes.cardLarge).padding(FtSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(FtSpacing.m),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(PlayerIcons.Tv, null, Modifier.size(32.dp), tint = FtColors.Accent)
                    Spacer(Modifier.width(FtSpacing.m))
                    Text("On the TV, open ftbtv and choose “Sign in with a code”.", style = FtType.bodyStrong)
                }
                if (state.done) {
                    Row(Modifier.testTag(SettingsTags.APPROVE_DONE), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, null, Modifier.size(28.dp), tint = FtColors.Success)
                        Spacer(Modifier.width(FtSpacing.s))
                        Column {
                            Text("Approved", style = FtType.title.copy(color = FtColors.Success))
                            Text("The TV signs in within a few seconds.", style = FtType.body)
                        }
                    }
                    TextButton(onClick = onBack) { Text("Done") }
                } else {
                    OutlinedTextField(
                        value = state.code,
                        onValueChange = onCode,
                        label = { Text("Code on the TV") },
                        placeholder = { Text("ABCD-1234") },
                        singleLine = true,
                        enabled = !state.busy,
                        isError = state.error != null,
                        textStyle = FtType.headline.copy(fontFamily = FontFamily.Monospace, letterSpacing = 3.sp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { onApprove() }),
                        modifier = Modifier.fillMaxWidth().testTag(SettingsTags.APPROVE_CODE),
                    )
                    state.error?.let { Text(it, style = FtType.body.copy(color = FtColors.Error), modifier = Modifier.testTag(SettingsTags.APPROVE_ERROR)) }
                    Button(
                        onClick = onApprove,
                        enabled = state.code.isNotBlank() && !state.busy,
                        colors = ButtonDefaults.buttonColors(containerColor = FtColors.Accent, contentColor = FtColors.OnAccent),
                        modifier = Modifier.fillMaxWidth().height(44.dp).testTag(SettingsTags.APPROVE_SUBMIT),
                    ) {
                        if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), color = FtColors.OnAccent, strokeWidth = 2.dp)
                        else Text("Approve", style = FtType.bodyStrong.copy(color = FtColors.OnAccent))
                    }
                    Text("Only approve a code you can see on your own TV right now.", style = FtType.caption)
                }
            }
        }
    }
}
