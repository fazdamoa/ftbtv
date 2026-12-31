package app.ftbtv.desktop.mpv.binding

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import java.io.File

/**
 * The parts of libmpv's client API (`mpv/client.h`, API 2.x) that ftbtv uses, as a JNA interface mapping.
 * Strings are UTF-8 (set in [LibMpvLoader]); `char*` results that must be freed with [mpv_free] are returned as [Pointer].
 *
 * Thread-safety (client.h): every function may be called from any thread, except [mpv_wait_event] which only one
 * thread may call at a time, and [mpv_terminate_destroy] which must not race with other calls on the same handle.
 */
@Suppress("FunctionName", "ktlint:standard:function-naming")
interface LibMpv : Library {
    fun mpv_client_api_version(): NativeLong
    fun mpv_error_string(error: Int): String?
    fun mpv_free(data: Pointer?)

    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_wakeup(ctx: Pointer)

    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?

    /** [data] points at a value of [format] (int for FLAG, int64 for INT64, double for DOUBLE). */
    fun mpv_get_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_set_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int

    /** [args] is NULL-terminated by JNA. */
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: Array<String?>): Int
    fun mpv_command_string(ctx: Pointer, args: String): Int

    fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int
    fun mpv_request_log_messages(ctx: Pointer, minLevel: String): Int

    /** Returns a pointer to an `mpv_event` owned by mpv, valid until the next call on this handle. Never null. */
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer
}

/** Constants from client.h (checked against libmpv 2.6 / mpv 0.42). */
object MpvC {
    // mpv_format
    const val FORMAT_NONE = 0
    const val FORMAT_STRING = 1
    const val FORMAT_FLAG = 3
    const val FORMAT_INT64 = 4
    const val FORMAT_DOUBLE = 5
    const val FORMAT_NODE = 6

    // mpv_event_id
    const val EVENT_NONE = 0
    const val EVENT_SHUTDOWN = 1
    const val EVENT_LOG_MESSAGE = 2
    const val EVENT_GET_PROPERTY_REPLY = 3
    const val EVENT_SET_PROPERTY_REPLY = 4
    const val EVENT_COMMAND_REPLY = 5
    const val EVENT_START_FILE = 6
    const val EVENT_END_FILE = 7
    const val EVENT_FILE_LOADED = 8
    const val EVENT_VIDEO_RECONFIG = 17
    const val EVENT_AUDIO_RECONFIG = 18
    const val EVENT_SEEK = 20
    const val EVENT_PLAYBACK_RESTART = 21
    const val EVENT_PROPERTY_CHANGE = 22
    const val EVENT_QUEUE_OVERFLOW = 24

    // mpv_end_file_reason
    const val END_EOF = 0
    const val END_STOP = 2
    const val END_QUIT = 3
    const val END_ERROR = 4
    const val END_REDIRECT = 5

    // mpv_error
    const val ERROR_SUCCESS = 0
    const val ERROR_OPTION_NOT_FOUND = -5
    const val ERROR_PROPERTY_NOT_FOUND = -8
    const val ERROR_LOADING_FAILED = -13
    const val ERROR_NOTHING_TO_PLAY = -16
    const val ERROR_UNKNOWN_FORMAT = -17

    /** libmpv major API version we were written against (client.h MPV_CLIENT_API_VERSION >> 16). */
    const val API_MAJOR = 2
}

/**
 * Finds and loads libmpv:
 * 1. `-Dftbtv.mpvLib=<file>` (exact file, for tests/dev);
 * 2. `-Dftbtv.mpvDir=<dir>` (the Windows launcher sets `<installdir>\mpv`; see DesktopPaths.mpvDir) or the
 *    `FTBTV_MPV_DIR` environment variable: `libmpv-2.dll` / `mpv-2.dll` (Windows), `libmpv.so.2` / `libmpv.so` (Linux),
 *    `libmpv.2.dylib` (macOS);
 * 3. the system library path (`libmpv.so.2` on Linux). Never on Windows, where that would mean searching the PATH for a
 *    DLL somebody else may have put there.
 *
 * On Windows the directory is also put on `jna.library.path`, so the DLL's dependencies next to it resolve.
 */
