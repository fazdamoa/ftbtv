package app.ftbtv.core.ui.components

/** Notices shown in Settings → About on every client. */
object About {
    /** Wording required by TMDB's terms of use. Don't change it. */
    const val TMDB_ATTRIBUTION = "This product uses the TMDB API but is not endorsed or certified by TMDB."

    const val LICENCE = "ftbtv is free software under the GNU General Public License, version 3."

    /** Splits the licence at blank lines and joins the hard-wrapped lines of each paragraph, so it fits any screen width. */
    fun paragraphs(licence: String): List<String> =
        licence.split(Regex("\\n\\s*\\n")).map { p -> p.lines().joinToString(" ") { it.trim() }.trim() }.filter { it.isNotEmpty() }

    /** What the Android app is built from. */
    const val ANDROID_LIBRARIES =
        "Includes Jellyfin's FFmpeg decoder for Media3 and FFmpeg (GPL-3.0), and AndroidX, Media3, Compose, Kotlin, " +
            "OkHttp, Retrofit, Coil and ZXing (Apache-2.0). Phones also use Google's Cast SDK."
}
