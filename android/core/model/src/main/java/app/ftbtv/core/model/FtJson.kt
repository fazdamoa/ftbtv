package app.ftbtv.core.model

import kotlinx.serialization.json.Json

/** The one Json instance for the API: unknown keys ignored, unknown enum values coerced to their default. */
val FtJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    encodeDefaults = true
    isLenient = false
}

/** Helpers for the public item ids (`m603`, `s1399`, `s1399:1`, `s1399:1:3`). */
object ItemIds {
    fun movie(tmdb: Int) = "m$tmdb"
    fun show(tmdb: Int) = "s$tmdb"
    fun season(showId: String, season: Int) = "$showId:$season"
    fun episode(showId: String, season: Int, episode: Int) = "$showId:$season:$episode"

    fun kindOf(id: String): ItemKind = when {
        id.startsWith("m") -> ItemKind.Movie
        id.startsWith("s") && id.count { it == ':' } == 2 -> ItemKind.Episode
        id.startsWith("s") && id.count { it == ':' } == 0 -> ItemKind.Show
        else -> ItemKind.Unknown
    }

    /** `s1399:1:3` -> `s1399`; returns the id itself for shows; null for movies. */
    fun showIdOf(id: String): String? = if (id.startsWith("s")) id.substringBefore(':') else null

    /** `s1399:1:3` -> (1, 3) */
    fun seasonEpisodeOf(id: String): Pair<Int, Int>? {
        val parts = id.split(':')
        if (parts.size != 3) return null
        return (parts[1].toIntOrNull() ?: return null) to (parts[2].toIntOrNull() ?: return null)
    }
}
