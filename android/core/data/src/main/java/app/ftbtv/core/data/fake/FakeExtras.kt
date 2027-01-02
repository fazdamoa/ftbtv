package app.ftbtv.core.data.fake

import app.ftbtv.core.model.AudienceState
import app.ftbtv.core.model.Ratings
import app.ftbtv.core.model.Review
import app.ftbtv.core.model.SubtitleResult
import app.ftbtv.core.model.TomatometerState
import java.util.Base64
import java.util.Locale

/*
 * Demo data for ratings (MDBList-style), TMDB user reviews and OpenSubtitles results. Scores are close to the real
 * published ones; review texts are written for the demo.
 */
internal object FakeExtras {

    private fun r(rt: Int?, aud: Int?, imdb: Double?, mc: Int?, tmdb: Double?) = Ratings(
        tomatometer = rt,
        tomatometerState = rt?.let { if (it >= 60) TomatometerState.Fresh else TomatometerState.Rotten },
        criticCount = rt?.let { 467 },
        audienceCount = aud?.let { 5_000 },
        audienceScore = aud,
        audienceState = aud?.let { if (it >= 60) AudienceState.Upright else AudienceState.Spilled },
        imdb = imdb, metacritic = mc, tmdb = tmdb,
    )

    /** Titles missing here have no ratings (`ratings: null`), so the UI falls back to the TMDB score. */
    val ratings: Map<String, Ratings> = mapOf(
        "m603" to r(83, 85, 8.7, 73, 8.2),
        "m27205" to r(87, 91, 8.8, 74, 8.4),
        "m157336" to r(73, 86, 8.7, 74, 8.4),
        "m693134" to r(92, 95, 8.5, 79, 8.1),
        "m872585" to r(93, 91, 8.3, 90, 8.1),
        "m155" to r(94, 94, 9.0, 84, 8.5),
        "m550" to r(79, 96, 8.8, 67, 8.4),
        "m278" to r(89, 98, 9.3, 82, 8.7),
        "m680" to r(92, 96, 8.9, 95, 8.5),
        "m129" to r(96, 96, 8.6, 96, 8.5),
        "m238" to r(97, 98, 9.2, 100, 8.7),
        "m335984" to r(88, 81, 8.0, 81, 7.6),
        "m545611" to r(94, 86, 7.8, 81, 7.8),
        "m496243" to r(99, 90, 8.5, 96, 8.5),
        "m414906" to r(85, 87, 7.8, 72, 7.7),
        "m299534" to r(94, 90, 8.4, 78, 8.2),
        "m10020" to r(95, 92, 8.0, 95, 7.7),
        "m526896" to r(15, 71, 5.2, 35, 6.3),
        "s1399" to r(89, 85, 9.2, null, 8.5),
        "s1396" to r(96, 97, 9.5, 87, 8.9),
        "s66732" to r(91, 89, 8.7, 76, 8.6),
        "s95396" to r(97, 88, 8.7, 83, 8.4),
        "s100088" to r(96, 61, 8.7, 84, 8.6),
        "s94997" to r(88, 70, 8.3, 69, 8.4),
        "s82856" to r(90, 83, 8.6, 70, 8.5),
        "s94605" to r(100, 96, 9.0, null, 8.7),
        "s136315" to r(98, 84, 8.5, 92, 8.2),
        "s126308" to r(99, 90, 8.6, 85, 8.5),
        "s76331" to r(95, 89, 8.8, 89, 8.3),
        "s60059" to r(98, 95, 9.0, 85, 8.7),
        // s76479 (The Boys) intentionally has none: demo of the TMDB-only fallback.
    )


    /** Titles in a picks row (chosen by an agent), with the reason. */
    val pickReasons: Map<String, String> = mapOf(
        "m603" to "Mind-bending science fiction with great action, for anyone who enjoyed Inception.",
        "m693134" to "Epic science fiction on a huge scale, a natural next step after Interstellar and Blade Runner 2049.",
    )

