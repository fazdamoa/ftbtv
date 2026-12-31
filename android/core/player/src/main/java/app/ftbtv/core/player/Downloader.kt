package app.ftbtv.core.player

import app.ftbtv.core.data.api.ApiError
import app.ftbtv.core.data.api.ApiException
import app.ftbtv.core.data.api.ErrorType
import app.ftbtv.core.data.downloads.DownloadRecord
import app.ftbtv.core.data.downloads.DownloadRepository
import app.ftbtv.core.data.repo.PlaybackRepository
import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.JobStatus
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.ProgressEvent
import app.ftbtv.core.model.Quality
import app.ftbtv.core.model.SourceInfo
import kotlinx.coroutines.delay

/** What to download: highest resolution (null = the screen's) and biggest file (0 = no limit). */
data class DownloadLimits(val maxHeight: Int? = 1080, val maxSizeGb: Int = 10) {
    val label: String
        get() = listOf(maxHeight?.let { "${it}p" } ?: "Best for this screen", if (maxSizeGb > 0) "up to $maxSizeGb GB" else "any size")
            .joinToString(" · ")

    /** The phone's own profile, capped: the server only offers files this phone can play that fit the limits. */
    fun apply(base: DeviceProfile): DeviceProfile {
        val long = maxOf(base.maxWidth, base.maxHeight)
        val short = minOf(base.maxWidth, base.maxHeight)
        val (w, h) = maxHeight?.let { cap -> minOf(long, cap * 16 / 9) to minOf(short, cap) } ?: (long to short)
        return base.copy(
            maxWidth = w,
            maxHeight = h,
            maxSizeBytes = maxSizeGb.takeIf { it > 0 }?.let { it * 1_000_000_000L },
            quality = Quality.Best,
        )
    }

    companion object {
        val HEIGHTS = listOf(720, 1080, null)
        val SIZES_GB = listOf(2, 5, 10, 20, 50, 0)
        fun from(s: AppSettings) = DownloadLimits(s.downloadMaxHeight, s.downloadMaxSizeGb)
    }
}

/** Starts downloads (`POST /v1/play` purpose=download, then DownloadManager) and syncs offline progress. */
class Downloader(
    private val repo: PlaybackRepository,
    private val downloads: DownloadRepository,
    private val deviceProfile: suspend () -> DeviceProfile,
    private val settings: () -> AppSettings,
) {
    suspend fun sources(itemId: String, limits: DownloadLimits): List<SourceInfo> =
        repo.sources(itemId, limits.apply(deviceProfile()), PlayPurpose.Download)

    /**
     * Resolves the best release within [limits] (or [sourceId]) and enqueues it. If the server is still
     * searching/adding (202), [onWaiting] gets the job while this polls, for up to [maxWaitMs].
     */
    suspend fun start(
        itemId: String,
        limits: DownloadLimits,
        sourceId: String? = null,
        onWaiting: (Job) -> Unit = {},
        maxWaitMs: Long = 5 * 60_000,
    ): DownloadRecord {
        val profile = limits.apply(deviceProfile())
        var waited = 0L
        repeat(6) {
            when (val r = repo.play(itemId, profile, PlayPurpose.Download, sourceId)) {
                is PlayResult.Ready -> return downloads.enqueue(r.playback, settings().downloadWifiOnly)
                is PlayResult.Pending -> {
                    var job = r.pending.job
                    val poll = r.pending.pollAfterMs.coerceIn(500, 10_000)
                    onWaiting(job)
                    while (!job.status.isTerminal) {
                        if (waited >= maxWaitMs) throw ApiException(ApiError(ErrorType.NoSource, detail = "Still preparing this download. Try again in a few minutes."))
                        delay(poll)
                        waited += poll
                        job = repo.job(job.jobId)
                        onWaiting(job)
                    }
                    if (job.status == JobStatus.Failed) {
                        throw ApiException(ApiError(ErrorType.NoSource, detail = job.message ?: "Couldn't find a release to download."))
                    }
                }
            }
        }
        throw ApiException(ApiError(ErrorType.NoSource, detail = "The server kept saying the download wasn't ready."))
    }

    /** Sends positions played offline (newest per item). Call when the app is likely online. */
    suspend fun syncOfflineProgress() {
        for (r in downloads.unsynced()) {
            val event = ProgressEvent.entries.firstOrNull { it.name == r.unsyncedEvent } ?: ProgressEvent.Stop
            val duration = r.durationMs ?: 0
            if (runCatching { repo.reportProgress(r.itemId, null, r.positionMs, duration, event) }.isSuccess) {
                downloads.markSynced(r.itemId)
            }
        }
    }
}
