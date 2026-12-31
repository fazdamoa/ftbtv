package app.ftbtv.core.ui.components

import java.util.Locale
import kotlin.math.abs

/** Labels for the subtitle sync control (delay in ms; positive = subtitles later). */
object SubtitleSync {
    /** Steps offered in both players. */
    val STEPS_MS = listOf(-1_000L, -100L, 100L, 1_000L)

    fun value(delayMs: Long): String =
        if (delayMs == 0L) "0.0 s" else String.format(Locale.US, "%s%.1f s", if (delayMs > 0) "+" else "−", abs(delayMs) / 1000.0)

    fun summary(delayMs: Long): String = when {
        delayMs == 0L -> "In sync with the video"
        delayMs > 0 -> "${value(delayMs)} · subtitles later"
        else -> "${value(delayMs)} · subtitles earlier"
    }

    fun stepLabel(stepMs: Long): String = String.format(Locale.US, "%s%s", if (stepMs > 0) "+" else "−", if (abs(stepMs) >= 1000) "${abs(stepMs) / 1000} s" else "${abs(stepMs) / 1000.0}".trimEnd('0') + " s")
}
