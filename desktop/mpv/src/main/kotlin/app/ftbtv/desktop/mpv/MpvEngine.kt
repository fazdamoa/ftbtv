package app.ftbtv.desktop.mpv

import androidx.media3.common.Player
import app.ftbtv.core.data.io.LogRedactor
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.player.EngineState
import app.ftbtv.core.player.ExternalSubtitle
import app.ftbtv.core.player.LoadRequest
import app.ftbtv.core.player.PlaybackFailure
import app.ftbtv.core.player.PlayerEngine
import app.ftbtv.core.player.TrackLists
import app.ftbtv.desktop.mpv.binding.JnaMpvClient
import app.ftbtv.desktop.mpv.binding.MpvC
import app.ftbtv.desktop.mpv.binding.MpvClient
import app.ftbtv.desktop.mpv.binding.MpvEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import java.util.logging.Logger
import javax.swing.SwingUtilities

/** Volume as mpv reports it (0..100) and mute. */
data class MpvVolume(val volume: Int = 100, val muted: Boolean = false)

/** Where mpv's log lines go. */
fun interface MpvLogger {
    fun log(level: String, prefix: String, text: String)

    companion object {
        private val jul = Logger.getLogger("ftbtv.mpv")

        /** java.util.logging "ftbtv.mpv": error/fatal → SEVERE, warn → WARNING, the rest → FINE. */
        val Default = MpvLogger { level, prefix, text ->
            val l = when (level) {
                "fatal", "error" -> Level.SEVERE
                "warn" -> Level.WARNING
                else -> Level.FINE
            }
            jul.log(l, "[$prefix] $text")
        }
    }
}

/**
 * [PlayerEngine] on libmpv, for the desktop app.
 *
 * Threading: like the Android engine, every public method must be called on the main (Swing EDT) thread, and
 * [PlayerEngine.Listener] callbacks arrive there ([mainExecutor]). A dedicated daemon thread runs `mpv_wait_event`;
 * position/duration/cache are kept in atomics written by that thread (cheap to read, no EDT traffic per frame), every
 * other event is posted to [mainExecutor]. libmpv calls made from the EDT are the non-blocking kind (`*_async`
 * commands, property sets), so a slow network never freezes the UI.
 *
 * Video: mpv renders into a host window ([attachVideo], `wid`), which must be known before `mpv_initialize`; until
 * then load/seek/etc. are queued. [MpvSettings.output] = Headless initializes at once with `vo=null ao=null` (tests).
 * The Compose host is [app.ftbtv.desktop.mpv.video.MpvVideoWindow].
 *
 * Errors: mpv can't tell us the HTTP status of `/s/<token>`, so on a failed open or a mid-stream failure the URL is
 * probed with [prober]: 404/410/403 are reported as [PlaybackFailure.httpStatus] (the controller re-resolves); a URL
 * that still answers 2xx/3xx means a transient failure (dropped connection, CDN link expired mid-file), and the engine
 * reloads the same URL at the same position itself (at most [MAX_RECOVERIES] times per load). Side-loaded subtitles
 * that fail are reported with [PlaybackFailure.subtitleUrl].
 */
