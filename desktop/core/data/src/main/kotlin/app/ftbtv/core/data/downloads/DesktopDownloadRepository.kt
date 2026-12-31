package app.ftbtv.core.data.downloads

import app.ftbtv.core.model.Card
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.SourceInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable
import java.io.File

/*
 * Desktop stand-in for android/core/data/.../downloads/DownloadRepository.kt (Android DownloadManager). Offline
 * downloads aren't part of the desktop app: this keeps the same public types and API so the shared Downloader,
 * PlaybackController and DownloadViewModels compile, but it never has anything and enqueue() refuses.
 * Keep the data types below in sync with the Android file.
 */

@Serializable
data class DownloadRecord(
    val itemId: String,
    val card: Card,
    val source: SourceInfo,
    val mimeType: String? = null,
    val fileName: String,
    val systemId: Long,
    val createdAtMs: Long,
    val durationMs: Long? = null,
    val positionMs: Long = 0,
    val unsyncedEvent: String? = null,
)

enum class DownloadPhase { Queued, Running, Paused, Done, Failed }

data class DownloadStatus(
    val phase: DownloadPhase,
    val bytes: Long = 0,
    val totalBytes: Long? = null,
    val reason: String? = null,
) {
    val fraction: Float? get() = totalBytes?.takeIf { it > 0 }?.let { (bytes.toFloat() / it).coerceIn(0f, 1f) }
}

data class DownloadEntry(val record: DownloadRecord, val status: DownloadStatus)

/** What the player needs from downloads. */
interface LocalDownloads {
    suspend fun completed(itemId: String): Pair<DownloadRecord, File>?
    suspend fun savePosition(itemId: String, positionMs: Long, durationMs: Long, unsyncedEvent: String?)
}

class NotEnoughSpaceException(val neededBytes: Long, val freeBytes: Long) :
    Exception("Not enough space: needs %.1f GB, %.1f GB free".format(neededBytes / 1e9, freeBytes / 1e9))

/** No downloads in the desktop app (see the file comment). */
class DownloadRepository : LocalDownloads {
    private val _records = MutableStateFlow<List<DownloadRecord>>(emptyList())
    val records: StateFlow<List<DownloadRecord>> = _records.asStateFlow()

    val root: File? get() = null

    val entries: Flow<List<DownloadEntry>> = flowOf(emptyList())

    fun entry(itemId: String): Flow<DownloadEntry?> = flowOf(null)

    override suspend fun completed(itemId: String): Pair<DownloadRecord, File>? = null

    suspend fun enqueue(playback: Playback, wifiOnly: Boolean): DownloadRecord =
        throw UnsupportedOperationException(UNAVAILABLE)

    suspend fun remove(itemId: String) = Unit

    override suspend fun savePosition(itemId: String, positionMs: Long, durationMs: Long, unsyncedEvent: String?) = Unit

    fun unsynced(): List<DownloadRecord> = emptyList()

    suspend fun markSynced(itemId: String) = Unit

    fun fileOf(r: DownloadRecord): File? = null

    companion object {
        const val UNAVAILABLE = "Downloads aren't available in the Windows app yet"
        const val RESERVE_BYTES = 500L * 1024 * 1024
    }
}
