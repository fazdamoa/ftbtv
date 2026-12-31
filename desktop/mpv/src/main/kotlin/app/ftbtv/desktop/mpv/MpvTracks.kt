package app.ftbtv.desktop.mpv

import app.ftbtv.core.player.AutoSubtitles
import app.ftbtv.core.player.ExternalSubtitle
import app.ftbtv.core.player.TrackInfo
import app.ftbtv.core.player.TrackLabels
import app.ftbtv.core.player.TrackLists
import app.ftbtv.core.player.TrackType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** One entry of mpv's `track-list` property (only the fields we use). */
data class MpvTrack(
    val id: Long,
    /** "video" | "audio" | "sub" */
    val type: String,
    val title: String? = null,
    val lang: String? = null,
    /** ffmpeg codec name: "hevc", "truehd", "subrip", "hdmv_pgs_subtitle" ... */
    val codec: String? = null,
    /** e.g. "DTS-HD MA", "Dolby Digital Plus + Dolby Atmos" */
    val codecProfile: String? = null,
    val channels: Int? = null,
    val height: Int? = null,
    val forced: Boolean = false,
    val default: Boolean = false,
    val selected: Boolean = false,
    val external: Boolean = false,
    val externalFilename: String? = null,
    /** Cover art / attached picture "video" tracks. */
    val image: Boolean = false,
)

/** `track-list` JSON → [MpvTrack]s → the engine's [TrackLists]. Pure (unit-tested). */
object MpvTracks {
    private val json = Json { ignoreUnknownKeys = true }

    /** mpv returns the node as JSON from mpv_get_property_string / MPV_FORMAT_STRING observation. */
    fun parse(trackListJson: String?): List<MpvTrack> {
        if (trackListJson.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(trackListJson) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }
            fun bool(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull ?: false
            fun int(k: String) = (o[k] as? JsonPrimitive)?.intOrNull
            val id = (o["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val type = str("type") ?: return@mapNotNull null
            MpvTrack(
                id = id,
                type = type,
                title = str("title"),
                lang = str("lang"),
                codec = str("codec"),
                codecProfile = str("codec-profile"),
                channels = int("demux-channel-count") ?: int("audio-channels"),
                height = int("demux-h"),
                forced = bool("forced"),
                default = bool("default"),
                selected = bool("selected"),
                external = bool("external"),
                externalFilename = str("external-filename"),
                image = bool("image") || bool("albumart"),
            )
        }
    }

    /** Engine track id: "a:<mpv id>", "s:<mpv id>", "v:<mpv id>" (mpv ids are stable for the loaded file). */
    fun trackId(t: MpvTrack): String = "${t.type.first()}:${t.id}"

    /** "s:3" → (sid, 3); null for malformed ids or a type mismatch. */
    fun parseId(trackId: String, expectedType: Char): Long? {
        if (trackId.length < 3 || trackId[0] != expectedType || trackId[1] != ':') return null
        return trackId.substring(2).toLongOrNull()
    }

    fun toTrackLists(tracks: List<MpvTrack>, external: List<ExternalSubtitle>): TrackLists {
        val audio = mutableListOf<TrackInfo>()
        val subs = mutableListOf<TrackInfo>()
        val video = mutableListOf<TrackInfo>()
        for (t in tracks) {
            val lang = AutoSubtitles.iso1(t.lang) ?: t.lang?.takeIf { it != "und" }
            when (t.type) {
                "audio" -> {
                    val mime = mimeOf(t)
                    audio += TrackInfo(
                        id = trackId(t), type = TrackType.Audio,
                        label = TrackLabels.audioLabel(lang, t.title, mime, t.channels),
                        language = lang, codec = TrackLabels.codecName(mime), channels = t.channels?.takeIf { it > 0 },
                        forced = t.forced, selected = t.selected,
                    )
                }
                "sub" -> {
                    val mime = mimeOf(t)
                    val ext = if (t.external) external.firstOrNull { it.url == t.externalFilename } else null
                    subs += TrackInfo(
                        id = trackId(t), type = TrackType.Text,
                        label = ext?.label?.takeIf { it.isNotBlank() } ?: TrackLabels.subtitleLabel(lang, t.title, mime, t.forced),
                        language = lang ?: ext?.language, codec = TrackLabels.codecName(mime),
                        forced = t.forced, selected = t.selected, externalId = ext?.id,
                    )
                }
                "video" -> if (!t.image) {
                    val mime = mimeOf(t)
                    video += TrackInfo(
                        id = trackId(t), type = TrackType.Video,
                        label = listOfNotNull(t.height?.takeIf { it > 0 }?.let { "${it}p" }, TrackLabels.codecName(mime)).joinToString(" · "),
                        language = null, codec = TrackLabels.codecName(mime), selected = t.selected,
                    )
                }
            }
        }
        return TrackLists(audio, subs, video)
    }

    /** ffmpeg codec name (+ profile) → the MIME vocabulary [TrackLabels] knows, so labels match Android's. */
    fun mimeOf(t: MpvTrack): String? {
        val codec = t.codec?.lowercase() ?: return null
        val profile = t.codecProfile.orEmpty()
        return when {
            codec == "aac" || codec == "aac_latm" -> "audio/mp4a-latm"
            codec == "ac3" -> "audio/ac3"
            codec == "eac3" -> if (profile.contains("Atmos", ignoreCase = true)) "audio/eac3-joc" else "audio/eac3"
            codec == "truehd" || codec == "mlp" -> "audio/true-hd"
            codec == "dts" -> when {
                profile.contains("DTS:X", ignoreCase = true) -> "audio/vnd.dts.uhd;profile=p2"
                profile.contains("DTS-HD", ignoreCase = true) -> "audio/vnd.dts.hd"
                else -> "audio/vnd.dts"
            }
            codec == "flac" -> "audio/flac"
            codec == "opus" -> "audio/opus"
            codec == "mp3" -> "audio/mpeg"
            codec == "vorbis" -> "audio/vorbis"
            codec == "ac4" -> "audio/ac4"
            codec.startsWith("pcm_") -> "audio/raw"
            codec == "subrip" || codec == "srt" -> "application/x-subrip"
            codec == "ass" || codec == "ssa" -> "text/x-ssa"
            codec == "hdmv_pgs_subtitle" -> "application/pgs"
            codec == "dvd_subtitle" -> "application/vobsub"
            codec == "webvtt" -> "text/vtt"
            codec == "mov_text" -> "text/tx3g"
            codec == "h264" -> "video/avc"
            codec == "hevc" -> "video/hevc"
            codec == "av1" -> "video/av01"
            codec == "vp9" -> "video/x-vnd.on2.vp9"
            codec == "mpeg2video" -> "video/mpeg2"
            else -> "${if (t.type == "sub") "text" else t.type}/$codec"
        }
    }
}
