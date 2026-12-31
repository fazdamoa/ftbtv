package app.ftbtv.desktop.window

import app.ftbtv.core.data.io.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.StringReader
import java.util.Properties

/**
 * Desktop-only preferences that have no field in the shared `AppSettings` (which is mapped field by field in
 * `:core:data` JsonStores and shared with Android). Stored as `<dataDir>/desktop.properties`; written synchronously
 * (a few bytes) on every change. A missing/corrupt file gives the defaults. `file == null` keeps them in memory (tests).
 */
class DesktopPrefs(private val file: File?) {

    data class Values(
        /** "Use mpv's built-in player controls": mpv's OSC and key bindings instead of the ftbtv overlay. */
        val useMpvControls: Boolean = false,
        /** Last volume (0..100), restored for the next video. */
        val volume: Int = 100,
    )

    private val _state = MutableStateFlow(load())
    val state: StateFlow<Values> = _state.asStateFlow()
    val current: Values get() = _state.value

    @Synchronized
    fun update(transform: (Values) -> Values) {
        val next = transform(_state.value)
        if (next == _state.value) return
        _state.value = next
        save(next)
    }

    fun setUseMpvControls(on: Boolean) = update { it.copy(useMpvControls = on) }
    fun setVolume(volume: Int) = update { it.copy(volume = volume.coerceIn(0, 100)) }

    private fun load(): Values {
        val text = file?.let { AtomicFiles.readTextOrNull(it) } ?: return Values()
        val p = runCatching { Properties().apply { load(StringReader(text)) } }.getOrNull() ?: return Values()
        val d = Values()
        return Values(
            useMpvControls = p.getProperty(USE_MPV_CONTROLS)?.toBooleanStrictOrNull() ?: d.useMpvControls,
            volume = p.getProperty(VOLUME)?.toIntOrNull()?.coerceIn(0, 100) ?: d.volume,
        )
    }

    private fun save(v: Values) {
        val f = file ?: return
        val text = buildString {
            append("# ftbtv desktop preferences\n")
            append("$USE_MPV_CONTROLS=${v.useMpvControls}\n")
            append("$VOLUME=${v.volume}\n")
        }
        runCatching { AtomicFiles.writeText(f, text) }
    }

    companion object {
        const val FILE_NAME = "desktop.properties"
        private const val USE_MPV_CONTROLS = "useMpvControls"
        private const val VOLUME = "volume"

        fun inMemory() = DesktopPrefs(null)
        fun inDir(dataDir: File) = DesktopPrefs(File(dataDir, FILE_NAME))
    }
}
