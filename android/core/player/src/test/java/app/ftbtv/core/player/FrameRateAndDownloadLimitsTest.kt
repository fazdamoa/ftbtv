package app.ftbtv.core.player

import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.model.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayModePickerTest {
    private fun m(id: Int, hz: Float, w: Int = 3840, h: Int = 2160) = DisplayModeInfo(id, w, h, hz)
    private val tv = listOf(m(1, 60f), m(2, 59.94f), m(3, 50f), m(4, 24f), m(5, 23.976f), m(6, 25f), m(7, 30f), m(8, 29.97f), m(9, 60f, 1920, 1080), m(10, 23.976f, 1920, 1080))

    @Test fun filmGets23976() = assertEquals(5, DisplayModePicker.pick(tv, tv[0], 23.976f)?.id)
    @Test fun true24Gets24() = assertEquals(4, DisplayModePicker.pick(tv, tv[0], 24f)?.id)
    @Test fun pal25Gets50NotPlain25() = assertEquals(3, DisplayModePicker.pick(tv, tv[0], 25f)?.id)
    @Test fun ntsc2997Gets5994() = assertEquals(2, DisplayModePicker.pick(tv, tv[0], 29.97f)?.id)
    @Test fun sixtyStaysAtSixty() = assertNull(DisplayModePicker.pick(tv, tv[0], 60f))
    @Test fun thirtyOnSixtyStays() = assertNull(DisplayModePicker.pick(tv, tv[0], 30f))
    @Test fun neverChangesResolution() = assertEquals(10, DisplayModePicker.pick(tv, tv[8], 23.976f)?.id)
    @Test fun alreadyMatchedStays() = assertNull(DisplayModePicker.pick(tv, tv[4], 23.976f))
    @Test fun nearFitWhenNoExact() {
        val modes = listOf(m(1, 60f), m(4, 24f))
        assertEquals(4, DisplayModePicker.pick(modes, modes[0], 23.976f)?.id)
    }
    @Test fun noFitStays() {
        val modes = listOf(m(1, 60f))
        assertNull(DisplayModePicker.pick(modes, modes[0], 23.976f))
    }
    @Test fun nonsenseFpsIgnored() = assertNull(DisplayModePicker.pick(tv, tv[0], 0f))
}

class DownloadLimitsTest {
    private val phone = DeviceProfile(formFactor = FormFactor.Phone, maxWidth = 2400, maxHeight = 1080, quality = Quality.Balanced)

    @Test fun default1080pAnd10Gb() {
        val p = DownloadLimits().apply(phone)
        assertEquals(1920, p.maxWidth)
        assertEquals(1080, p.maxHeight)
        assertEquals(10_000_000_000L, p.maxSizeBytes)
        assertEquals(Quality.Best, p.quality)
    }

    @Test fun lowerAndUnlimited() {
        val p = DownloadLimits(720, 0).apply(phone)
        assertEquals(1280, p.maxWidth)
        assertEquals(720, p.maxHeight)
        assertNull(p.maxSizeBytes)
    }

    @Test fun bestForScreenKeepsTheDisplay() {
        val p = DownloadLimits(null, 20).apply(phone.copy(maxWidth = 1080, maxHeight = 2400))
        assertEquals(2400, p.maxWidth)
        assertEquals(1080, p.maxHeight)
        assertEquals("Best for this screen · up to 20 GB", DownloadLimits(null, 20).label)
    }
}
