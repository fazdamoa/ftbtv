package app.ftbtv.core.data

import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.fake.FakeData
import app.ftbtv.core.data.fake.FakeFtbtvApi
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.FtJson
import app.ftbtv.core.model.HomeResponse
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.MediaType
import app.ftbtv.core.model.BrowseSort
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.SourcesRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakeFtbtvApiTest {
    private var now = 1_800_000_000_000L
    private val api = FakeFtbtvApi(latencyMs = 0, clock = { now })

    @Test fun home_isRich_andSerializable() = runTest {
        val home = api.home()
        assertTrue("rows=${home.rows.size}", home.rows.size >= 8)
        assertTrue(home.hero.all { it.images.backdrop != null })
        assertEquals("continue", home.rows.first().id)
        assertTrue(home.rows.first().items.all { it.progress != null })
        // round-trips through the contract serializer
        FtJson.decodeFromString(HomeResponse.serializer(), FtJson.encodeToString(HomeResponse.serializer(), home))
    }

    @Test fun showDetail_hasSeasonsAndEpisodes() = runTest {
        val got = api.item("s1399")
        assertEquals(ItemKind.Show, got.kind)
        assertEquals(8, got.seasons!!.size)
        assertEquals("s1399:1:3", got.nextUp!!.id)
        val season = api.season("s1399", 1)
        assertEquals("Lord Snow", season.episodes[2].title)
        assertTrue(season.episodes[0].progress!!.watched)
        val ep = api.item("s1399:1:3")
        assertEquals("s1399", ep.showId)
    }

    @Test fun play_notInLibrary_202ThenReady() = runTest {
        val req = PlayRequest("m157336", DeviceProfile())
        val first = api.play(req)
        assertTrue(first is PlayResult.Pending)
        val jobId = (first as PlayResult.Pending).pending.job.jobId
        now += 1_500
        assertEquals(JobStatus.Downloading, api.job(jobId).status)
        now += 2_000
        assertEquals(JobStatus.Ready, api.job(jobId).status)
        val ready = api.play(req)
        assertTrue(ready is PlayResult.Ready)
    }

    @Test fun play_noSource_404() = runTest {
        try {
            api.play(PlayRequest(FakeData.NO_SOURCE_ITEM, DeviceProfile())); fail()
        } catch (e: ApiException) {
            assertEquals(ErrorType.NoSource, e.error.type)
        }
    }

    @Test fun play_goneItem_firstBroken_thenExcludeWorks() = runTest {
        val first = api.play(PlayRequest(FakeData.GONE_FIRST_SOURCE_ITEM, DeviceProfile())) as PlayResult.Ready
        assertEquals(FakeData.BROKEN_STREAM, first.playback.streamUrl)
        val second = api.play(PlayRequest(FakeData.GONE_FIRST_SOURCE_ITEM, DeviceProfile(), excludeSourceIds = listOf(first.playback.source.sourceId))) as PlayResult.Ready
        assertFalse(second.playback.streamUrl == FakeData.BROKEN_STREAM)
    }

    @Test fun sources_reflectDevice() = runTest {
        val phone = api.sources("m603", SourcesRequest(DeviceProfile())).sources
        assertFalse(phone.first { it.resolution == "2160p" }.playable)
        val tv = api.sources("m603", SourcesRequest(DeviceProfile(maxWidth = 3840, maxHeight = 2160, hdr = listOf("hdr10", "dv"),
            audioPassthrough = listOf("truehd", "dtshd")))).sources
        assertTrue(tv.first().playable)
        assertEquals("2160p", tv.first().resolution)
    }

    @Test fun browse_pages_and_episodeNext() = runTest {
        val p1 = api.browse(MediaType.Movie, BrowseSort.Popular, null, 1)
        assertEquals(FakeFtbtvApi.PAGE_SIZE, p1.items.size)
        assertTrue(p1.totalPages >= 2)
        val pb = api.play(PlayRequest("s1399:1:3", DeviceProfile())) as PlayResult.Ready
        assertNotNull(pb.playback.next)
        assertEquals("s1399:1:4", pb.playback.next!!.id)
        assertTrue(pb.playback.resumePositionMs > 0)
    }

    @Test fun ratingsAndReviews() = runTest {
        val matrix = api.item("m603")
        assertEquals(83, matrix.ratings!!.tomatometer)
        assertEquals(app.ftbtv.core.model.TomatometerState.Fresh, matrix.ratings!!.tomatometerState)
        assertTrue(matrix.reviews.size in 3..5)
        assertEquals(92, api.item("m693134").ratings!!.tomatometer)
        val rotten = api.item("m526896").ratings!!
        assertEquals(app.ftbtv.core.model.TomatometerState.Rotten, rotten.tomatometerState)
        assertEquals(null, api.item("s76479").ratings)
        val ep = api.item("s1399:1:1")
        assertNotNull(ep.ratings); assertTrue(ep.reviews.isEmpty())
    }

    @Test fun subtitles_searchFetchAndQuota() = runTest {
        assertTrue(api.subtitleStatus().enabled)
        val withHash = api.searchSubtitles(app.ftbtv.core.model.SubtitleSearchRequest("m603", "ps_1", listOf("en"))).results
        assertTrue(withHash.first().hashMatch)
        assertEquals(1, withHash.count { it.hashMatch })
        val noHash = api.searchSubtitles(app.ftbtv.core.model.SubtitleSearchRequest("m603", null, listOf("en"))).results
        assertTrue(noHash.none { it.hashMatch })
        assertTrue(api.searchSubtitles(app.ftbtv.core.model.SubtitleSearchRequest("m603", null, listOf("ja"))).results.isEmpty())

        val file = api.fetchSubtitle(app.ftbtv.core.model.SubtitleFetchRequest(withHash.first().subtitleId, "m603"))
        assertEquals("en", file.language)
        assertEquals("application/x-subrip", file.mimeType)
        val srt = String(java.util.Base64.getDecoder().decode(file.url.substringAfter("base64,")))
        assertTrue(srt.startsWith("1\n00:00:02,000 --> 00:00:05,500\n"))
        assertEquals(FakeFtbtvApi.SUBTITLE_QUOTA - 1, api.subtitleStatus().downloadsRemaining)
        // Re-fetching the same subtitle is free (cached server-side).
        api.fetchSubtitle(app.ftbtv.core.model.SubtitleFetchRequest(withHash.first().subtitleId, "m603"))
        assertEquals(FakeFtbtvApi.SUBTITLE_QUOTA - 1, api.subtitleStatus().downloadsRemaining)

        val es = api.searchSubtitles(app.ftbtv.core.model.SubtitleSearchRequest("s1399:1:1", null, listOf("es"))).results
        repeat(FakeFtbtvApi.SUBTITLE_QUOTA) { n ->
            try { api.fetchSubtitle(app.ftbtv.core.model.SubtitleFetchRequest(es.first().subtitleId.replace("_0", "_9$n"), "s1399:1:1")) } catch (_: ApiException) {}
        }
        try {
            api.fetchSubtitle(app.ftbtv.core.model.SubtitleFetchRequest(es.last().subtitleId, "s1399:1:1"))
            fail("expected quota error")
        } catch (e: ApiException) {
            assertEquals(ErrorType.RateLimited, e.error.type)
        }
    }
}
