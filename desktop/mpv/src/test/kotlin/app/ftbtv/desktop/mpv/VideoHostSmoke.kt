package app.ftbtv.desktop.mpv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.ftbtv.core.player.LoadRequest
import app.ftbtv.desktop.mpv.video.MpvVideoWindow
import kotlinx.coroutines.delay
import okhttp3.mockwebserver.MockWebServer
import java.awt.Rectangle
import java.awt.Robot
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JFrame
import kotlin.system.exitProcess

/**
 * Manual/CI smoke run of the video host on X11 (Linux dev only; Windows is the target): `./gradlew :mpv:videoHostSmoke`
 * under xvfb-run. Uses `vo=x11` (no GPU needed). Writes screenshots + a summary to build/smoke.
 * Args: <media file> <out dir> <overlay|builtin>.
 */
fun main(args: Array<String>) {
    val media = File(args[0])
    require(media.isFile) { "run FTBTV_MPV_IT=1 ./gradlew :mpv:test first (creates ${media.path})" }
    val out = File(args[1]).apply { mkdirs() }
    // The engine only opens http(s) addresses, so the file is served like a real stream.
    val server = MockWebServer().apply { dispatcher = MediaDispatcher(media.readBytes()); start() }
    val builtIn = args.getOrElse(2) { "overlay" } == "builtin"
    val summary = StringBuilder()
    fun note(s: String) { println("smoke: $s"); summary.appendLine(s) }

    val engine = MpvEngine(
        MpvSettings(builtInControls = builtIn, videoOutputDriver = "x11", hardwareDecoding = false, hdrOutput = false, logLevel = "warn"),
        prober = { null },
        logger = { level, prefix, text -> if (level != "v") println("mpv[$prefix/$level] $text") },
    )
    var frameRef: JFrame? = null

    application {
        var fullscreen by remember { mutableStateOf(false) }
        var open by remember { mutableStateOf(true) }
        // A Compose window keeps application{} alive (the video frame is plain AWT).
        Window(onCloseRequest = {}, visible = false) {}
        if (open) {
            MpvVideoWindow(
                engine = engine, title = "ftbtv smoke", fullscreen = fullscreen,
                onFullscreenChange = { fullscreen = it }, onCloseRequest = { open = false },
                onWindowCreated = { frameRef = it },
            ) {
                Box(Modifier.fillMaxSize()) {
                    if (controlsVisible) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(48.dp).background(Color.Red))
                }
            }
        }
        LaunchedEffect(Unit) {
            engine.load(LoadRequest(server.url("/file").toString(), "video/x-matroska", 10_000, "Smoke"))
            fun shot(name: String) {
                val f = frameRef ?: return
                val screen = Rectangle(java.awt.Toolkit.getDefaultToolkit().screenSize)
                val img = Robot().createScreenCapture(screen)
                ImageIO.write(img, "png", File(out, "$name.png"))
                val canvas = f.contentPane.getComponent(0)
                val c = Rectangle(canvas.locationOnScreen, canvas.size)
                val overlay = f.ownedWindows.firstOrNull { it.isShowing }
                fun px(x: Int, y: Int) = "%06X".format(img.getRGB(x.coerceIn(0, img.width - 1), y.coerceIn(0, img.height - 1)) and 0xFFFFFF)
                note("$name: frame=${f.bounds} canvas=$c overlay=${overlay?.bounds} engine.isPlaying=${engine.isPlaying} pos=${engine.positionMs}")
                note("$name: pixels centre=${px(c.centerX.toInt(), c.centerY.toInt())} quarter=${px(c.x + c.width / 4, c.y + c.height / 4)} bottom=${px(c.centerX.toInt(), c.y + c.height - 10)}")
            }
            delay(5_000)
            shot("1-windowed")
            fullscreen = true
            delay(2_500)
            shot("2-fullscreen")
            fullscreen = false
            delay(2_000)
            shot("3-restored")
            note("tracks=${engine.tracks()}")
            open = false
            delay(1_000)
            note("released=${engine.isShutdown.value}")
            File(out, "summary-${if (builtIn) "builtin" else "overlay"}.txt").writeText(summary.toString())
            exitProcess(0)
        }
    }
}
