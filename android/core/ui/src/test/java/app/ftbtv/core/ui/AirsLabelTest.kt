package app.ftbtv.core.ui

import app.ftbtv.core.model.ItemDetail
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.ui.vm.DetailViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class AirsLabelTest {
    private val today = LocalDate.of(2026, 12, 29) // a Tuesday

    private fun ep(date: String?) = ItemDetail("s1:1:3", ItemKind.Episode, "Episode 3", releaseDate = date)

    @Test fun unairedEpisodesSayWhenAndHavePlayHidden() {
        assertEquals("Airs tomorrow", DetailViewModel.airsLabel(ep("2026-12-30"), today))
        assertEquals("Airs Saturday", DetailViewModel.airsLabel(ep("2027-01-02"), today))
        assertEquals("Airs Sun 10 Jan", DetailViewModel.airsLabel(ep("2027-01-10"), today))
        assertNull(DetailViewModel.airsLabel(ep("2026-12-29"), today)) // airs today: playable
        assertNull(DetailViewModel.airsLabel(ep(null), today))
        assertNull(DetailViewModel.airsLabel(ItemDetail("m1", ItemKind.Movie, "Film", releaseDate = "2027-05-01"), today))
        assertNull(DetailViewModel.playActionFor(ep(LocalDate.now().plusDays(3).toString())))
        assertNotNull(DetailViewModel.playActionFor(ep("2020-01-01")))
    }
}