object LibMpvLoader {
    private val options = mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")

    @Volatile private var loaded: LibMpv? = null
    @Volatile private var failure: Throwable? = null

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    private val isMac: Boolean = System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true)

    /** Candidate file names in [dir], most specific first. */
    fun candidateFiles(dir: File): List<File> {
        val names = when {
            isWindows -> listOf("libmpv-2.dll", "mpv-2.dll", "mpv-1.dll")
            isMac -> listOf("libmpv.2.dylib", "libmpv.dylib")
            else -> listOf("libmpv.so.2", "libmpv.so", "libmpv.so.1")
        }
        return names.map { File(dir, it) }
    }

    /** The directory libmpv is looked up in, or null (then only the system path is searched). */
    fun mpvDir(): File? =
        (System.getProperty("ftbtv.mpvDir")?.takeIf { it.isNotBlank() } ?: System.getenv("FTBTV_MPV_DIR")?.takeIf { it.isNotBlank() })
            ?.let(::File)

    /** True if libmpv can be loaded (cached). */
    fun isAvailable(): Boolean = runCatching { load() }.isSuccess

    @Synchronized
    fun load(): LibMpv {
        loaded?.let { return it }
        failure?.let { throw IllegalStateException("libmpv isn't available: ${it.message}", it) }
        val errors = mutableListOf<String>()
        val explicit = System.getProperty("ftbtv.mpvLib")?.takeIf { it.isNotBlank() }?.let(::File)
        val files = listOfNotNull(explicit) + (mpvDir()?.let(::candidateFiles) ?: emptyList())
        for (file in files.filter { it.isFile }) {
            file.parentFile?.let { addSearchPath(it) }
            try {
                return checked(Native.load(file.absolutePath, LibMpv::class.java, options)).also { loaded = it }
            } catch (e: Throwable) {
                errors += "${file.path}: ${e.message}"
            }
        }
        val systemNames = when {
            isWindows -> emptyList()
            isMac -> listOf("mpv")
            else -> listOf("libmpv.so.2", "mpv")
        }
        for (name in systemNames) {
            try {
                return checked(Native.load(name, LibMpv::class.java, options)).also { loaded = it }
            } catch (e: Throwable) {
                errors += "$name: ${e.message}"
            }
        }
        val e = UnsatisfiedLinkError("libmpv not found (mpvDir=${mpvDir()}). Tried: " + errors.joinToString("; "))
        failure = e
        throw e
    }

    private fun checked(lib: LibMpv): LibMpv {
        val major = (lib.mpv_client_api_version().toLong() shr 16).toInt()
        // API 1.x (mpv 0.34, e.g. Ubuntu 22.04's libmpv1) only for Linux dev smoke runs: the calls we use are the same.
        val allowed = major == MpvC.API_MAJOR || (major == 1 && System.getProperty("ftbtv.mpvAllowApi1") == "true")
        require(allowed) { "libmpv client API $major.x, need ${MpvC.API_MAJOR}.x" }
        return lib
    }

    private fun addSearchPath(dir: File) {
        val key = "jna.library.path"
        val current = System.getProperty(key).orEmpty()
        if (current.split(File.pathSeparatorChar).none { it == dir.absolutePath }) {
            System.setProperty(key, listOf(current, dir.absolutePath).filter { it.isNotEmpty() }.joinToString(File.pathSeparator))
        }
        if (isWindows) {
            // Let LoadLibrary find the DLL's own dependencies in the same folder (shinchiro builds are mostly static,
            // but other builds ship e.g. vulkan-1.dll / libEGL.dll next to it).
            runCatching { Kernel32Dirs.setDllDirectory(dir.absolutePath) }
        }
    }
}

/** SetDllDirectoryW (Windows only), loaded lazily so Linux never touches kernel32. */
private object Kernel32Dirs {
    private interface K32 : com.sun.jna.win32.StdCallLibrary {
        fun SetDllDirectoryW(path: com.sun.jna.WString): Boolean
    }

    private val k32: K32 by lazy { Native.load("kernel32", K32::class.java) }

    fun setDllDirectory(path: String) {
        k32.SetDllDirectoryW(com.sun.jna.WString(path))
    }
}
