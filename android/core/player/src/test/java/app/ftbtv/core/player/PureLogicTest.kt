package app.ftbtv.core.player

import app.ftbtv.core.data.settings.TrackChoice
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileMapperTest {
    private fun caps(
        form: FormFactor = FormFactor.Tv,
        modes: List<Pair<Int, Int>> = listOf(1920 to 1080, 3840 to 2160),
        hdr: Set<DisplayHdr> = setOf(DisplayHdr.Hdr10, DisplayHdr.DolbyVision),
        decoders: List<DecoderInfo> = listOf(
            DecoderInfo("video/avc", true),
            DecoderInfo("video/hevc", true, setOf(0x1, 0x2)),
            DecoderInfo("video/hevc", false), // software decoder ignored
            DecoderInfo("video/av01", false),
            DecoderInfo("video/dolby-vision", true, setOf(0x20, 0x100, 0x80)),
            DecoderInfo("audio/ac3", true),
            DecoderInfo("audio/eac3", true),
        ),
        pass: Set<String> = setOf("ac3", "eac3", "truehd"),
        ffmpeg: Set<String> = setOf("dts", "dtshd", "truehd", "ac3"),
    ) = DeviceCapabilities("SHIELD", form, modes, hdr, decoders, pass, ffmpeg)

    @Test fun tv4kWithDv() {
        val p = DeviceProfileMapper.map(caps(), null)
        assertEquals(3840, p.maxWidth); assertEquals(2160, p.maxHeight)
        assertEquals(listOf("h264", "hevc"), p.videoCodecs)
        assertEquals(listOf("hdr10", "dv"), p.hdr)
        assertEquals(listOf(5, 7, 8), p.dolbyVisionProfiles)
        assertEquals(listOf("aac", "ac3", "eac3", "dts", "dtshd", "truehd", "flac", "opus", "mp3"), p.audioDecode)
        assertEquals(listOf("ac3", "eac3", "truehd"), p.audioPassthrough)
        assertEquals(Quality.Best, p.quality)
        assertEquals(listOf("mkv", "mp4", "webm", "ts"), p.containers)
    }

    @Test fun phone_portraitModes_noHdrWithout10bit_balanced() {
        val p = DeviceProfileMapper.map(caps(form = FormFactor.Phone, modes = listOf(1080 to 2400),
            decoders = listOf(DecoderInfo("video/avc", true), DecoderInfo("video/hevc", true, setOf(0x1))),
            hdr = setOf(DisplayHdr.Hdr10, DisplayHdr.Hlg), pass = emptySet(), ffmpeg = emptySet()), null)
        assertEquals(2400, p.maxWidth); assertEquals(1080, p.maxHeight)
        assertTrue(p.hdr.isEmpty()) // display HDR but decoder only Main (8-bit)
        assertEquals(Quality.Balanced, p.quality)
        assertFalse("dts" in p.audioDecode)
        assertEquals(Quality.DataSaver, DeviceProfileMapper.map(caps(form = FormFactor.Phone), Quality.DataSaver).quality)
    }

    @Test fun dvWithoutDisplaySupport_notAdvertisedAsHdr_butProfilesListed() {
        val p = DeviceProfileMapper.map(caps(hdr = setOf(DisplayHdr.Hdr10)), null)
        assertEquals(listOf("hdr10"), p.hdr)
        assertEquals(listOf(5, 7, 8), p.dolbyVisionProfiles)
    }

    @Test fun dvBits_andResolutionFallback() {
        assertEquals(0, DeviceProfileMapper.dolbyVisionProfileNumber(0x1))
        assertEquals(8, DeviceProfileMapper.dolbyVisionProfileNumber(0x100))
        assertEquals(10, DeviceProfileMapper.dolbyVisionProfileNumber(0x400))
        assertNull(DeviceProfileMapper.dolbyVisionProfileNumber(0x3))
        assertNull(DeviceProfileMapper.dolbyVisionProfileNumber(0x800))
        assertEquals(1920 to 1080, DeviceProfileMapper.maxResolution(emptyList()))
        assertEquals(listOf("h264"), DeviceProfileMapper.map(caps(decoders = emptyList()), null).videoCodecs)
    }
}

class TrackPreferencesTest {
    @Test fun defaults_deviceThenEnglish_subsOff() {
        val p = TrackPreferences.resolve(null, null, null, false, "tr")
        assertEquals(listOf("tr", "en"), p.audioLanguages)
        assertTrue(p.textLanguages.isEmpty()); assertFalse(p.subtitlesOn)
        assertEquals(listOf("en"), TrackPreferences.resolve(null, null, null, false, "en").audioLanguages)
    }

    @Test fun settings_thenRemembered_takePrecedence() {
        assertEquals(listOf("fr", "de", "en"), TrackPreferences.resolve(null, "fr", null, false, "de").audioLanguages)
        val r = TrackPreferences.resolve(TrackChoice("ja", subtitlesOn = true, subtitleLanguage = "en"), "fr", null, false, "de")
        assertEquals(listOf("ja", "fr", "de", "en"), r.audioLanguages)
        assertTrue(r.subtitlesOn); assertEquals("en", r.textLanguages.first())
        val off = TrackPreferences.resolve(TrackChoice(subtitlesOn = false), null, "en", true, "en")
        assertFalse(off.subtitlesOn); assertTrue(off.textLanguages.isEmpty())
    }

    @Test fun normalize() {
        assertEquals("en", TrackPreferences.normalize("en-US"))
        assertNull(TrackPreferences.normalize("und"))
        assertNull(TrackPreferences.normalize(" "))
    }
}

class TrackLabelsTest {
    @Test fun labels() {
        assertEquals("English · TrueHD · 7.1", TrackLabels.audioLabel("en", null, "audio/true-hd", 8))
        assertEquals("Commentary · AAC · Stereo", TrackLabels.audioLabel(null, "Commentary", "audio/mp4a-latm", 2))
        assertEquals("English · PGS · Forced", TrackLabels.subtitleLabel("en", null, "application/pgs", true))
        assertEquals("Unknown · SRT", TrackLabels.subtitleLabel("und", null, "application/x-subrip", false))
        assertNull(TrackLabels.channelLayout(-1))
    }
}
