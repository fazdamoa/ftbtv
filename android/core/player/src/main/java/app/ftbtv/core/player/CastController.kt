package app.ftbtv.core.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface CastState {
    /** No Cast support on this device/build (TV, or the no-op default). */
    data object Unavailable : CastState
    data object NoDevices : CastState
    data object DevicesAvailable : CastState
    data class Connecting(val deviceName: String?) : CastState
    data class Connected(val deviceName: String?, val itemId: String? = null) : CastState
}

/**
 * Playing on a Chromecast, as the shared code sees it. Implementations call `POST /v1/play` with `purpose = cast`
 * (the server then picks a Chromecast-compatible source) and load `streamUrl`/`mimeType` on the receiver.
 * [NoOp] is the default everywhere until the phone UI sets one on the AppContainer.
 */
interface CastController {
    val state: StateFlow<CastState>
    fun castItem(itemId: String, startPositionMs: Long? = null, sourceId: String? = null)
    fun pause()
    fun resume()
    fun seekTo(positionMs: Long)
    fun stopCasting()

    object NoOp : CastController {
        private val s = MutableStateFlow<CastState>(CastState.Unavailable)
        override val state: StateFlow<CastState> = s.asStateFlow()
        override fun castItem(itemId: String, startPositionMs: Long?, sourceId: String?) = Unit
        override fun pause() = Unit
        override fun resume() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun stopCasting() = Unit
    }
}
