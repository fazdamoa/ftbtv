package app.ftbtv.core.data.repo

import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.model.SubtitleFetchRequest
import app.ftbtv.core.model.SubtitleFile
import app.ftbtv.core.model.SubtitleResult
import app.ftbtv.core.model.SubtitleSearchRequest
import app.ftbtv.core.model.SubtitleStatus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * OpenSubtitles via the server (`/v1/subtitles/...`). The status (enabled?) is asked once per app session and server
 * ([cacheKey], e.g. server URL + demo flag); a failed status check counts as disabled but isn't cached.
 */
class SubtitleRepository(
    private val api: FtbtvApi,
    private val cacheKey: () -> String = { "" },
) {
    private val lock = Mutex()
    private var cached: Pair<String, SubtitleStatus>? = null

    suspend fun status(): SubtitleStatus = lock.withLock {
        val key = cacheKey()
        cached?.takeIf { it.first == key }?.second ?: try {
            api.subtitleStatus().also { cached = key to it }
        } catch (e: ApiException) {
            if (e.error.type == ErrorType.SubtitlesUnavailable) SubtitleStatus(false).also { cached = key to it } else SubtitleStatus(false)
        }
    }

    suspend fun enabled(): Boolean = status().enabled

    suspend fun search(itemId: String, playSessionId: String?, languages: List<String>): List<SubtitleResult> =
        api.searchSubtitles(SubtitleSearchRequest(itemId, playSessionId, languages)).results

    suspend fun fetch(subtitleId: String, itemId: String): SubtitleFile {
        val file = api.fetchSubtitle(SubtitleFetchRequest(subtitleId, itemId))
        // Keep the cached remaining-downloads count roughly right without another round trip.
        lock.withLock { cached = cached?.let { (k, s) -> k to s.copy(downloadsRemaining = s.downloadsRemaining?.minus(1)?.coerceAtLeast(0)) } }
        return file
    }
}
