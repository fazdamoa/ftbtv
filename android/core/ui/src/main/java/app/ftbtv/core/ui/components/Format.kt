package app.ftbtv.core.ui.components

import app.ftbtv.core.model.Ratings
import java.time.Duration
import java.time.Instant
import java.util.Locale

/** Formatting helpers shared by both UIs. */
object Format {
    /** 3_723_000 → "1:02:03", 65_000 → "1:05". */
    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** 136 → "2h 16m", 45 → "45m". */
    /** "2026-12-25" → "25 Dec 2026" (null if missing/unparseable). */
    fun date(iso: String?): String? = iso?.let {
        runCatching {
            java.time.LocalDate.parse(it.take(10))
                .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.UK))
        }.getOrNull()
    }

    /** Coming soon badge: "Today", "Tomorrow", "Fri 2 Jan" (within a week: "Friday"). Null if unparseable. */
    fun airDay(iso: String?, today: java.time.LocalDate = java.time.LocalDate.now()): String? {
        val d = iso?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() } ?: return null
        val days = java.time.temporal.ChronoUnit.DAYS.between(today, d)
        return when {
            days == 0L -> "Today"
            days == 1L -> "Tomorrow"
            days in 2..6 -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEEE", java.util.Locale.UK))
            else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.UK))
        }
    }

    fun runtime(minutes: Int?): String? = minutes?.takeIf { it > 0 }?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" }

    /** Minutes left, e.g. "48m left". */
    fun remaining(positionMs: Long, durationMs: Long): String? {
        if (durationMs <= 0) return null
        val min = ((durationMs - positionMs).coerceAtLeast(0) / 60_000)
        return if (min >= 60) "${min / 60}h ${min % 60}m left" else "${min}m left"
    }

    /** 78_123_456_789 → "78.1 GB". */
    fun size(bytes: Long?): String? {
        if (bytes == null || bytes <= 0) return null
        val gb = bytes / 1_000_000_000.0
        return if (gb >= 1) String.format(Locale.US, "%.1f GB", gb) else String.format(Locale.US, "%d MB", bytes / 1_000_000)
    }

    fun rating(r: Double?): String? = r?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f", it) }

    /** 8.43 → "TMDB 8.4": seasons and episodes, named so it isn't taken for a Rotten Tomatoes score. */
    fun tmdbRating(r: Double?): String? = rating(r)?.let { "TMDB $it" }

    /** "S1 · E3" */
    fun episodeCode(season: Int?, episode: Int?): String? =
        if (season != null && episode != null) "S$season · E$episode" else null

    /** ISO timestamp → "today", "3 days ago", "2 months ago", "4 years ago"; null if unparseable. */
    fun relativeDate(iso: String?, now: Instant = Instant.now()): String? {
        val t = iso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
        val days = Duration.between(t, now).toDays()
        return when {
            days < 1 -> "today"
            days < 2 -> "yesterday"
            days < 30 -> "$days days ago"
            days < 365 -> (days / 30).let { if (it <= 1) "1 month ago" else "$it months ago" }
            else -> (days / 365).let { if (it == 1L) "1 year ago" else "$it years ago" }
        }
    }

    /** Review score 0..10 → "★ 9/10" or "★ 8.5/10". */
    fun reviewScore(r: Double?): String? = r?.takeIf { it > 0 }?.let {
        val n = if (it % 1.0 == 0.0) it.toInt().toString() else String.format(Locale.US, "%.1f", it)
        "★ $n/10"
    }

    /** "Rotten Tomatoes: 92% from 467 critics · 95% from 5,000+ viewers"; null when no count is known. */
    fun tomatoCounts(r: Ratings?): String? {
        fun part(percent: Int?, count: Int?, who: String) =
            if (percent != null && count != null && count > 0) "$percent% from ${String.format(Locale.US, "%,d", count)}$who" else null
        val parts = listOfNotNull(
            part(r?.tomatometer, r?.criticCount, if (r?.criticCount == 1) " critic" else " critics"),
            part(r?.audienceScore, r?.audienceCount, "+ viewers"),
        )
        return if (parts.isEmpty()) null else "Rotten Tomatoes: " + parts.joinToString("  ·  ")
    }

    /** 48_211 → "48.2k downloads". */
    fun downloads(n: Int): String = when {
        n >= 1_000_000 -> String.format(Locale.US, "%.1fM downloads", n / 1_000_000.0)
        n >= 1_000 -> String.format(Locale.US, "%.1fk downloads", n / 1_000.0)
        n == 1 -> "1 download"
        else -> "$n downloads"
    }

    /** First letter for an avatar placeholder. */
    fun initial(name: String): String = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
}
