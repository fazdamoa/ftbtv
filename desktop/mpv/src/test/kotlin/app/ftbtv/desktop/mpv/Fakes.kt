package app.ftbtv.desktop.mpv

import app.ftbtv.core.player.EngineState
import app.ftbtv.core.player.PlaybackFailure
import app.ftbtv.core.player.PlayerEngine
import app.ftbtv.core.player.TrackLists
import app.ftbtv.desktop.mpv.binding.MpvClient
import app.ftbtv.desktop.mpv.binding.MpvEvent
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Marker for tests that need a real libmpv (run with FTBTV_MPV_IT=1). */
interface MpvIntegration

/** Records everything the engine asks of libmpv; tests feed events with [emit]. */
class FakeMpvClient : MpvClient {
    val options = CopyOnWriteArrayList<Pair<String, String>>()
    val properties = CopyOnWriteArrayList<Pair<String, String>>()
    val commands = CopyOnWriteArrayList<List<String>>()
    val asyncTags = CopyOnWriteArrayList<Long>()
    val observed = CopyOnWriteArrayList<String>()
    var initialized = false
    var destroyed = false
    var unknownOptions = setOf<String>()
    var trackListJson: String? = null
    private val events = LinkedBlockingQueue<MpvEvent>()

    fun emit(vararg e: MpvEvent) = e.forEach { events.put(it) }

    /** Commands sent with commandAsync, plus "set" commands flattened as ["set", name, value]. */
    fun commandNames() = commands.map { it.first() }
    /** The last value set at runtime with an async `set` command. */
    fun lastSet(name: String): String? = commands.lastOrNull { it.size == 3 && it[0] == "set" && it[1] == name }?.get(2)
    fun lastProperty(name: String): String? = properties.lastOrNull { it.first == name }?.second

    override fun setOption(name: String, value: String): Int {
        if (name in unknownOptions) return -5
        options += name to value
        return 0
    }

    override fun initialize(): Int {
        initialized = true
        return 0
    }

    override fun setProperty(name: String, value: String): Int {
        if (name in unknownOptions) return -8
        properties += name to value
        return 0
    }

    override fun getPropertyString(name: String): String? = if (name == "track-list") trackListJson else null
    override fun getDouble(name: String): Double? = null
    override fun getFlag(name: String): Boolean? = null

    override fun command(vararg args: String): Int {
        commands += args.toList()
        return 0
    }

    override fun commandAsync(replyUserdata: Long, vararg args: String): Int {
        commands += args.toList()
        asyncTags += replyUserdata
        return 0
    }

    override fun observe(replyUserdata: Long, name: String, format: Int): Int {
        observed += name
        return 0
    }

    override fun requestLogMessages(minLevel: String) = 0

    override fun waitEvent(timeoutSeconds: Double): MpvEvent = events.take()

    override fun wakeup() {
        events.put(MpvEvent.None)
    }

    override fun destroy() {
        destroyed = true
    }

    override fun errorString(error: Int) = "error $error"
}

/** The "main thread": runnables posted by the engine wait here until the test runs them. */
class TestMain : Executor {
    private val queue = LinkedBlockingQueue<Runnable>()
    override fun execute(command: Runnable) = queue.put(command)

    /** Runs posted runnables until none arrives for [quietMs]. */
    fun drain(quietMs: Long = 150) {
        while (true) {
            val r = queue.poll(quietMs, TimeUnit.MILLISECONDS) ?: return
            r.run()
        }
    }
}

class RecordingListener : PlayerEngine.Listener {
    val states = CopyOnWriteArrayList<EngineState>()
    val playing = CopyOnWriteArrayList<Boolean>()
    val errors = CopyOnWriteArrayList<PlaybackFailure>()
    val tracks = CopyOnWriteArrayList<TrackLists>()
    val log = CopyOnWriteArrayList<String>()
    override fun onStateChanged(state: EngineState) { states += state; log += "state:$state" }
    override fun onIsPlayingChanged(isPlaying: Boolean) { playing += isPlaying; log += "playing:$isPlaying" }
    override fun onError(failure: PlaybackFailure) { errors += failure; log += "error:${failure.httpStatus}" }
    override fun onTracksChanged(tracks: TrackLists) { this.tracks += tracks }
}
