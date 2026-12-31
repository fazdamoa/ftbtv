package app.ftbtv.desktop.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import app.ftbtv.core.data.io.AtomicFiles
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.io.File
import java.util.Properties

/** Remembers the window's size, position and maximized state in `<dataDir>/window.properties`. */
class WindowPrefs(dataDir: File) {
    private val file = File(dataDir, "window.properties")

    data class Saved(val x: Int?, val y: Int?, val width: Int, val height: Int, val maximized: Boolean)

    fun load(): Saved? = runCatching {
        val p = Properties().apply { file.inputStream().use { load(it) } }
        Saved(
            x = p.getProperty("x")?.toIntOrNull(),
            y = p.getProperty("y")?.toIntOrNull(),
            width = p.getProperty("width")!!.toInt(),
            height = p.getProperty("height")!!.toInt(),
            maximized = p.getProperty("maximized").toBoolean(),
        )
    }.getOrNull()

    fun save(state: WindowState) {
        val pos = state.position
        val text = buildString {
            if (pos is WindowPosition.Absolute) {
                append("x=${pos.x.value.toInt()}\n")
                append("y=${pos.y.value.toInt()}\n")
            }
            append("width=${state.size.width.value.toInt()}\n")
            append("height=${state.size.height.value.toInt()}\n")
            append("maximized=${state.placement == WindowPlacement.Maximized}\n")
        }
        runCatching { AtomicFiles.writeText(file, text) }
    }

    companion object {
        val DEFAULT_SIZE = DpSize(1280.dp, 800.dp)

        /** True if a window at this spot would be at least partly on some screen (monitors get unplugged). */
        fun onScreen(x: Int, y: Int, w: Int, h: Int): Boolean = runCatching {
            val r = Rectangle(x, y, w, h)
            GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { it.defaultConfiguration.bounds.intersects(r) }
        }.getOrDefault(false)
    }
}

/** A WindowState restored from [prefs] (centered at the default size the first time, or if it'd be off-screen). */
@Composable
fun rememberPersistentWindowState(prefs: WindowPrefs): WindowState = remember {
    val saved = prefs.load()
    val size = saved?.let { DpSize(it.width.coerceAtLeast(1100).dp, it.height.coerceAtLeast(680).dp) } ?: WindowPrefs.DEFAULT_SIZE
    val position = if (saved?.x != null && saved.y != null && WindowPrefs.onScreen(saved.x, saved.y, saved.width, saved.height)) {
        WindowPosition(saved.x.dp, saved.y.dp)
    } else {
        WindowPosition(Alignment.Center)
    }
    WindowState(
        placement = if (saved?.maximized == true) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = position,
        size = size,
    )
}
