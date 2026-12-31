package app.ftbtv.core.player

import java.util.Locale

/** Human labels for tracks. Pure so it's unit-testable. */
object TrackLabels {

    private val CODECS = mapOf(
        "audio/true-hd" to "TrueHD",
        "audio/vnd.dts" to "DTS",
        "audio/vnd.dts.hd" to "DTS-HD",
        "audio/vnd.dts.uhd;profile=p2" to "DTS:X",
        "audio/eac3-joc" to "E-AC3 Atmos",
        "audio/eac3" to "E-AC3",
        "audio/ac3" to "AC3",
        "audio/ac4" to "AC4",
        "audio/mp4a-latm" to "AAC",
        "audio/opus" to "Opus",
        "audio/flac" to "FLAC",
        "audio/mpeg" to "MP3",
        "audio/vorbis" to "Vorbis",
        "audio/raw" to "PCM",
        "application/x-subrip" to "SRT",
        "text/x-ssa" to "ASS",
        "application/pgs" to "PGS",
        "application/vobsub" to "VobSub",
        "text/vtt" to "WebVTT",
        "application/ttml+xml" to "TTML",
        "application/x-media3-cues" to null, // Media3's internal re-encoded cues: codec comes from codecs field
        "video/avc" to "H.264",
        "video/hevc" to "HEVC",
        "video/av01" to "AV1",
        "video/x-vnd.on2.vp9" to "VP9",
        "video/dolby-vision" to "Dolby Vision",
    )

    fun codecName(mime: String?): String? = mime?.lowercase()?.let { m -> if (m in CODECS) CODECS[m] else m.substringAfter('/').uppercase() }

    fun channelLayout(channels: Int?): String? = when (channels) {
        null, 0, -1 -> null
        1 -> "Mono"
        2 -> "Stereo"
        3 -> "2.1"
        6 -> "5.1"
        7 -> "6.1"
        8 -> "7.1"
        else -> "${channels}ch"
    }

    fun languageName(code: String?): String? {
        if (code.isNullOrBlank() || code == "und") return null
        val name = Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())
        return name.takeIf { it.isNotBlank() && it != code }?.replaceFirstChar { it.titlecase(Locale.getDefault()) } ?: code
    }

    fun audioLabel(language: String?, label: String?, mime: String?, channels: Int?): String =
        listOfNotNull(languageName(language) ?: label ?: "Unknown", codecName(mime), channelLayout(channels))
            .distinct().joinToString(" · ")

    fun subtitleLabel(language: String?, label: String?, mime: String?, forced: Boolean): String =
        listOfNotNull(languageName(language) ?: label ?: "Unknown", codecName(mime), if (forced) "Forced" else null)
            .distinct().joinToString(" · ")
}
