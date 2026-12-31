package app.ftbtv.core.data.repo

import app.ftbtv.core.data.api.FtbtvApi
import app.ftbtv.core.model.DeviceProfile
import app.ftbtv.core.model.Job
import app.ftbtv.core.model.PlayPurpose
import app.ftbtv.core.model.PlayRequest
import app.ftbtv.core.model.PlayResult
import app.ftbtv.core.model.ProgressEvent
import app.ftbtv.core.model.ProgressRequest
import app.ftbtv.core.model.SourceInfo
import app.ftbtv.core.model.SourcesRequest

class PlaybackRepository(
    private val api: FtbtvApi,
    private val changes: DataChanges,
) {
    suspend fun play(
        itemId: String,
        device: DeviceProfile,
        purpose: PlayPurpose = PlayPurpose.Local,
        sourceId: String? = null,
        excludeSourceIds: List<String> = emptyList(),
    ): PlayResult = api.play(PlayRequest(itemId, device, purpose, sourceId, excludeSourceIds.takeIf { it.isNotEmpty() }))

    /** Warm up [itemId] (e.g. the next episode) so starting it later is instant. Never throws. */
    suspend fun prepare(itemId: String, device: DeviceProfile, purpose: PlayPurpose = PlayPurpose.Local) {
        runCatching { api.prepare(PlayRequest(itemId, device, purpose)) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }

    suspend fun sources(itemId: String, device: DeviceProfile, purpose: PlayPurpose = PlayPurpose.Local): List<SourceInfo> =
        api.sources(itemId, SourcesRequest(device, purpose)).sources

    /** Server-side resume position for [itemId] (0 when watched), for offline-capable local playback. */
    suspend fun resumePosition(itemId: String): Long? =
        api.item(itemId).progress?.let { if (it.watched) 0L else it.positionMs }

    suspend fun job(jobId: String): Job = api.job(jobId)
    suspend fun requests(): List<Job> = api.requests()

    suspend fun createRequest(itemId: String): Job =
        api.createRequest(itemId).also { changes.emit(DataChange.RequestCreated(itemId)) }

    suspend fun reportProgress(itemId: String, playSessionId: String?, positionMs: Long, durationMs: Long, event: ProgressEvent) {
        api.progress(ProgressRequest(itemId, playSessionId, positionMs.coerceAtLeast(0), durationMs.coerceAtLeast(0), event))
        if (event == ProgressEvent.Stop || event == ProgressEvent.End || event == ProgressEvent.Pause) {
            changes.emit(DataChange.ProgressSaved(itemId))
        }
    }
}
