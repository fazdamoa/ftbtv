package app.ftbtv.core.data.downloads

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import app.ftbtv.core.data.net.ServerAddress
import app.ftbtv.core.model.Card
import app.ftbtv.core.model.FtJson
import app.ftbtv.core.model.MimeTypes
import app.ftbtv.core.model.Playback
import app.ftbtv.core.model.SourceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.IOException

/** One downloaded (or downloading) movie/episode. Persisted in `files/downloads.json`. */
@Serializable
data class DownloadRecord(
    val itemId: String,
    val card: Card,
    val source: SourceInfo,
    val mimeType: String? = null,
    /** File name inside [DownloadRepository.root]. */
    val fileName: String,
    /** Android DownloadManager id. */
    val systemId: Long,
    val createdAtMs: Long,
    val durationMs: Long? = null,
    /** Last position played on this phone (offline resume). */
    val positionMs: Long = 0,
    /** A position played while the server was unreachable; sent by [DownloadRepository.unsynced] consumers. */
    val unsyncedEvent: String? = null,
)

enum class DownloadPhase { Queued, Running, Paused, Done, Failed }

data class DownloadStatus(
    val phase: DownloadPhase,
    val bytes: Long = 0,
    val totalBytes: Long? = null,
    /** User-ready reason for Paused/Failed (e.g. "Waiting for Wi-Fi"). */
    val reason: String? = null,
) {
    val fraction: Float? get() = totalBytes?.takeIf { it > 0 }?.let { (bytes.toFloat() / it).coerceIn(0f, 1f) }
}

data class DownloadEntry(val record: DownloadRecord, val status: DownloadStatus)

/** What the player needs from downloads (an interface so the controller is testable without Android). */
interface LocalDownloads {
    /** The finished download for [itemId] and its file, if it's on disk. */
    suspend fun completed(itemId: String): Pair<DownloadRecord, File>?

    /** Remembers the last local position; [unsyncedEvent] non-null when the server couldn't be told. */
    suspend fun savePosition(itemId: String, positionMs: Long, durationMs: Long, unsyncedEvent: String?)
}

class NotEnoughSpaceException(val neededBytes: Long, val freeBytes: Long) :
    Exception("Not enough space: needs %.1f GB, %.1f GB free".format(neededBytes / 1e9, freeBytes / 1e9))

/**
 * Downloads via Android's DownloadManager into the app's own external files dir (no storage permission; removed on
 * uninstall). The system handles resume, retries, Wi-Fi-only and the notification. The URL is the signed `/s/` link
 * (valid 72 h for downloads); every reconnect re-hits it and follows the 302 to a fresh CDN link.
 */
class DownloadRepository(context: Context, private val userAgent: String) : LocalDownloads {
    private val appContext = context.applicationContext
    private val dm: DownloadManager? = appContext.getSystemService(DownloadManager::class.java)
    private val store = File(appContext.filesDir, "downloads.json")
    private val mutex = Mutex()
    private val serializer = ListSerializer(DownloadRecord.serializer())

    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<DownloadRecord>> = _records.asStateFlow()

