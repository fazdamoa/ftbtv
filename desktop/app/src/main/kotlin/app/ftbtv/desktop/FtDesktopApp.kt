package app.ftbtv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ftbtv.core.data.auth.AuthState
import app.ftbtv.core.ui.components.FtGlyph
import app.ftbtv.core.ui.components.FtLogoSize
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.core.ui.di.ProvideAppContainer
import app.ftbtv.core.ui.di.appViewModel
import app.ftbtv.core.ui.di.ftViewModel
import app.ftbtv.core.ui.theme.FtColors
import app.ftbtv.core.ui.theme.FtTheme
import app.ftbtv.core.ui.vm.AppViewModel
import app.ftbtv.desktop.login.LoginScreen
import app.ftbtv.desktop.server.ServerSetupScreen
import app.ftbtv.desktop.shell.Shell

/** Root of the window: theme, DI, and the auth switch (splash → server address → sign-in → signed-in shell). */
@Composable
fun FtDesktopApp(container: AppContainer) {
    ProvideAppContainer(container) {
        FtTheme {
            Box(Modifier.fillMaxSize().background(FtColors.Background)) {
                val appVm = ftViewModel { appViewModel() }
                val auth by appVm.authState.collectAsStateWithLifecycle()
                val needsServer by appVm.needsServer.collectAsStateWithLifecycle()
                var changingServer by remember { mutableStateOf(false) }
                when (val a = auth) {
                    AuthState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { FtGlyph(FtLogoSize.hero) }
                    is AuthState.SignedOut -> when {
                        needsServer -> ServerSetupScreen()
                        changingServer -> ServerSetupScreen(onClose = { changingServer = false })
                        else -> LoginScreen(signedOutMessage = AppViewModel.signOutMessage(a.reason), onChangeServer = { changingServer = true })
                    }
                    is AuthState.SignedIn -> if (needsServer) ServerSetupScreen() else Shell(a.user)
                }
            }
        }
    }
}