    val reviews: Map<String, List<Review>> = mapOf(
        "m603" to listOf(
            Review("Brent Holloway", null, 9.0,
                "Twenty-five years on, The Matrix still feels like it was beamed in from slightly ahead of its time. The bullet-time " +
                    "set pieces get the attention, but what holds up best is how patiently the first act builds its paranoia: the " +
                    "ringing phones, the bug in the navel, the white rabbit tattoo. By the time Morpheus offers the pills you are as " +
                    "desperate for an answer as Neo is.\n\nKeanu Reeves is perfectly cast as a man who is never quite sure what is " +
                    "happening to him, and Hugo Weaving's Agent Smith is one of the great screen villains: bored, contemptuous and " +
                    "genuinely unnerving. The philosophy is borrowed from everywhere, but it is borrowed with confidence and the film " +
                    "never stops to lecture. A landmark that earns the reputation.",
                "https://www.themoviedb.org/movie/603/reviews", "2024-09-14T18:22:00Z"),
            Review("tmdb_cinephile", null, 8.0,
                "Rewatched on a big OLED and the green tint is still gorgeous. The lobby shootout is pure choreography. Knocked a " +
                    "point off because the last twenty minutes lean a bit hard on the chosen-one stuff, but the first hour is close " +
                    "to perfect science fiction.",
                null, "2023-11-02T09:10:00Z"),
            Review("oldschool_wes", null, 10.0,
                "Every action film after 1999 owes this one a royalty cheque. Wire-fu, slow motion, leather coats, the whole " +
                    "aesthetic. It is also a lot funnier than people remember; Joe Pantoliano is having the time of his life.",
                null, "2021-06-28T20:45:00Z"),
            Review("Per Lindqvist", null, null,
                "I saw this in the cinema when it came out and walked out convinced I had seen the future of the medium. Some of " +
                    "the effects have dated, but the ideas and the editing have not. Essential viewing.",
                null, "2019-03-31T12:00:00Z"),
        ),
        "m693134" to listOf(
            Review("Marta Quintero", null, 9.0,
                "Denis Villeneuve delivers the rare sequel that is bigger and better in every department. The " +
                    "photography makes Arrakis feel both alien and tactile, and the Harkonnen arena sequence, shot in infrared " +
                    "black and white, is one of the most striking things I've seen in a cinema in years.\n\nTimothée Chalamet " +
                    "finally gets to show Paul's slide from reluctant refugee to something much darker, and Zendaya's Chani becomes " +
                    "the film's conscience. Hans Zimmer's score rattles the seats without ever drowning the story. If the first " +
                    "part was a prologue, this is the payoff.",
                "https://www.themoviedb.org/movie/693134/reviews", "2024-03-03T21:15:00Z"),
            Review("reeltalk_dan", null, 7.0,
                "Visually it is quite magnificent, and the sound design is worth the ticket alone. It is long, though, and the " +
                    "middle hour drifts between rallies and sandworm rides. Austin Butler is a terrifically odd presence and steals " +
                    "every scene he is in.",
                null, "2024-03-10T08:30:00Z"),
            Review("sandwalker", null, 9.0,
                "Exceptional. The worm riding scene alone justifies seeing it on the biggest screen you can find. Rebecca Ferguson " +
                    "and Javier Bardem are both excellent, and the ending lands with real menace.",
                null, "2024-04-01T17:05:00Z"),
            Review("Ola Nyberg", null, 8.5,
                "A dense, patient epic that trusts its audience. Not everyone will love the deliberate pace, but it is rare to see " +
                    "a blockbuster this committed to its themes about faith, power and the danger of messiahs.",
                null, "2024-05-19T13:40:00Z"),
        ),
        "s1399" to listOf(
            Review("Lucy Barnes", null, 9.0,
                "The first four seasons are as good as television drama gets: sprawling, cruel, funny and unpredictable. The " +
                    "Red Wedding still makes me feel sick. It loses its footing once it outruns the books, but the highs are so high " +
                    "that it remains essential.",
                null, "2022-08-20T10:00:00Z"),
            Review("northern_lights", null, 7.0,
                "Incredible production values and a cast that never puts a foot wrong. The final season is rushed beyond belief, " +
                    "though, and it is hard to recommend the whole run without a warning label.",
                null, "2020-01-11T15:30:00Z"),
            Review("Jacob", null, 10.0,
                "Peter Dinklage, Charles Dance, Lena Headey. The table scenes between these three are better than most films.",
                null, "2019-07-02T19:00:00Z"),
        ),
        "m526896" to listOf(
            Review("Kevin", null, 4.0,
                "Matt Smith is clearly having fun and the bat-sonar visuals are neat, but everything else feels assembled from " +
                    "spare parts of other superhero films. The final fight is a murky blur.",
                null, "2022-04-09T22:10:00Z"),
            Review("Sardaukar", null, 5.0,
                "Not as bad as the internet says. Not good, either. Ninety minutes of reasonably watchable nonsense.",
                null, "2022-06-15T11:45:00Z"),
        ),
    )

