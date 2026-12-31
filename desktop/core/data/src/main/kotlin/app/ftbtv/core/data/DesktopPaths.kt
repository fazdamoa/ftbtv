package app.ftbtv.core.data

import java.io.File

/**
 * Where the desktop app keeps things. The Windows launcher passes `-Dftbtv.home=<installdir>` and
 * `-Dftbtv.mpvDir=<installdir>\mpv`; dev runs (`./gradlew :app:run`, tests) fall back to per-user dev folders so
 * they never touch a real install's data.
 *
 * | What | Windows | elsewhere (dev) | override |
 * |---|---|---|---|
 * | [dataDir] tokens, settings, track choices | `%APPDATA%\ftbtv-app` | `~/.config/ftbtv-app-dev` | `-Dftbtv.dataDir` |
 * | [cacheDir] update downloads, image cache | `%LOCALAPPDATA%\ftbtv-app\cache` | `~/.cache/ftbtv-app-dev` | `-Dftbtv.cacheDir` |
 * | [home] install dir | `-Dftbtv.home` | null | |
 * | [mpvDir] libmpv (`libmpv-2.dll`) | `-Dftbtv.mpvDir`, else `<home>\mpv` | `~/.cache/ftbtv-desktop/mpv` | `-Dftbtv.mpvDir` |
 */
object DesktopPaths {
    /** Folder name in %APPDATA% and %LOCALAPPDATA%; the same as APP_ID in packaging/installer/ftbtv.nsi. */
    const val APP_DIR_NAME = "ftbtv-app"

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    private val userHome: File get() = File(System.getProperty("user.home"))

    private fun prop(name: String): File? = System.getProperty(name)?.takeIf { it.isNotBlank() }?.let(::File)

    /** The install directory (set by the Windows launcher); null in dev runs. */
    val home: File? get() = prop("ftbtv.home")

    val dataDir: File
        get() = prop("ftbtv.dataDir") ?: if (isWindows) {
            File(System.getenv("APPDATA")?.takeIf { it.isNotBlank() } ?: File(userHome, "AppData/Roaming").path, APP_DIR_NAME)
        } else {
            File(userHome, ".config/$APP_DIR_NAME-dev")
        }

    val cacheDir: File
        get() = prop("ftbtv.cacheDir") ?: if (isWindows) {
            File(File(System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: File(userHome, "AppData/Local").path, APP_DIR_NAME), "cache")
        } else {
            File(userHome, ".cache/$APP_DIR_NAME-dev")
        }

    /** Folder holding libmpv. */
    val mpvDir: File
        get() = prop("ftbtv.mpvDir") ?: home?.let { File(it, "mpv") } ?: File(userHome, ".cache/ftbtv-desktop/mpv")

    /** Shown as the session name on the server: `COMPUTERNAME (Windows)`. */
    fun deviceName(): String {
        val host = System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() }
            ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: "PC"
        return "$host (Windows)"
    }
}
