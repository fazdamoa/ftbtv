package app.ftbtv.desktop.mpv.binding

import com.sun.jna.Library
import com.sun.jna.Native

/**
 * libmpv refuses to start (`mpv_create` returns NULL, "Non-C locale detected") unless the C runtime's LC_NUMERIC is
 * "C", and the JVM sets the process locale from the environment (e.g. en_GB.UTF-8). Set LC_NUMERIC back to "C" before
 * mpv_create; Java's own number formatting doesn't use the C locale, so nothing else changes.
 *
 * Windows: best effort on the CRTs mpv builds link against (ucrtbase, msvcrt); there the JVM normally leaves the
 * CRT locale at "C" anyway.
 */
internal object CLocale {
    private interface CRuntime : Library {
        fun setlocale(category: Int, locale: String?): String?
    }

    @Volatile private var done = false

    @Synchronized
    fun ensureNumericC() {
        if (done) return
        done = true
        val os = System.getProperty("os.name").orEmpty()
        val targets: List<Pair<String, Int>> = when {
            os.startsWith("Windows", ignoreCase = true) -> listOf("ucrtbase" to 4, "msvcrt" to 4) // MS CRT: LC_NUMERIC = 4
            os.startsWith("Mac", ignoreCase = true) -> listOf("c" to 4)
            else -> listOf("c" to 1) // glibc/musl: LC_NUMERIC = 1
        }
        for ((lib, category) in targets) {
            runCatching { Native.load(lib, CRuntime::class.java).setlocale(category, "C") }
        }
    }
}
