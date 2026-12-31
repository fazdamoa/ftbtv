package app.ftbtv.desktop.mpv

import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopDeviceProfileTest {
    private fun caps(vararg displays: Pair<Int, Int>, passthrough: Boolean = false) = DesktopCapabilities("Windows 11 PC", displays.toList(), passthrough)

    @Test fun `largest display wins, landscape`() {
        val p = DesktopDeviceProfileMapper.map(caps(1920 to 1080, 1440 to 2560), null)
        assertEquals(2560, p.maxWidth)
        assertEquals(1440, p.maxHeight)
    }

    @Test fun `3840 wide counts as 2160p, also for ultrawides`() {
        assertEquals(3840 to 2160, DesktopDeviceProfileMapper.maxResolution(listOf(3840 to 2160)))
        assertEquals(3840 to 2160, DesktopDeviceProfileMapper.maxResolution(listOf(3840 to 1600)))
        assertEquals(5120 to 2880, DesktopDeviceProfileMapper.maxResolution(listOf(5120 to 2880)))
        assertEquals(3440 to 1440, DesktopDeviceProfileMapper.maxResolution(listOf(3440 to 1440)))
    }

    @Test fun `no display (headless) falls back to 1080p`() {
        assertEquals(1920 to 1080, DesktopDeviceProfileMapper.maxResolution(emptyList()))
        assertEquals(1920 to 1080, DesktopDeviceProfileMapper.maxResolution(listOf(0 to 0)))
    }

    @Test fun `mpv decodes everything and tone-maps HDR`() {
        val p = DesktopDeviceProfileMapper.map(caps(3840 to 2160), null)
        assertEquals("Windows 11 PC", p.model)
        assertEquals(FormFactor.Tv, p.formFactor)
        assertTrue(p.videoCodecs.containsAll(listOf("h264", "hevc", "av1", "vp9", "mpeg2")))
        assertEquals(listOf("hdr10", "hdr10plus", "hlg", "dv"), p.hdr)
        assertEquals(listOf(5, 8), p.dolbyVisionProfiles)
        assertEquals(listOf("aac", "ac3", "eac3", "dts", "dtshd", "truehd", "flac", "opus", "mp3"), p.audioDecode)
        assertTrue(p.containers.containsAll(listOf("mkv", "mp4", "webm", "ts")))
        assertEquals(emptyList<String>(), p.audioPassthrough)
        assertEquals(Quality.Best, p.quality)
        assertEquals(null, p.maxSizeBytes)
    }

    @Test fun `passthrough setting and quality`() {
        val p = DesktopDeviceProfileMapper.map(caps(1920 to 1080, passthrough = true), Quality.Balanced)
        assertEquals(listOf("ac3", "eac3", "dts", "dtshd", "truehd"), p.audioPassthrough)
        assertEquals(Quality.Balanced, p.quality)
    }

    @Test fun `detector works headless`() {
        val p = DesktopDeviceProfileDetector(audioPassthrough = { false }, model = "test").detect(null)
        assertTrue(p.maxWidth >= 1920)
    }
}