    /** Where files go; the player may open `file://` URIs only below this directory. Null if storage is unavailable. */
    val root: File? get() = appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES)

    /** Every download with live status; polls DownloadManager every second while collected. */
    val entries: Flow<List<DownloadEntry>> = flow {
        while (true) {
            val list = _records.value.map { DownloadEntry(it, status(it)) }
            emit(list)
            delay(if (list.any { it.status.phase in ACTIVE }) 1_000 else 3_000)
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun entry(itemId: String): Flow<DownloadEntry?> = entries.map { list -> list.firstOrNull { it.record.itemId == itemId } }.distinctUntilChanged()

    override suspend fun completed(itemId: String): Pair<DownloadRecord, File>? = withContext(Dispatchers.IO) {
        val r = _records.value.firstOrNull { it.itemId == itemId } ?: return@withContext null
        val f = fileOf(r) ?: return@withContext null
        if (status(r).phase == DownloadPhase.Done) r to f else null
    }

    /**
     * Starts downloading [playback] (from `POST /v1/play` with purpose download). Replaces an existing download of the
     * same item. Throws [NotEnoughSpaceException] when the file clearly won't fit.
     */
    suspend fun enqueue(playback: Playback, wifiOnly: Boolean): DownloadRecord = withContext(Dispatchers.IO) {
        val manager = dm ?: error("Downloads aren't available on this device")
        // DownloadManager runs outside the app's HTTP client, so the plain-http rule is checked here.
        val url = ServerAddress.webUrl(playback.streamUrl) ?: throw IOException("The server sent a download address this app won't open.")
        val dir = root ?: error("Storage isn't available")
        dir.mkdirs()
        val size = playback.source.sizeBytes
        if (size != null && size > 0) {
            val free = dir.usableSpace
            if (size + RESERVE_BYTES > free) throw NotEnoughSpaceException(size, free)
        }
        val itemId = playback.item.id
        remove(itemId)
        val mimeType = MimeTypes.forDownload(playback.mimeType, playback.source.container)
        val name = fileNameFor(itemId, playback)
        val title = listOfNotNull(playback.item.title, playback.item.subtitle).joinToString(" · ")
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(title)
            .setDescription(playback.source.label)
            .setDestinationInExternalFilesDir(appContext, Environment.DIRECTORY_MOVIES, name)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(!wifiOnly)
            .setAllowedOverRoaming(!wifiOnly)
            .addRequestHeader("User-Agent", userAgent)
            .setMimeType(mimeType)
        val id = manager.enqueue(request)
        val record = DownloadRecord(
            itemId = itemId,
            card = playback.item,
            source = playback.source,
            mimeType = mimeType,
            fileName = name,
            systemId = id,
            createdAtMs = System.currentTimeMillis(),
            durationMs = playback.durationMs,
            positionMs = playback.resumePositionMs,
        )
        mutate { list -> list.filterNot { it.itemId == itemId } + record }
        record
    }

    /** Cancels/deletes the download of [itemId] and its file. */
    suspend fun remove(itemId: String) = withContext(Dispatchers.IO) {
        val r = _records.value.firstOrNull { it.itemId == itemId } ?: return@withContext
        runCatching { dm?.remove(r.systemId) }
        root?.let { File(it, r.fileName).delete() }
        mutate { list -> list.filterNot { it.itemId == itemId } }
    }

    override suspend fun savePosition(itemId: String, positionMs: Long, durationMs: Long, unsyncedEvent: String?) {
        mutate { list ->
            list.map {
                if (it.itemId != itemId) it
                else it.copy(positionMs = positionMs, durationMs = durationMs.takeIf { d -> d > 0 } ?: it.durationMs, unsyncedEvent = unsyncedEvent)
            }
        }
    }

    fun unsynced(): List<DownloadRecord> = _records.value.filter { it.unsyncedEvent != null }

    suspend fun markSynced(itemId: String) = mutate { list -> list.map { if (it.itemId == itemId) it.copy(unsyncedEvent = null) else it } }

    fun fileOf(r: DownloadRecord): File? = root?.let { File(it, r.fileName) }?.takeIf { it.isFile }

    private fun status(r: DownloadRecord): DownloadStatus {
        val manager = dm
        val row = manager?.let { m ->
            runCatching {
                m.query(DownloadManager.Query().setFilterById(r.systemId))?.use { c ->
                    if (!c.moveToFirst()) null
                    else Row(
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                    )
                }
            }.getOrNull()
        }
        val total = row?.total?.takeIf { it > 0 } ?: r.source.sizeBytes
        if (row == null) {
            // Not known to DownloadManager any more (e.g. cleared by the system): trust the file if it's complete.
            val f = fileOf(r)
            val expected = r.source.sizeBytes
            return if (f != null && (expected == null || f.length() >= expected)) DownloadStatus(DownloadPhase.Done, f.length(), f.length())
            else DownloadStatus(DownloadPhase.Failed, f?.length() ?: 0, total, "Download was removed")
        }
        return when (row.status) {
            DownloadManager.STATUS_PENDING -> DownloadStatus(DownloadPhase.Queued, row.bytes, total, "Waiting to start")
            DownloadManager.STATUS_RUNNING -> DownloadStatus(DownloadPhase.Running, row.bytes, total)
            DownloadManager.STATUS_PAUSED -> DownloadStatus(DownloadPhase.Paused, row.bytes, total, pausedReason(row.reason))
            DownloadManager.STATUS_SUCCESSFUL ->
                if (fileOf(r) != null) DownloadStatus(DownloadPhase.Done, row.bytes, total)
                else DownloadStatus(DownloadPhase.Failed, 0, total, "File is missing")
            else -> DownloadStatus(DownloadPhase.Failed, row.bytes, total, failedReason(row.reason))
        }
    }

    private data class Row(val status: Int, val reason: Int, val bytes: Long, val total: Long)

    private suspend fun mutate(transform: (List<DownloadRecord>) -> List<DownloadRecord>) = mutex.withLock {
        val next = transform(_records.value)
        _records.value = next
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(store.parentFile, store.name + ".tmp")
                tmp.writeText(FtJson.encodeToString(serializer, next))
                tmp.renameTo(store)
            }
        }
    }

    private fun load(): List<DownloadRecord> =
        runCatching { FtJson.decodeFromString(serializer, store.readText()) }.getOrDefault(emptyList())

    companion object {
        /** Keep this much free after a download. */
        const val RESERVE_BYTES = 500L * 1024 * 1024
        private const val MAX_NAME = 120
        private val ACTIVE = setOf(DownloadPhase.Queued, DownloadPhase.Running, DownloadPhase.Paused)

        fun fileNameFor(itemId: String, playback: Playback): String {
            val ext = MimeTypes.extension(MimeTypes.forDownload(playback.mimeType, playback.source.container))
            val safe = (itemId + "-" + playback.source.sourceId).replace(Regex("[^A-Za-z0-9_-]"), "_").take(MAX_NAME)
            return "$safe.$ext"
        }

        fun pausedReason(reason: Int): String = when (reason) {
            DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Waiting for Wi-Fi"
            DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Waiting for a connection"
            DownloadManager.PAUSED_WAITING_TO_RETRY -> "Connection lost, retrying"
            else -> "Paused"
        }

        fun failedReason(reason: Int): String = when (reason) {
            DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage"
            DownloadManager.ERROR_DEVICE_NOT_FOUND -> "Storage not available"
            DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "Network error"
            DownloadManager.ERROR_CANNOT_RESUME -> "Couldn't resume; download again"
            in 400..599 -> "Server said $reason; download again"
            else -> "Download failed"
        }
    }
}
