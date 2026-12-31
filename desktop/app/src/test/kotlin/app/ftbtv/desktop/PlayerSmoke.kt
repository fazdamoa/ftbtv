package app.ftbtv.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.core.ui.di.ProvideAppContainer
import app.ftbtv.core.ui.nav.Route
import app.ftbtv.core.ui.theme.FtTheme
import app.ftbtv.core.ui.theme.FtType
import app.ftbtv.desktop.player.PlayerRoute
import app.ftbtv.desktop.player.PlayerWindowHost
import app.ftbtv.desktop.player.PlayerWindows
import app.ftbtv.desktop.window.DesktopPrefs
import app.ftbtv.desktop.window.DesktopServices
import app.ftbtv.desktop.window.LocalDesktopServices
import app.ftbtv.desktop.window.MainWindowHost
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.io.File
import javax.imageio.ImageIO

/**
 * Real-window smoke run of the player wiring (needs a display: `xvfb-run`; see `:app:playerSmoke`): main window →
 * Route.Player in demo mode with MpvEngine + MpvVideoWindow → main window hidden, video frame + overlay shown and
 * still recomposing → back → main window again. Writes full-screen PNGs and a summary to args[0].
 */
fun main(args: Array<String>) {
    val out = File(args.getOrElse(0) { "build/player-smoke" }).apply { mkdirs() }
    val data = File(out, "data").apply { deleteRecursively(); mkdirs() }
    val summary = StringBuilder()
    fun log(s: String) { println(s); summary.append(s).append('\n') }

    val prefs = DesktopPrefs.inDir(data)
    lateinit var container: AppContainer
    container = AppContainer(
        BuildInfo("app.ftbtv.desktop", 1, "0.1.0-smoke", debug = true),
        engineFactory = { PlayerWiring.createEngine(container.data, prefs) },
        detectProfile = { PlayerWiring.detectProfile(container.data.settingsStore) },
        dataDir = data, cacheDir = File(out, "cache"), windows = false,
    )
    runBlocking {
        container.data.settingsStore.update { it.copy(demoMode = true) }
        container.data.authRepository.login("demo", "demo")
    }
    log("libmpv: ${PlayerWiring.unavailableReason() ?: "available"}")
    val host = MainWindowHost()
    val windows = PlayerWindows()
    val services = DesktopServices(prefs = prefs, mainWindow = host, playerUnavailableReason = PlayerWiring::unavailableReason, playerWindows = windows)

    fun shoot(name: String) {
        val size = Toolkit.getDefaultToolkit().screenSize
        ImageIO.write(Robot().createScreenCapture(Rectangle(size)), "png", File(out, "$name.png"))
        val windows = AwtWindow.getWindows().filter { it.isShowing }.joinToString { "${it.javaClass.simpleName}${it.bounds.let { b -> "[${b.x},${b.y} ${b.width}x${b.height}]" }}" }
        log("$name: showing = $windows")
    }

    application {
        var showPlayer by remember { mutableStateOf(false) }
        val state = rememberWindowState(size = DpSize(1280.dp, 720.dp), position = WindowPosition(40.dp, 40.dp))
        Window(onCloseRequest = ::exitApplication, state = state, visible = !host.playerActive, title = "ftbtv smoke") {
            LaunchedEffect(Unit) { host.window = window }
            ProvideAppContainer(container) {
                CompositionLocalProvider(LocalDesktopServices provides services) {
                    FtTheme {
                        if (showPlayer) {
                            PlayerRoute(Route.Player("m603"), onExit = { showPlayer = false })
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Main window (browse)", style = FtType.display) }
                        }
                    }
                }
            }
        }
        PlayerWindowHost(services)
        LaunchedEffect(Unit) {
            delay(2_000); shoot("1-main")
            showPlayer = true
            delay(1_500); shoot("2-player-starting")
            log("main window visible while playing: ${host.window?.isVisible}")
            delay(8_000); shoot("3-player-after-8s")
            log("player frame: ${host.playerFrame?.title}; phase ${windows.session?.vm?.state?.value?.playback?.phase}")
            windows.session?.exit() // what the back button / Esc / closing the video window do
            delay(2_000); shoot("4-back")
            log("main window visible after leaving: ${host.window?.isVisible}")
            File(out, "summary.txt").writeText(summary.toString())
            exitApplication()
        }
    }
}
