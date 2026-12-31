package app.ftbtv.desktop.mpv.binding

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.util.concurrent.atomic.AtomicBoolean

/** A decoded libmpv event (only what [app.ftbtv.desktop.mpv.MpvEngine] needs). */
sealed interface MpvEvent {
    data object None : MpvEvent
    data object Shutdown : MpvEvent
    data object FileLoaded : MpvEvent
    data object PlaybackRestart : MpvEvent
    data object Seek : MpvEvent
    data object VideoReconfig : MpvEvent
    data object AudioReconfig : MpvEvent
    data object QueueOverflow : MpvEvent
    data class StartFile(val playlistEntryId: Long) : MpvEvent

    /** [reason] is one of MpvC.END_*; [error] an mpv_error (< 0) when reason is END_ERROR. */
    data class EndFile(val reason: Int, val error: Int, val playlistEntryId: Long) : MpvEvent

    /** [value] is a String, Boolean, Long or Double depending on the observed format; null if unavailable. */
    data class PropertyChange(val replyUserdata: Long, val name: String, val value: Any?) : MpvEvent
    data class CommandReply(val replyUserdata: Long, val error: Int) : MpvEvent
    data class LogMessage(val prefix: String, val level: String, val text: String) : MpvEvent
    data class Other(val id: Int) : MpvEvent
}

/**
 * The libmpv operations the engine uses, behind an interface so the engine is unit-testable with a fake.
 * Return values are mpv_error codes (>= 0 success).
 */
interface MpvClient {
    fun setOption(name: String, value: String): Int
    fun initialize(): Int
    fun setProperty(name: String, value: String): Int
    fun getPropertyString(name: String): String?
    fun getDouble(name: String): Double?
    fun getFlag(name: String): Boolean?
    fun command(vararg args: String): Int
    fun commandAsync(replyUserdata: Long, vararg args: String): Int
    fun observe(replyUserdata: Long, name: String, format: Int): Int
    fun requestLogMessages(minLevel: String): Int

    /** Blocks up to [timeoutSeconds] (negative = forever). Only the event thread calls this. */
    fun waitEvent(timeoutSeconds: Double): MpvEvent

    /** Makes a blocked [waitEvent] return [MpvEvent.None]. */
    fun wakeup()

    /** Shuts the core down and frees the handle (blocks until the VO/AO are gone). Idempotent. */
    fun destroy()

    fun errorString(error: Int): String
}

/** [MpvClient] over the real libmpv. */
class JnaMpvClient private constructor(private val lib: LibMpv, private val ctx: Pointer) : MpvClient {

    private val destroyed = AtomicBoolean(false)
    private val ptrSize = Native.POINTER_SIZE.toLong()

    companion object {
        /** Loads libmpv ([LibMpvLoader]) and creates an uninitialized handle. */
        fun create(lib: LibMpv = LibMpvLoader.load()): JnaMpvClient {
            CLocale.ensureNumericC()
            val ctx = lib.mpv_create() ?: error("mpv_create failed (out of memory, or a non-C LC_NUMERIC locale)")
            return JnaMpvClient(lib, ctx)
        }
    }

    private inline fun <T> alive(default: T, block: () -> T): T = if (destroyed.get()) default else block()

    override fun setOption(name: String, value: String) = alive(-3) { lib.mpv_set_option_string(ctx, name, value) }
    override fun initialize() = alive(-3) { lib.mpv_initialize(ctx) }
    override fun setProperty(name: String, value: String) = alive(-3) { lib.mpv_set_property_string(ctx, name, value) }

    override fun getPropertyString(name: String): String? = alive(null) {
        val p = lib.mpv_get_property_string(ctx, name) ?: return@alive null
        try { p.getString(0, "UTF-8") } finally { lib.mpv_free(p) }
    }

    override fun getDouble(name: String): Double? = alive(null) {
        val mem = Memory(8)
        if (lib.mpv_get_property(ctx, name, MpvC.FORMAT_DOUBLE, mem) >= 0) mem.getDouble(0) else null
    }

    override fun getFlag(name: String): Boolean? = alive(null) {
        val mem = Memory(4)
        if (lib.mpv_get_property(ctx, name, MpvC.FORMAT_FLAG, mem) >= 0) mem.getInt(0) != 0 else null
    }

