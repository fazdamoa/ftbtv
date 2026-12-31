package app.ftbtv.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import coil3.SingletonImageLoader
import app.ftbtv.core.data.BuildInfo
import app.ftbtv.core.data.DesktopPaths
import app.ftbtv.core.data.io.LogRedactor
import app.ftbtv.core.ui.components.BrandAssets
import app.ftbtv.core.ui.di.AppContainer
import app.ftbtv.core.ui.theme.BRAND_NAME
import app.ftbtv.desktop.player.PlayerWindowHost
import app.ftbtv.desktop.player.PlayerWindows
import app.ftbtv.desktop.window.AppShortcuts
import app.ftbtv.desktop.window.DesktopPrefs
import app.ftbtv.desktop.window.DesktopServices
import app.ftbtv.desktop.window.LocalDesktopServices
import app.ftbtv.desktop.window.MainWindowHost
import app.ftbtv.desktop.window.SingleInstance
import app.ftbtv.desktop.window.WindowPrefs
import app.ftbtv.desktop.window.rememberPersistentWindowState
import kotlinx.coroutines.launch
import java.awt.Dimension
import java.awt.EventQueue
import kotlin.system.exitProcess

/** Smallest window the layouts are designed for (logical px). */
val MIN_WINDOW = Dimension(1100, 680)

fun buildInfo(): BuildInfo = BuildInfo(
    applicationId = BuildConfig.APPLICATION_ID,
    versionCode = BuildConfig.VERSION_CODE,
    versionName = BuildConfig.VERSION_NAME,
    debug = BuildConfig.DEV || System.getProperty("ftbtv.dev").toBoolean(),
    serverUrl = BuildConfig.SERVER_URL,
    repoUrl = BuildConfig.REPO_URL,
    updateKey = BuildConfig.UPDATE_KEY,
)

fun main() {
    LogRedactor.install() // before anything can print or log
    // libmpv: the launcher passes -Dftbtv.mpvDir; otherwise use DesktopPaths' fallback (<home>\mpv or the dev cache).
    if (System.getProperty("ftbtv.mpvDir").isNullOrBlank()) System.setProperty("ftbtv.mpvDir", DesktopPaths.mpvDir.path)

    val dataDir = DesktopPaths.dataDir
    // One ftbtv per user: a second launch brings the running one to the front and exits.
    val instance = when (val r = SingleInstance.acquire(dataDir)) {
        SingleInstance.Result.AlreadyRunning -> exitProcess(0)
        is SingleInstance.Result.Primary -> r.instance
    }

    val prefs = DesktopPrefs.inDir(dataDir)
    lateinit var container: AppContainer
    container = AppContainer(
        buildInfo(),
        engineFactory = { PlayerWiring.createEngine(container.data, prefs) },
        detectProfile = { PlayerWiring.detectProfile(container.data.settingsStore) },
        dataDir = dataDir,
    )
    SingletonImageLoader.setSafe { container.newImageLoader(it) }

    val host = MainWindowHost()
    val services = DesktopServices(
        prefs = prefs,
        mainWindow = host,
        playerUnavailableReason = PlayerWiring::unavailableReason,
        mpvDir = System.getProperty("ftbtv.mpvDir"),
        playerWindows = PlayerWindows(),
    )
    instance.onActivate = { EventQueue.invokeLater { host.bringToFront() } }

    application {
        val windowPrefs = remember { WindowPrefs(container.dataDir) }
        val state = rememberPersistentWindowState(windowPrefs)
        val scope = rememberCoroutineScope()
        var quitting by remember { mutableStateOf(false) }

        /**
         * Graceful exit: save the window, stop the active playback and give its `stop` report a moment to reach the
         * server, release the single-instance lock, then leave. Settings are written synchronously on change.
         */
        fun quit() {
            if (quitting) return
            quitting = true
            windowPrefs.save(state)
            host.playerFrame?.isVisible = false
            scope.launch {
                services.activePlayback.stopAndFlush(container.appScope)
                instance.release()
                exitApplication()
            }
        }

        Window(
            onCloseRequest = ::quit,
            state = state,
            // Hidden while the player's own video window stands in for it (see player/PlayerScreen.kt).
            visible = !host.playerActive && !quitting,
            title = BRAND_NAME,
            icon = remember { BitmapPainter(BrandAssets.emblem) },
            onPreviewKeyEvent = { e -> AppShortcuts.handle(e) },
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = MIN_WINDOW
                host.window = window
                // After an update installer started (silent install + relaunch), get out of its way.
                container.data.onUpdateInstallerStarted = { EventQueue.invokeLater { quit() } }
            }
            CompositionLocalProvider(LocalDesktopServices provides services) {
                FtDesktopApp(container)
            }
        }
        // The player's video window, at application level: it keeps recomposing while the main window is hidden.
        if (!quitting) PlayerWindowHost(services)
    }
}
