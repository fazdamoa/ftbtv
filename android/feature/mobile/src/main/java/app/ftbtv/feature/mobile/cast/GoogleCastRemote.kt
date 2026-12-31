package app.ftbtv.feature.mobile.cast

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.mediarouter.media.MediaRouteSelector
import app.ftbtv.core.player.CastState
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.CastStateListener
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import com.google.android.gms.cast.framework.CastState as SdkCastState

/**
 * [CastRemote] on the Google Cast SDK (Default Media Receiver). The `CastContext` is created lazily and asynchronously;
 * until then (or forever, without Google Play services) [connection] stays [CastState.Unavailable].
 */
class GoogleCastRemote(context: Context) : CastRemote {
    private val appContext = context.applicationContext

    private val _connection = MutableStateFlow<CastState>(CastState.Unavailable)
    override val connection: StateFlow<CastState> = _connection.asStateFlow()
    private val _player = MutableStateFlow(RemotePlayerState.Idle)
    override val playerState: StateFlow<RemotePlayerState> = _player.asStateFlow()
    private val _attached = MutableStateFlow<RemoteMedia?>(null)
    override val attachedMedia: StateFlow<RemoteMedia?> = _attached.asStateFlow()

    private var castContext: CastContext? = null
    private var session: CastSession? = null
    private val client: RemoteMediaClient? get() = session?.remoteMediaClient

    override val positionMs: Long get() = client?.approximateStreamPosition ?: 0
    override val durationMs: Long get() = client?.streamDuration?.takeIf { it > 0 } ?: 0

    /** For the route chooser dialog. */
    val routeSelector: MediaRouteSelector? get() = castContext?.mergedSelector

