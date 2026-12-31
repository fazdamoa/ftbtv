package app.ftbtv.core.player

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.audio.AudioCapabilities
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.Quality

object FormFactorDetector {
    /** TV if the UI mode is television or the device has the leanback feature; tablet if sw ≥ 600dp. */
    fun detect(context: Context): FormFactor {
        val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val pm = context.packageManager
        if (ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            pm.hasSystemFeature("android.software.leanback_only")
        ) {
            return FormFactor.Tv
        }
        return if (context.resources.configuration.smallestScreenWidthDp >= 600) FormFactor.Tablet else FormFactor.Phone
    }
}

/**
 * Builds the contract [DeviceProfile] from MediaCodecList, Display (modes + HDR), Media3 AudioCapabilities
 * (passthrough), the bundled FFmpeg decoder and the form factor. MediaCodecList is slow-ish (tens of ms):
 * call [detect] off the main thread and cache the result ([PlayerModule] does).
 */
@OptIn(UnstableApi::class)
class DeviceProfileDetector(private val context: Context) {

    fun detect(quality: Quality?): DeviceProfile = DeviceProfileMapper.map(capabilities(), quality)

    fun capabilities(): DeviceCapabilities = DeviceCapabilities(
        model = listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }.joinToString(" ").ifBlank { "unknown" },
        formFactor = FormFactorDetector.detect(context),
        displayModes = displayModes(),
        displayHdr = displayHdr(),
        decoders = decoders(),
        audioPassthrough = passthrough(),
        ffmpegAudio = ffmpegAudio(),
    )

    private fun display(): Display? =
        (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)

    private fun displayModes(): List<Pair<Int, Int>> {
        val modes = display()?.supportedModes.orEmpty().map { it.physicalWidth to it.physicalHeight }
        // Util handles TVs that run the UI at 1080p but output 4K (vendor system properties).
        val current = runCatching { Util.getCurrentDisplayModeSize(context).let { it.x to it.y } }.getOrNull()
        return modes + listOfNotNull(current)
    }

    @Suppress("DEPRECATION")
    private fun displayHdr(): Set<DisplayHdr> {
        val d = display() ?: return emptySet()
        val types = buildSet {
            d.hdrCapabilities?.supportedHdrTypes?.let { addAll(it.toList()) }
            if (Build.VERSION.SDK_INT >= 34) d.supportedModes.forEach { m -> addAll(m.supportedHdrTypes.toList()) }
        }
        return types.mapNotNull {
            when (it) {
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> DisplayHdr.DolbyVision
                Display.HdrCapabilities.HDR_TYPE_HDR10 -> DisplayHdr.Hdr10
                Display.HdrCapabilities.HDR_TYPE_HLG -> DisplayHdr.Hlg
                Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> DisplayHdr.Hdr10Plus
                else -> null
            }
        }.toSet()
    }

    private fun decoders(): List<DecoderInfo> {
        val wanted = DeviceProfileMapper.VIDEO_MIMES.keys + DeviceProfileMapper.AUDIO_MIMES.keys + DeviceProfileMapper.MIME_DOLBY_VISION
        val infos = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }.getOrNull() ?: return emptyList()
        return infos.filter { !it.isEncoder }.flatMap { info ->
            info.supportedTypes.filter { t -> wanted.any { it.equals(t, ignoreCase = true) } }.map { type ->
                val profiles = runCatching { info.getCapabilitiesForType(type).profileLevels.map { it.profile }.toSet() }.getOrDefault(emptySet())
                DecoderInfo(type.lowercase(), isHardware(info), profiles)
            }
        }
    }

    private fun isHardware(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated && !info.isSoftwareOnly
        val n = info.name.lowercase()
        return !(n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.startsWith("omx.ffmpeg.") || n.contains(".sw."))
    }

    private fun passthrough(): Set<String> {
        val caps = runCatching { AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null) }.getOrNull() ?: return emptySet()
        return buildSet {
            if (caps.supportsEncoding(C.ENCODING_AC3)) add("ac3")
            if (caps.supportsEncoding(C.ENCODING_E_AC3) || caps.supportsEncoding(C.ENCODING_E_AC3_JOC)) add("eac3")
            if (caps.supportsEncoding(C.ENCODING_DTS)) add("dts")
            if (caps.supportsEncoding(C.ENCODING_DTS_HD)) add("dtshd")
            if (caps.supportsEncoding(C.ENCODING_DOLBY_TRUEHD)) add("truehd")
        }
    }

    private fun ffmpegAudio(): Set<String> {
        if (!runCatching { FfmpegLibrary.isAvailable() }.getOrDefault(false)) return emptySet()
        return DeviceProfileMapper.AUDIO_MIMES.filter { (mime, _) -> runCatching { FfmpegLibrary.supportsFormat(mime) }.getOrDefault(false) }
            .values.toSet()
    }
}