    override fun command(vararg args: String) = alive(-3) { lib.mpv_command(ctx, arrayOf(*args)) }
    override fun commandAsync(replyUserdata: Long, vararg args: String) = alive(-3) { lib.mpv_command_async(ctx, replyUserdata, arrayOf(*args)) }
    override fun observe(replyUserdata: Long, name: String, format: Int) = alive(-3) { lib.mpv_observe_property(ctx, replyUserdata, name, format) }
    override fun requestLogMessages(minLevel: String) = alive(-3) { lib.mpv_request_log_messages(ctx, minLevel) }

    override fun waitEvent(timeoutSeconds: Double): MpvEvent = alive(MpvEvent.Shutdown) { decode(lib.mpv_wait_event(ctx, timeoutSeconds)) }

    override fun wakeup() = alive(Unit) { lib.mpv_wakeup(ctx) }

    override fun destroy() {
        if (destroyed.compareAndSet(false, true)) lib.mpv_terminate_destroy(ctx)
    }

    override fun errorString(error: Int): String = lib.mpv_error_string(error) ?: "mpv error $error"

    /**
     * mpv_event { int event_id; int error; uint64 reply_userdata; void *data } (24 bytes on 64-bit, 16 + padding on
     * 32-bit: data sits at 8 + 8). Payload layouts are documented next to each case.
     */
    private fun decode(e: Pointer): MpvEvent {
        val id = e.getInt(0)
        val error = e.getInt(4)
        val userdata = e.getLong(8)
        val data: Pointer? = e.getPointer(16)
        return when (id) {
            MpvC.EVENT_NONE -> MpvEvent.None
            MpvC.EVENT_SHUTDOWN -> MpvEvent.Shutdown
            MpvC.EVENT_FILE_LOADED -> MpvEvent.FileLoaded
            MpvC.EVENT_PLAYBACK_RESTART -> MpvEvent.PlaybackRestart
            MpvC.EVENT_SEEK -> MpvEvent.Seek
            MpvC.EVENT_VIDEO_RECONFIG -> MpvEvent.VideoReconfig
            MpvC.EVENT_AUDIO_RECONFIG -> MpvEvent.AudioReconfig
            MpvC.EVENT_QUEUE_OVERFLOW -> MpvEvent.QueueOverflow
            // mpv_event_start_file { int64 playlist_entry_id }
            MpvC.EVENT_START_FILE -> MpvEvent.StartFile(data?.getLong(0) ?: 0)
            // mpv_event_end_file { int reason; int error; int64 playlist_entry_id; ... }
            MpvC.EVENT_END_FILE -> MpvEvent.EndFile(data?.getInt(0) ?: MpvC.END_STOP, data?.getInt(4) ?: 0, data?.getLong(8) ?: 0)
            MpvC.EVENT_COMMAND_REPLY -> MpvEvent.CommandReply(userdata, error)
            // mpv_event_property { const char *name; mpv_format format; void *data }
            MpvC.EVENT_PROPERTY_CHANGE -> {
                if (data == null) return MpvEvent.Other(id)
                val name = data.getPointer(0)?.getString(0, "UTF-8").orEmpty()
                val format = data.getInt(ptrSize)
                val value: Pointer? = data.getPointer(2 * ptrSize)
                val decoded: Any? = if (value == null) null else when (format) {
                    MpvC.FORMAT_STRING -> value.getPointer(0)?.getString(0, "UTF-8")
                    MpvC.FORMAT_FLAG -> value.getInt(0) != 0
                    MpvC.FORMAT_INT64 -> value.getLong(0)
                    MpvC.FORMAT_DOUBLE -> value.getDouble(0)
                    else -> null
                }
                MpvEvent.PropertyChange(userdata, name, decoded)
            }
            // mpv_event_log_message { const char *prefix; const char *level; const char *text; mpv_log_level log_level }
            MpvC.EVENT_LOG_MESSAGE -> {
                if (data == null) return MpvEvent.Other(id)
                MpvEvent.LogMessage(
                    data.getPointer(0)?.getString(0, "UTF-8").orEmpty(),
                    data.getPointer(ptrSize)?.getString(0, "UTF-8").orEmpty(),
                    data.getPointer(2 * ptrSize)?.getString(0, "UTF-8").orEmpty().trimEnd(),
                )
            }
            else -> MpvEvent.Other(id)
        }
    }
}