    // ---------------------------------------------------------------- subtitles

    data class FakeSub(val language: String, val name: String, val release: String?, val hi: Boolean, val forced: Boolean, val downloads: Int)

    /** Search results for [language], best first. The first English one is a hash match when [hashMatch]. */
    fun subtitleResults(itemId: String, releaseBase: String, language: String, hashMatch: Boolean): List<SubtitleResult> {
        val lang = language.lowercase(Locale.ROOT)
        val name = languageName(lang)
        val subs = when (lang) {
            "en" -> listOf(
                FakeSub("en", name, "$releaseBase.1080p.WEB-DL.DDP5.1.H.264", false, false, 48_211),
                FakeSub("en", name, "$releaseBase.1080p.BluRay.x264", false, false, 21_907),
                FakeSub("en", name, "$releaseBase.2160p.UHD.BluRay.x265", true, false, 9_412),
                FakeSub("en", name, "$releaseBase.720p.WEB-DL.AAC2.0.H.264", false, true, 3_088),
                FakeSub("en", name, null, false, false, 1_190),
            )
            "es" -> listOf(
                FakeSub("es", name, "$releaseBase.1080p.WEB-DL.DDP5.1.H.264", false, false, 12_330),
                FakeSub("es", name, "$releaseBase.1080p.BluRay.x264", false, false, 6_041),
            )
            "fr", "de", "it", "pt", "nl" -> listOf(
                FakeSub(lang, name, "$releaseBase.1080p.BluRay.x264", false, false, 7_802),
                FakeSub(lang, name, null, true, false, 954),
            )
            else -> emptyList()
        }
        return subs.mapIndexed { i, s ->
            val hash = hashMatch && i == 0
            SubtitleResult(
                subtitleId = "os_${abs(itemId.hashCode()) % 100_000}_${lang}_$i",
                language = s.language,
                label = listOfNotNull(s.name, if (hash) "hash match" else null, if (s.hi) "SDH" else null, if (s.forced) "Forced" else null)
                    .joinToString(" · "),
                release = s.release,
                hashMatch = hash,
                hearingImpaired = s.hi,
                forced = s.forced,
                downloads = s.downloads,
                uploadedAt = "2024-0${1 + i % 9}-1${i}T10:00:00Z",
            )
        }
    }

    private fun abs(x: Int) = if (x < 0) -x else x

    fun languageName(code: String): String =
        Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() && it != code } ?: code

    /** A demo SubRip file covering [durationMs], as a `data:` URI the player loads like a `/sub/{token}` URL. */
    fun srtDataUri(language: String, title: String, durationMs: Long): String {
        val lines = DEMO_LINES[language] ?: DEMO_LINES.getValue("en")
        val sb = StringBuilder()
        var t = 2_000L
        var n = 1
        while (t < durationMs) {
            val text = if (n == 1) "[$title · ${languageName(language)} subtitles from OpenSubtitles]" else lines[(n - 2) % lines.size]
            sb.append(n).append('\n').append(stamp(t)).append(" --> ").append(stamp(t + 3_500)).append('\n').append(text).append("\n\n")
            t += 6_000
            n++
        }
        return "data:application/x-subrip;base64," + Base64.getEncoder().encodeToString(sb.toString().toByteArray(Charsets.UTF_8))
    }

    private fun stamp(ms: Long) = String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

    private val DEMO_LINES = mapOf(
        "en" to listOf(
            "We don't have much time.", "Where are we going?", "Somewhere they can't follow us.",
            "You've been here before, haven't you?", "Once. A long time ago.", "Then you know what's waiting for us.",
            "Stay close and keep your head down.", "I didn't come all this way to turn back now.",
        ),
        "es" to listOf("No tenemos mucho tiempo.", "¿Adónde vamos?", "A algún sitio donde no puedan seguirnos.", "Quédate cerca."),
        "fr" to listOf("Nous n'avons pas beaucoup de temps.", "Où allons-nous ?", "Quelque part où ils ne pourront pas nous suivre.", "Reste près de moi."),
        "de" to listOf("Wir haben nicht viel Zeit.", "Wohin gehen wir?", "Irgendwohin, wo sie uns nicht folgen können.", "Bleib dicht bei mir."),
    )
}
