package app.ftbtv.core.player

import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.Quality

/** A decoder as reported by MediaCodecList (only the facts the profile needs). */
data class DecoderInfo(
    val mime: String,
    val hardware: Boolean,
    /** Raw MediaCodecInfo.CodecProfileLevel.profile values supported for [mime]. */
    val profiles: Set<Int> = emptySet(),
)

enum class DisplayHdr { Hdr10, Hdr10Plus, Hlg, DolbyVision }

/** Everything [DeviceProfileMapper] needs, gathered by [DeviceProfileDetector]. Pure data so the mapping is unit-testable. */
data class DeviceCapabilities(
    val model: String,
    val formFactor: FormFactor,
    /** Physical display modes (width, height), any orientation. */
    val displayModes: List<Pair<Int, Int>>,
    val displayHdr: Set<DisplayHdr>,
    val decoders: List<DecoderInfo>,
    /** Codec names (contract vocabulary) the audio output accepts as passthrough (encoded) audio. */
    val audioPassthrough: Set<String>,
    /** Codec names the bundled FFmpeg extension can decode (empty if the native lib isn't loaded). */
    val ffmpegAudio: Set<String>,
)

/** Maps [DeviceCapabilities] to the contract's [DeviceProfile]. */
object DeviceProfileMapper {

    const val MIME_DOLBY_VISION = "video/dolby-vision"

    /** MediaCodec mime → contract video codec name. */
    val VIDEO_MIMES = mapOf(
        "video/avc" to "h264",
        "video/hevc" to "hevc",
        "video/av01" to "av1",
        "video/x-vnd.on2.vp9" to "vp9",
        "video/mpeg2" to "mpeg2",
    )

    /** MediaCodec mime → contract audio codec name. */
    val AUDIO_MIMES = mapOf(
        "audio/mp4a-latm" to "aac",
        "audio/ac3" to "ac3",
        "audio/eac3" to "eac3",
        "audio/vnd.dts" to "dts",
        "audio/vnd.dts.hd" to "dtshd",
        "audio/true-hd" to "truehd",
        "audio/flac" to "flac",
        "audio/opus" to "opus",
        "audio/mpeg" to "mp3",
    )

    /** Always decodable in software on every Android ≥ 8 (platform codecs). */
    private val PLATFORM_AUDIO = setOf("aac", "mp3", "opus", "flac")
    private val ALL_AUDIO_ORDER = listOf("aac", "ac3", "eac3", "dts", "dtshd", "truehd", "flac", "opus", "mp3")
    private val VIDEO_ORDER = listOf("h264", "hevc", "av1", "vp9", "mpeg2")

    // MediaCodecInfo.CodecProfileLevel constants (inlined so this stays pure JVM).
    private const val HEVC_MAIN10 = 0x2
    private const val HEVC_MAIN10_HDR10 = 0x1000
    private const val HEVC_MAIN10_HDR10_PLUS = 0x2000
    private const val VP9_PROFILE2_HDR = 0x1000
    private const val AV1_MAIN10_HDR10 = 0x1000

    val CONTAINERS = listOf("mkv", "mp4", "webm", "ts")

    fun map(caps: DeviceCapabilities, quality: Quality?): DeviceProfile {
        val hw = caps.decoders.filter { it.hardware }
        val video = hw.mapNotNull { VIDEO_MIMES[it.mime] }.toSet()
            .ifEmpty { setOf("h264") } // every Android TV/phone decodes AVC in hardware; guard odd reports
        val (w, h) = maxResolution(caps.displayModes)

        val tenBit = hw.any {
            (it.mime == "video/hevc" && it.profiles.any { p -> p == HEVC_MAIN10 || p == HEVC_MAIN10_HDR10 || p == HEVC_MAIN10_HDR10_PLUS }) ||
                (it.mime == "video/x-vnd.on2.vp9" && VP9_PROFILE2_HDR in it.profiles) ||
                (it.mime == "video/av01" && AV1_MAIN10_HDR10 in it.profiles)
        }
        val dvProfiles = caps.decoders.filter { it.mime == MIME_DOLBY_VISION }
            .flatMap { d -> d.profiles.mapNotNull(::dolbyVisionProfileNumber) }.toSortedSet().toList()

        val hdr = buildList {
            if (DisplayHdr.Hdr10 in caps.displayHdr && tenBit) add("hdr10")
            if (DisplayHdr.Hdr10Plus in caps.displayHdr && tenBit) add("hdr10plus")
            if (DisplayHdr.Hlg in caps.displayHdr && tenBit) add("hlg")
            if (DisplayHdr.DolbyVision in caps.displayHdr && dvProfiles.isNotEmpty()) add("dv")
        }

        val platformAudio = caps.decoders.mapNotNull { AUDIO_MIMES[it.mime] }.toSet()
        val audioDecode = PLATFORM_AUDIO + platformAudio + caps.ffmpegAudio

        return DeviceProfile(
            model = caps.model,
            formFactor = caps.formFactor,
            maxWidth = w,
            maxHeight = h,
            videoCodecs = VIDEO_ORDER.filter { it in video },
            hdr = hdr,
            dolbyVisionProfiles = dvProfiles,
            audioDecode = ALL_AUDIO_ORDER.filter { it in audioDecode },
            audioPassthrough = ALL_AUDIO_ORDER.filter { it in caps.audioPassthrough },
            containers = CONTAINERS,
            quality = quality ?: defaultQuality(caps.formFactor),
        )
    }

    fun defaultQuality(formFactor: FormFactor): Quality = if (formFactor == FormFactor.Tv) Quality.Best else Quality.Balanced

    /** Largest mode by area, normalised to landscape. Falls back to 1920x1080. */
    fun maxResolution(modes: List<Pair<Int, Int>>): Pair<Int, Int> {
        val best = modes.filter { it.first > 0 && it.second > 0 }.maxByOrNull { it.first.toLong() * it.second } ?: return 1920 to 1080
        return maxOf(best.first, best.second) to minOf(best.first, best.second)
    }

    /**
     * MediaCodecInfo.CodecProfileLevel.DolbyVisionProfile* constants are single bits: DvavPer=0x1 (profile 0) …
     * DvheDtb=0x80 (profile 7), DvheSt=0x100 (profile 8), DvavSe=0x200 (9), Dvav110=0x400 (10).
     */
    fun dolbyVisionProfileNumber(codecProfile: Int): Int? {
        if (codecProfile <= 0 || codecProfile and (codecProfile - 1) != 0) return null
        val n = Integer.numberOfTrailingZeros(codecProfile)
        return n.takeIf { it in 0..10 }
    }
}
