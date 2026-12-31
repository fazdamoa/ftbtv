package app.ftbtv.desktop.mpv

import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.Quality
import java.awt.GraphicsEnvironment

/** What the desktop profile depends on (pure data, so the mapping is unit-testable). */
data class DesktopCapabilities(
    val model: String,
    /** Physical pixel sizes of the attached displays (any orientation). */
    val displays: List<Pair<Int, Int>>,
    /** The app's audio passthrough setting (mpv `audio-spdif`). */
    val audioPassthrough: Boolean,
)

/**
 * The api.md `DeviceProfile` for a PC playing through mpv. mpv (FFmpeg + libplacebo) decodes essentially everything,
 * in hardware where it can and in software otherwise, and tone-maps HDR10/HLG/Dolby Vision (profiles 5 and 8 via
 * libplacebo's RPU reshaping) to whatever the display is. So the only real limits are the screen size and the
 * passthrough setting: the PC gets the best release its largest screen warrants.
 */
object DesktopDeviceProfileMapper {
    /** Contract names plus what the server's parser also emits (mpeg4 = XviD, avi). */
    val VIDEO_CODECS = listOf("h264", "hevc", "av1", "vp9", "mpeg2", "mpeg4", "vc1")
    val HDR = listOf("hdr10", "hdr10plus", "hlg", "dv")
    val DOLBY_VISION_PROFILES = listOf(5, 8)
    val AUDIO_DECODE = listOf("aac", "ac3", "eac3", "dts", "dtshd", "truehd", "flac", "opus", "mp3")
    val AUDIO_PASSTHROUGH = listOf("ac3", "eac3", "dts", "dtshd", "truehd")
    val CONTAINERS = listOf("mkv", "mp4", "webm", "ts", "avi")

    /** A PC is a big screen: like a TV, quality defaults to best and the server doesn't apply the phone heuristics. */
    val FORM_FACTOR = FormFactor.Tv

    fun map(caps: DesktopCapabilities, quality: Quality?): DeviceProfile {
        val (w, h) = maxResolution(caps.displays)
        return DeviceProfile(
            model = caps.model,
            formFactor = FORM_FACTOR,
            maxWidth = w,
            maxHeight = h,
            videoCodecs = VIDEO_CODECS,
            hdr = HDR,
            dolbyVisionProfiles = DOLBY_VISION_PROFILES,
            audioDecode = AUDIO_DECODE,
            audioPassthrough = if (caps.audioPassthrough) AUDIO_PASSTHROUGH else emptyList(),
            containers = CONTAINERS,
            quality = quality ?: Quality.Best,
        )
    }

    /**
     * Largest display by area, landscape; 1920x1080 if none is known. Anything ≥ 3840 wide (or ≥ 2160 tall) counts as
     * a 2160p screen even when it's an ultrawide 3840x1600, so 4K releases stay playable.
     */
    fun maxResolution(displays: List<Pair<Int, Int>>): Pair<Int, Int> {
        val best = displays.filter { it.first > 0 && it.second > 0 }.maxByOrNull { it.first.toLong() * it.second } ?: return 1920 to 1080
        val w = maxOf(best.first, best.second)
        val h = minOf(best.first, best.second)
        return if (w >= 3840 || h >= 2160) maxOf(w, 3840) to maxOf(h, 2160) else w to h
    }
}

/** Reads the displays from AWT (headless ⇒ none ⇒ 1080p). Cheap; call it per play or cache it. */
class DesktopDeviceProfileDetector(
    private val audioPassthrough: () -> Boolean,
    private val model: String = defaultModel(),
) {
    fun capabilities(): DesktopCapabilities = DesktopCapabilities(model, displays(), audioPassthrough())

    fun detect(quality: Quality?): DeviceProfile = DesktopDeviceProfileMapper.map(capabilities(), quality)

    companion object {
        fun defaultModel(): String {
            val os = System.getProperty("os.name").orEmpty().ifBlank { "Desktop" }
            return "$os PC"
        }

        /**
         * Physical sizes: the display mode is in device pixels; with Windows display scaling the AWT bounds are in
         * logical pixels, so bounds × the default transform's scale is checked too and the larger wins.
         */
        fun displays(): List<Pair<Int, Int>> {
            if (GraphicsEnvironment.isHeadless()) return emptyList()
            return runCatching {
                GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { d ->
                    val mode = d.displayMode
                    val cfg = d.defaultConfiguration
                    val t = cfg.defaultTransform
                    val scaledW = Math.round(cfg.bounds.width * t.scaleX).toInt()
                    val scaledH = Math.round(cfg.bounds.height * t.scaleY).toInt()
                    maxOf(mode?.width ?: 0, scaledW) to maxOf(mode?.height ?: 0, scaledH)
                }
            }.getOrDefault(emptyList())
        }
    }
}