    private val clientCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = publishStatus()
        override fun onMetadataUpdated() = publishStatus()
    }

    private val castStateListener = CastStateListener { publishConnection(it) }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(s: CastSession, sessionId: String) = attach(s, resumed = false)
        override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) = attach(s, resumed = true)
        override fun onSessionEnded(s: CastSession, error: Int) = detach()
        override fun onSessionSuspended(s: CastSession, reason: Int) = Unit
        override fun onSessionStarting(s: CastSession) = Unit
        override fun onSessionStartFailed(s: CastSession, error: Int) = Unit
        override fun onSessionEnding(s: CastSession) = Unit
        override fun onSessionResuming(s: CastSession, sessionId: String) = Unit
        override fun onSessionResumeFailed(s: CastSession, error: Int) = Unit
    }

    init {
        try {
            CastContext.getSharedInstance(appContext, ContextCompat.getMainExecutor(appContext))
                .addOnSuccessListener { onCastContext(it) }
                .addOnFailureListener { Log.w(TAG, "Cast unavailable: ${it.message}") }
        } catch (e: Throwable) {
            // No/old Google Play services, or a device without Cast support: stay Unavailable.
            Log.w(TAG, "Cast unavailable: ${e.message}")
        }
    }

    private fun onCastContext(ctx: CastContext) {
        castContext = ctx
        ctx.addCastStateListener(castStateListener)
        ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
        ctx.sessionManager.currentCastSession?.let { attach(it, resumed = true) }
        publishConnection(ctx.castState)
    }

    private fun attach(s: CastSession, resumed: Boolean) {
        if (session !== s) {
            client?.unregisterCallback(clientCallback)
            session = s
            s.remoteMediaClient?.registerCallback(clientCallback)
        }
        publishConnection(castContext?.castState ?: SdkCastState.CONNECTED)
        publishStatus()
        _attached.value = if (resumed) readAttachedMedia() else null
    }

    private fun detach() {
        client?.unregisterCallback(clientCallback)
        session = null
        _attached.value = null
        _player.value = RemotePlayerState.Idle
        publishConnection(castContext?.castState ?: SdkCastState.NOT_CONNECTED)
    }

    private fun publishConnection(sdkState: Int) {
        val name = session?.castDevice?.friendlyName
        _connection.value = when (sdkState) {
            SdkCastState.CONNECTED -> CastState.Connected(name)
            SdkCastState.CONNECTING -> CastState.Connecting(name)
            SdkCastState.NOT_CONNECTED -> CastState.DevicesAvailable
            else -> CastState.NoDevices
        }
    }

    private fun publishStatus() {
        val status = client?.mediaStatus
        _player.value = if (status == null) RemotePlayerState.Idle else map(status.playerState, status.idleReason)
    }

    private fun readAttachedMedia(): RemoteMedia? {
        val info = client?.mediaInfo ?: return null
        val custom = info.customData
        val md = info.metadata
        return RemoteMedia(
            itemId = custom?.optString(KEY_ITEM_ID)?.takeIf { it.isNotEmpty() },
            playSessionId = custom?.optString(KEY_PLAY_SESSION)?.takeIf { it.isNotEmpty() },
            title = md?.getString(MediaMetadata.KEY_TITLE),
            subtitle = md?.getString(MediaMetadata.KEY_SUBTITLE),
            image = md?.images?.firstOrNull()?.url?.toString(),
        )
    }

    override fun load(media: CastMedia) {
        val c = client ?: return
        val metadata = MediaMetadata(if (media.isEpisode) MediaMetadata.MEDIA_TYPE_TV_SHOW else MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, media.title)
            media.subtitle?.let { putString(MediaMetadata.KEY_SUBTITLE, it) }
            media.images.forEach { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(media.url)
            .setContentUrl(media.url)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(media.contentType)
            .setMetadata(metadata)
            .apply { media.durationMs?.takeIf { it > 0 }?.let { setStreamDuration(it) } }
            .setCustomData(JSONObject().put(KEY_ITEM_ID, media.itemId).put(KEY_PLAY_SESSION, media.playSessionId))
            .build()
        _player.value = RemotePlayerState.Loading
        c.load(
            MediaLoadRequestData.Builder()
                .setMediaInfo(info)
                .setAutoplay(true)
                .setCurrentTime(media.startPositionMs)
                .build(),
        ).setResultCallback { result ->
            if (!result.status.isSuccess) {
                Log.w(TAG, "Cast load failed: ${result.status.statusCode}")
                _player.value = RemotePlayerState.Error
            }
        }
    }

    override fun play() { client?.play() }
    override fun pause() { client?.pause() }

    @Suppress("DEPRECATION")
    override fun seekTo(positionMs: Long) { client?.seek(positionMs) }
    override fun stopMedia() { client?.stop() }
    override fun endSession() { castContext?.sessionManager?.endCurrentSession(true) }

    companion object {
        private const val TAG = "ftbtv.cast"
        private const val KEY_ITEM_ID = "itemId"
        private const val KEY_PLAY_SESSION = "playSessionId"

        fun map(playerState: Int, idleReason: Int): RemotePlayerState = when (playerState) {
            MediaStatus.PLAYER_STATE_PLAYING -> RemotePlayerState.Playing
            MediaStatus.PLAYER_STATE_PAUSED -> RemotePlayerState.Paused
            MediaStatus.PLAYER_STATE_BUFFERING -> RemotePlayerState.Buffering
            MediaStatus.PLAYER_STATE_LOADING -> RemotePlayerState.Loading
            MediaStatus.PLAYER_STATE_IDLE -> when (idleReason) {
                MediaStatus.IDLE_REASON_FINISHED -> RemotePlayerState.Ended
                MediaStatus.IDLE_REASON_ERROR -> RemotePlayerState.Error
                // INTERRUPTED = replaced by a new load: not a stop.
                MediaStatus.IDLE_REASON_INTERRUPTED -> RemotePlayerState.Loading
                else -> RemotePlayerState.Idle
            }
            else -> RemotePlayerState.Idle
        }

        /** True when Google Play services is present and up to date (Cast needs it). Never throws. */
        fun isAvailable(context: Context): Boolean = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)
    }
}
