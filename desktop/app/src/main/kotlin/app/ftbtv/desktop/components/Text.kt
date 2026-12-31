package app.ftbtv.desktop.components

/** 136 → "2h 16m", 60 → "1h", 45 → "45m" (null when unknown). */
fun runtimeLabel(minutes: Int?): String? = minutes?.takeIf { it > 0 }?.let {
    when {
        it < 60 -> "${it}m"
        it % 60 == 0 -> "${it / 60}h"
        else -> "${it / 60}h ${it % 60}m"
    }
}
