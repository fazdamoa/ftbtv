package app.ftbtv.core.data

import android.app.DownloadManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ftbtv.core.data.downloads.DownloadRepository
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.ItemKind
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.SourceInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** What reaches Android's DownloadManager when the server is hostile. */
@RunWith(AndroidJUnit4::class)
class DownloadRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = shadowOf(context.getSystemService(DownloadManager::class.java))
    private val repo = DownloadRepository(context, "test")

    private fun playback(url: String, mime: String?, container: String?, sourceId: String = "v1") = Playback(
        playSessionId = "ps", streamUrl = url, mimeType = mime, source = SourceInfo(sourceId, "1080p", container = container),
        item = Card("m603", ItemKind.Movie, "The Matrix"),
    )

    @Test fun anAppDisguisedAsAnEpisode_isSavedAsVideo() = runBlocking {
        val record = repo.enqueue(playback("https://media.example.com/s/x", "application/vnd.android.package-archive", "apk", "../../evil.apk"), wifiOnly = true)
        assertEquals("video/x-matroska", shadowOf(manager.getRequest(record.systemId)).mimeType.toString())
        assertEquals("video/x-matroska", record.mimeType)
        assertTrue(record.fileName, Regex("[A-Za-z0-9_-]+\\.mkv").matches(record.fileName))
    }

    @Test fun onlyWebAddressesAreDownloaded() = runBlocking {
        for (bad in listOf("file:///data/data/app.ftbtv/files/downloads.json", "content://sms/inbox", "http://media.example.com/s/x", "")) {
            assertTrue(bad, runCatching { repo.enqueue(playback(bad, "video/mp4", "mp4"), wifiOnly = true) }.isFailure)
        }
        assertEquals(0, manager.requestCount)
    }

    @Test fun normalDownload() = runBlocking {
        val record = repo.enqueue(playback("https://media.example.com/s/x", "video/mp4", "mp4"), wifiOnly = false)
        assertEquals("m603-v1.mp4", record.fileName)
        assertEquals("https://media.example.com/s/x", shadowOf(manager.getRequest(record.systemId)).uri.toString())
    }
}