class MpvEngine(
    val settings: MpvSettings = MpvSettings(),
    private val prober: StreamProber = OkHttpStreamProber(userAgent = "ftbtv-windows/${settings.appVersion}"),
    clientFactory: () -> MpvClient = { JnaMpvClient.create() },
    private val mainExecutor: Executor = Executor { SwingUtilities.invokeLater(it) },
    private val ioExecutor: Executor = DEFAULT_IO,
    logger: MpvLogger = MpvLogger.Default,
) : PlayerEngine, Player {

    /** mpv logs the addresses it opens, and those contain tokens. */
    private val logger = MpvLogger { level, prefix, text -> logger.log(level, prefix, LogRedactor.redact(text)) }

    // ---- libmpv handle / lifecycle ----

    private var client: MpvClient? = null

    /** Why libmpv couldn't start (missing DLL, init failure); reported on [load]. */
    var startupError: Throwable? = null
        private set

    /**
     * False when this libmpv has no Lua (no `osc` option): [MpvSettings.builtInControls] would then show no controls at
     * all, so the UI should fall back to the overlay (or tell the user).
     */
    var oscAvailable = true
        private set

    private var initialized = false
    private val pending = mutableListOf<(MpvClient) -> Unit>()
    private var eventThread: Thread? = null

    @Volatile private var stopping = false

    @Volatile private var released = false

    // ---- written by the event thread, read anywhere ----

    private val position = AtomicLong(0)
    private val duration = AtomicLong(0)
    private val cacheEnd = AtomicLong(0)

    /** False between [load] and the new file's FILE_LOADED, so late time-pos values of the old file are dropped. */
    @Volatile private var positionsLive = false

    /** Last "HTTP error NNN" mpv/ffmpeg logged, used when the probe can't reach the URL. */
    @Volatile private var loggedHttpStatus: Int? = null

    // ---- main-thread state ----

    private var listener: PlayerEngine.Listener? = null
    private var current: LoadRequest? = null
    private var generation = 0L
    private var activeEntryId = 0L
    private var fileLoaded = false
    private var restarted = false
    private var stopped = true
    private var errored = false
    private var failing = false
    private var paused = false
    private var pausedForCache = false
    private var seeking = false
    private var eof = false
    private var recoveries = 0
    private var pendingSeekMs: Long? = null
    private var lastState = EngineState.Idle
    private var lastPlaying = false

    private var rawTracks: List<MpvTrack> = emptyList()
    private var trackLists = TrackLists()

    /** Side-loaded subtitles requested for the current file (url → subtitle) and which ones mpv has accepted. */
    private var externals: List<ExternalSubtitle> = emptyList()
    private val attachedUrls = mutableSetOf<String>()
    private val subRequests = mutableMapOf<Long, Pair<Long, ExternalSubtitle>>()
    private var subSeq = 0L

    /** aid/sid to restore after a recovery reload (same file ⇒ same ids). */
    private var restoreAid: String? = null
    private var restoreSid: String? = null

    private val _volume = MutableStateFlow(MpvVolume(settings.volume))

    /** mpv's volume/mute (observed), for the overlay's volume control. */
    val volume: StateFlow<MpvVolume> = _volume.asStateFlow()

    private val _mpvFullscreen = MutableStateFlow(false)

    /** mpv's own `fullscreen` property: toggled by the OSC / `f` / double-click in built-in-controls mode. */
    val mpvFullscreen: StateFlow<Boolean> = _mpvFullscreen.asStateFlow()

    private val _shutdown = MutableStateFlow(false)

    /** True once the mpv core has gone away (released, or quit on its own). */
    val isShutdown: StateFlow<Boolean> = _shutdown.asStateFlow()

    init {
        try {
            val c = clientFactory()
            client = c
            for (o in MpvOptions.initial(settings)) {
                val r = setOption(c, o, preInit = true)
                // `osc` (and `ytdl`) only exist in builds with Lua; the shinchiro Windows builds have it.
                if (o.name == "osc" && r < 0) oscAvailable = false
            }
            if (settings.output == MpvVideoOutput.Headless) initialize(c)
        } catch (t: Throwable) {
            startupError = t
            logger.log("error", "ftbtv", "libmpv unavailable: ${t.message}")
        }
    }

    /** True when libmpv loaded and (for embedded output) is waiting for, or has, a window. */
    val isAvailable: Boolean get() = startupError == null && client != null

    /**
     * Gives mpv the native window to draw into (HWND on Windows, X11 window id on Linux) and starts it. Call once,
     * on the EDT, after the host canvas is displayable. Later calls are ignored (mpv can't move to another window).
     */
    fun attachVideo(windowId: Long) {
        val c = client ?: return
        if (released || initialized) return
        c.setOption("wid", windowId.toString())
        initialize(c)
    }

    private fun initialize(c: MpvClient) {
        val r = c.initialize()
        if (r < 0) {
            startupError = IllegalStateException("mpv_initialize failed: ${c.errorString(r)}")
            logger.log("error", "ftbtv", startupError!!.message!!)
            current?.let { emitStartupError() }
            return
        }
        initialized = true
        c.requestLogMessages(settings.logLevel)
        OBSERVED.forEach { (id, p) -> c.observe(id, p.first, p.second) }
        eventThread = Thread({ eventLoop(c) }, "mpv-events").apply { isDaemon = true; start() }
        val queued = pending.toList()
        pending.clear()
        queued.forEach { it(c) }
    }

    private fun exec(block: (MpvClient) -> Unit) {
        val c = client ?: return
        if (released) return
        if (initialized) block(c) else pending += block
    }

    private fun setOption(c: MpvClient, o: MpvOption, preInit: Boolean): Int {
        var r = if (preInit) c.setOption(o.name, o.value) else c.setProperty(o.name, o.value)
        if (r == MpvC.ERROR_OPTION_NOT_FOUND || r == MpvC.ERROR_PROPERTY_NOT_FOUND) {
            o.fallbackName?.let { r = if (preInit) c.setOption(it, o.value) else c.setProperty(it, o.value) }
        }
        if (r < 0) logger.log("v", "ftbtv", "option ${o.name}=${o.value}: ${c.errorString(r)}")
        return r
    }

    private fun setAsync(c: MpvClient, name: String, value: String) {
        c.commandAsync(REPLY_IGNORE, "set", name, value)
    }

    // ---- PlayerEngine ----

    /** This engine itself: the UI gets it back as `playerViewModel.player as? MpvEngine` for [app.ftbtv.desktop.mpv.video.MpvVideoWindow]. */
    override val player: Player get() = this
    override val positionMs: Long get() = position.get()
    override val durationMs: Long get() = duration.get()
    override val bufferedPositionMs: Long get() = maxOf(cacheEnd.get(), position.get())
    override val isPlaying: Boolean get() = lastPlaying

    override fun setListener(listener: PlayerEngine.Listener?) {
        this.listener = listener
    }

    override fun load(request: LoadRequest) {
        if (released) return
        recoveries = 0
        restoreAid = null
        restoreSid = null
        loadInternal(request)
    }

    private fun loadInternal(request: LoadRequest) {
        generation++
        current = request
        externals = request.externalSubtitles
        attachedUrls.clear()
        subRequests.clear()
        fileLoaded = false
        restarted = false
        stopped = false
        errored = false
        failing = false
        paused = false
        pausedForCache = false
        seeking = false
        eof = false
        pendingSeekMs = null
        loggedHttpStatus = null
        positionsLive = false
        position.set(request.startPositionMs.coerceAtLeast(0))
        duration.set(0)
        cacheEnd.set(0)
        rawTracks = emptyList()
        trackLists = TrackLists()
        listener?.onTracksChanged(trackLists)
        if (startupError != null) {
            emitStartupError()
            return
        }
        if (!mayOpen(request.url)) {
            exec { it.commandAsync(REPLY_IGNORE, "stop") }
            emitError("The server sent a video address this app doesn't open.")
            return
        }
        val gen = generation
        val aid = restoreAid
        val sid = restoreSid
        exec { c ->
            MpvOptions.network(request.url).forEach { setOption(c, it, preInit = false) }
            for (o in MpvOptions.trackSelection(request.tracks)) {
                val value = when (o.name) {
                    "aid" -> aid ?: o.value
                    "sid" -> sid ?: o.value
                    else -> o.value
                }
                setOption(c, o.copy(value = value), preInit = false)
            }
            val start = request.startPositionMs.coerceAtLeast(0)
            c.setProperty("start", if (start > 0) seconds(start) else "none")
            c.setProperty("pause", "no")
            c.setProperty("force-media-title", listOfNotNull(request.title, request.subtitle).joinToString(" · "))
            c.commandAsync(REPLY_LOADFILE + gen, "loadfile", request.url, "replace")
        }
        updateState()
    }

    private fun emitStartupError() {
        emitError("Couldn't start the video player (libmpv): ${startupError?.message ?: "unknown error"}", startupError)
    }

    private fun emitError(message: String, cause: Throwable? = null) {
        val gen = generation
        mainExecutor.execute {
            if (gen != generation) return@execute
            errored = true
            listener?.onError(PlaybackFailure(null, message, cause))
            updateState()
        }
    }

    override fun play() {
        if (released) return
        val req = current ?: return
        if ((stopped || errored) && startupError == null) {
            loadInternal(req.copy(startPositionMs = position.get(), selectExternalId = selectedExternalId()))
            return
        }
        exec { setAsync(it, "pause", "no") }
    }

    override fun pause() {
        exec { setAsync(it, "pause", "yes") }
    }

    override fun seekTo(positionMs: Long) {
        if (released || current == null) return
        val ms = positionMs.coerceAtLeast(0)
        position.set(ms)
        if (!fileLoaded) {
            pendingSeekMs = ms
            current = current?.copy(startPositionMs = ms)
            return
        }
        exec { it.commandAsync(REPLY_IGNORE, "seek", seconds(ms), "absolute") }
    }

    override fun stop() {
        if (released) return
        generation++
        stopped = true
        fileLoaded = false
        failing = false
        positionsLive = false
        exec { it.commandAsync(REPLY_IGNORE, "stop") }
        updateState()
    }

    override fun release() {
        if (released) return
        released = true
        listener = null
        stopping = true
        val c = client
        client = null
        pending.clear()
        _shutdown.value = true
        if (c != null) {
            c.wakeup()
            eventThread?.join(2_000)
            c.destroy() // blocks until the VO/AO are gone, so the host window may be disposed afterwards
        }
    }

    override fun tracks(): TrackLists = trackLists

    override fun selectAudio(trackId: String) {
        val id = MpvTracks.parseId(trackId, 'a') ?: return
        exec { setAsync(it, "aid", id.toString()) }
    }

    override fun selectSubtitle(trackId: String?) {
        if (trackId == null) {
            exec { setAsync(it, "sid", "no") }
            return
        }
        val id = MpvTracks.parseId(trackId, 's') ?: return
        exec { setAsync(it, "sid", id.toString()) }
    }

    /**
     * mpv adds/removes subtitle files on the running file (`sub-add`/`sub-remove`), so unlike ExoPlayer nothing is
     * re-prepared and [positionMs] is not needed. Before the file is open the list is just remembered.
     */
    override fun attachSubtitles(subtitles: List<ExternalSubtitle>, selectId: String?, positionMs: Long) {
        val req = current ?: return
        current = req.copy(externalSubtitles = subtitles, selectExternalId = selectId)
        externals = subtitles
        if (!fileLoaded) return
        syncExternalSubtitles(selectId)
        trackLists = MpvTracks.toTrackLists(rawTracks, externals)
        listener?.onTracksChanged(trackLists)
    }

    override fun setSubtitleDelayMs(delayMs: Long) {
        val c = client ?: return
        val v = seconds(delayMs)
        if (initialized) setAsync(c, "sub-delay", v) else c.setOption("sub-delay", v)
    }

    // ---- Extra controls for the desktop UI ----

    fun setVolume(percent: Int) = exec { setAsync(it, "volume", percent.coerceIn(0, 100).toString()) }
    fun setMuted(muted: Boolean) = exec { setAsync(it, "mute", if (muted) "yes" else "no") }
    fun toggleMute() = setMuted(!_volume.value.muted)

    /** Live subtitle restyle (Settings → Subtitle appearance while playing). */
    fun applySubtitleStyle(style: SubtitleStyle) = exec { c -> MpvOptions.subtitleStyle(style).forEach { setOption(c, it, preInit = false) } }

    fun setAudioPassthrough(on: Boolean) = exec { c -> MpvOptions.audio(on).forEach { setOption(c, it, preInit = false) } }

    /** Built-in-controls mode: forward a key (mpv key name, e.g. "SPACE", "LEFT", "Ctrl+s") to mpv's input system. */
    fun keypress(mpvKey: String) = exec { it.commandAsync(REPLY_IGNORE, "keypress", mpvKey) }

    /** Keeps mpv's `fullscreen` property in step with the host window (the OSC's fullscreen button reflects it). */
    fun syncFullscreen(fullscreen: Boolean) {
        if (_mpvFullscreen.value == fullscreen) return
        _mpvFullscreen.value = fullscreen
        exec { setAsync(it, "fullscreen", if (fullscreen) "yes" else "no") }
    }

    /** Runs an arbitrary mpv command (escape hatch for the UI, e.g. "cycle", "sub-step"). */
    fun command(vararg args: String) = exec { it.commandAsync(REPLY_IGNORE, *args) }

    // ---- Event thread ----

    private fun eventLoop(c: MpvClient) {
        while (!stopping) {
            val ev = try {
                c.waitEvent(-1.0)
            } catch (t: Throwable) {
                logger.log("error", "ftbtv", "mpv_wait_event: ${t.message}")
                break
            }
            if (stopping) break
            when (ev) {
                MpvEvent.None -> Unit
                MpvEvent.Shutdown -> {
                    post { onShutdown() }
                    break
                }
                is MpvEvent.FileLoaded -> {
                    positionsLive = true
                    post { onFileLoaded() }
                }
                is MpvEvent.PropertyChange -> when (ev.replyUserdata) {
                    OBS_TIME_POS -> if (positionsLive) (ev.value as? Double)?.let { position.set(ms(it)) }
                    OBS_DURATION -> if (positionsLive) duration.set((ev.value as? Double)?.let(::ms) ?: 0)
                    OBS_CACHE_TIME -> if (positionsLive) cacheEnd.set((ev.value as? Double)?.let(::ms) ?: 0)
                    else -> post { onProperty(ev) }
                }
                is MpvEvent.LogMessage -> {
                    HTTP_ERROR.find(ev.text)?.let { m -> loggedHttpStatus = m.groupValues[1].toIntOrNull() }
                    logger.log(ev.level, ev.prefix, ev.text)
                }
                else -> post { onEvent(ev) }
            }
        }
    }

    private fun post(block: () -> Unit) {
        if (stopping) return
        mainExecutor.execute { if (!released) block() }
    }

    private fun onEvent(ev: MpvEvent) {
        when (ev) {
            is MpvEvent.StartFile -> activeEntryId = ev.playlistEntryId
            is MpvEvent.PlaybackRestart -> {
                restarted = true
                seeking = false
                updateState()
            }
            is MpvEvent.EndFile -> onEndFile(ev)
            is MpvEvent.CommandReply -> onCommandReply(ev)
            else -> Unit
        }
    }

    private fun onFileLoaded() {
        if (stopped || current == null) return
        fileLoaded = true
        // The track-list notification may have raced with the old file's; read the new file's list once.
        client?.getPropertyString("track-list")?.let { onTrackList(it) }
        attachedUrls.clear()
        rawTracks.forEach { t -> if (t.external && t.externalFilename != null) attachedUrls += t.externalFilename }
        syncExternalSubtitles(current?.selectExternalId)
        pendingSeekMs?.let { ms ->
            pendingSeekMs = null
            exec { it.commandAsync(REPLY_IGNORE, "seek", seconds(ms), "absolute") }
        }
        updateState()
    }

    private fun onProperty(ev: MpvEvent.PropertyChange) {
        val flag = ev.value as? Boolean ?: false
        when (ev.replyUserdata) {
            OBS_PAUSE -> paused = flag
            OBS_PAUSED_FOR_CACHE -> pausedForCache = flag
            OBS_SEEKING -> seeking = flag
            OBS_EOF -> {
                val wasEof = eof
                eof = flag && fileLoaded
                if (eof && !wasEof && endedEarly()) {
                    eof = false
                    onStreamError("The stream stopped at ${position.get() / 1000}s of ${duration.get() / 1000}s", prematureEof = true)
                    return
                }
            }
            OBS_TRACK_LIST -> {
                onTrackList(ev.value as? String)
                return
            }
            OBS_VOLUME -> {
                (ev.value as? Double)?.let { _volume.value = _volume.value.copy(volume = Math.round(it).toInt()) }
                return
            }
            OBS_MUTE -> {
                _volume.value = _volume.value.copy(muted = flag)
                return
            }
            OBS_FULLSCREEN -> {
                _mpvFullscreen.value = flag
                return
            }
            else -> return
        }
        updateState()
    }

    private fun onTrackList(json: String?) {
        if (stopped) return
        rawTracks = MpvTracks.parse(json)
        if (fileLoaded) rawTracks.forEach { t -> if (t.external && t.externalFilename != null) attachedUrls += t.externalFilename }
        val lists = MpvTracks.toTrackLists(rawTracks, externals)
        if (lists == trackLists) return
        trackLists = lists
        listener?.onTracksChanged(trackLists)
    }

    /** EOF far from the known end: a network read error the demuxer treated as end of file. */
    private fun endedEarly(): Boolean {
        val d = duration.get()
        val p = position.get()
        return d > 0 && d - p > maxOf(PREMATURE_EOF_MIN_MS, d / 50)
    }

    private fun onEndFile(ev: MpvEvent.EndFile) {
        if (activeEntryId != 0L && ev.playlistEntryId != 0L && ev.playlistEntryId != activeEntryId) return
        if (current == null || stopped) return
        when (ev.reason) {
            MpvC.END_ERROR -> {
                fileLoaded = false
                onStreamError(client?.errorString(ev.error) ?: "mpv error ${ev.error}", prematureEof = false)
            }
            MpvC.END_EOF -> {
                if (endedEarly()) {
                    onStreamError("The stream stopped at ${position.get() / 1000}s", prematureEof = true)
                } else {
                    eof = true
                    updateState()
                }
            }
            // The "video" was a playlist and mpv wants to go on with its entries: the server chose those, not the user.
            MpvC.END_REDIRECT -> {
                fileLoaded = false
                exec { it.commandAsync(REPLY_IGNORE, "stop") }
                emitError("The server sent something that isn't a video.")
            }
            else -> Unit // STOP (replaced by our own loadfile/stop), QUIT
        }
    }

    private fun onCommandReply(ev: MpvEvent.CommandReply) {
        val tag = ev.replyUserdata
        when {
            tag >= REPLY_SUBTITLE -> {
                val (gen, sub) = subRequests.remove(tag) ?: return
                if (gen != generation || ev.error >= 0) return
                attachedUrls -= sub.url
                onSubtitleError(sub, client?.errorString(ev.error) ?: "error ${ev.error}")
            }
            tag >= REPLY_LOADFILE -> {
                if (tag - REPLY_LOADFILE != generation || ev.error >= 0) return
                onStreamError("loadfile: ${client?.errorString(ev.error)}", prematureEof = false)
            }
        }
    }

    private fun onShutdown() {
        _shutdown.value = true
        if (released) return
        initialized = false
        startupError = IllegalStateException("mpv quit")
        if (current != null && !stopped && !errored) {
            errored = true
            listener?.onError(PlaybackFailure(null, "The video player closed unexpectedly."))
            updateState()
        }
    }

    // ---- Failures ----

    private fun onStreamError(message: String, prematureEof: Boolean) {
        val req = current ?: return
        if (failing || errored) return
        failing = true
        val gen = generation
        val url = req.url
        val logged = loggedHttpStatus
        ioExecutor.execute {
            val probed = runCatching { prober.status(url) }.getOrNull()
            mainExecutor.execute { if (!released && gen == generation) onProbed(probed ?: logged, message, prematureEof) }
        }
    }

    private fun onProbed(status: Int?, message: String, prematureEof: Boolean) {
        failing = false
        val verdict = ProbeVerdicts.of(status)
        if (verdict == ProbeVerdict.Recoverable && recoveries < MAX_RECOVERIES) {
            recoveries++
            logger.log("warn", "ftbtv", "stream failed ($message, URL answers $status): reloading at ${position.get()} ms")
            restoreAid = rawTracks.firstOrNull { it.type == "audio" && it.selected }?.id?.toString()
            restoreSid = rawTracks.firstOrNull { it.type == "sub" && it.selected && !it.external }?.id?.toString()
                ?: if (rawTracks.isNotEmpty() && rawTracks.none { it.type == "sub" && it.selected }) "no" else null
            val req = current ?: return
            loadInternal(req.copy(startPositionMs = position.get(), selectExternalId = selectedExternalId() ?: req.selectExternalId))
            return
        }
        if (prematureEof && verdict != ProbeVerdict.ReportHttp) {
            // The URL is fine but the file keeps ending early (truncated file / wrong duration): treat it as the end.
            eof = true
            updateState()
            return
        }
        errored = true
        val failure = if (verdict == ProbeVerdict.ReportHttp) {
            PlaybackFailure(status, "HTTP $status for stream")
        } else {
            PlaybackFailure(status?.takeIf { it >= 400 }, message)
        }
        listener?.onError(failure)
        exec { it.commandAsync(REPLY_IGNORE, "stop") }
        updateState()
    }

    private fun onSubtitleError(sub: ExternalSubtitle, message: String) {
        val gen = generation
        ioExecutor.execute {
            val status = if (sub.url.startsWith("http", ignoreCase = true)) runCatching { prober.status(sub.url) }.getOrNull() else null
            mainExecutor.execute {
                if (released || gen != generation) return@execute
                listener?.onError(
                    PlaybackFailure(status?.takeIf { it >= 400 }, "Couldn't load subtitles: $message", subtitleUrl = sub.url),
                )
            }
        }
    }

    // ---- Side-loaded subtitles ----

    private fun selectedExternalId(): String? {
        val t = rawTracks.firstOrNull { it.type == "sub" && it.selected && it.external } ?: return null
        return externals.firstOrNull { it.url == t.externalFilename }?.id
    }

    private fun syncExternalSubtitles(selectId: String?) {
        val gen = generation
        val wanted = externals.associateBy { it.url }
        // Removed ones.
        rawTracks.filter { it.type == "sub" && it.external && it.externalFilename != null && it.externalFilename !in wanted }
            .forEach { t ->
                attachedUrls -= t.externalFilename!!
                exec { it.commandAsync(REPLY_IGNORE, "sub-remove", t.id.toString()) }
            }
        // New ones ("select" for the one to show, "auto" leaves the selection alone).
        for (sub in externals) {
            if (!mayOpen(sub.url)) {
                onSubtitleError(sub, "this app doesn't open their address")
                continue
            }
            if (sub.url in attachedUrls || subRequests.values.any { it.first == gen && it.second.url == sub.url }) {
                if (sub.id == selectId) {
                    rawTracks.firstOrNull { it.type == "sub" && it.externalFilename == sub.url }?.let { t ->
                        exec { setAsync(it, "sid", t.id.toString()) }
                    }
                }
                continue
            }
            val tag = REPLY_SUBTITLE + subSeq++
            subRequests[tag] = gen to sub
            val flag = if (sub.id == selectId) "select" else "auto"
            exec { it.commandAsync(tag, "sub-add", sub.url, flag, sub.label, sub.language) }
        }
    }

    // ---- State ----

    private fun updateState() {
        val state = when {
            current == null || stopped || errored -> EngineState.Idle
            eof -> EngineState.Ended
            !fileLoaded || !restarted || seeking || pausedForCache -> EngineState.Buffering
            else -> EngineState.Ready
        }
        val playing = state == EngineState.Ready && !paused
        if (failing) return // hold the last state while the failed URL is probed
        val l = listener
        if (state != lastState) {
            lastState = state
            l?.onStateChanged(state)
        }
        if (playing != lastPlaying) {
            lastPlaying = playing
            l?.onIsPlayingChanged(playing)
        }
    }

    companion object {
        const val MAX_RECOVERIES = 2
        private const val PREMATURE_EOF_MIN_MS = 30_000L

        private const val REPLY_IGNORE = 0L
        private const val REPLY_LOADFILE = 1L shl 40
        private const val REPLY_SUBTITLE = 2L shl 40

        private const val OBS_TIME_POS = 1L
        private const val OBS_DURATION = 2L
        private const val OBS_CACHE_TIME = 3L
        private const val OBS_PAUSE = 4L
        private const val OBS_PAUSED_FOR_CACHE = 5L
        private const val OBS_SEEKING = 6L
        private const val OBS_EOF = 7L
        private const val OBS_TRACK_LIST = 8L
        private const val OBS_VOLUME = 9L
        private const val OBS_MUTE = 10L
        private const val OBS_FULLSCREEN = 11L

        /** Observed properties: id → (name, format). track-list as a JSON string. */
        private val OBSERVED: List<Pair<Long, Pair<String, Int>>> = listOf(
            OBS_TIME_POS to ("time-pos" to MpvC.FORMAT_DOUBLE),
            OBS_DURATION to ("duration" to MpvC.FORMAT_DOUBLE),
            OBS_CACHE_TIME to ("demuxer-cache-time" to MpvC.FORMAT_DOUBLE),
            OBS_PAUSE to ("pause" to MpvC.FORMAT_FLAG),
            OBS_PAUSED_FOR_CACHE to ("paused-for-cache" to MpvC.FORMAT_FLAG),
            OBS_SEEKING to ("seeking" to MpvC.FORMAT_FLAG),
            OBS_EOF to ("eof-reached" to MpvC.FORMAT_FLAG),
            OBS_TRACK_LIST to ("track-list" to MpvC.FORMAT_STRING),
            OBS_VOLUME to ("volume" to MpvC.FORMAT_DOUBLE),
            OBS_MUTE to ("mute" to MpvC.FORMAT_FLAG),
            OBS_FULLSCREEN to ("fullscreen" to MpvC.FORMAT_FLAG),
        )

        private val HTTP_ERROR = Regex("""HTTP error (\d{3})""")

        private val DEFAULT_IO: Executor by lazy {
            Executors.newCachedThreadPool { r -> Thread(r, "mpv-probe").apply { isDaemon = true } }
        }

        fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
        private fun ms(seconds: Double): Long = (seconds * 1000).toLong().coerceAtLeast(0)
    }
}
