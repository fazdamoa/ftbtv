package app.ftbtv.core.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Player settings that come from the user's Settings. */
data class PlayerOptions(
    /** Allow encoded (bitstream) audio to the HDMI sink/AVR when supported. */
    val audioPassthrough: Boolean = true,
    val tunneling: Boolean = false,
)

/**
 * Media3 ExoPlayer with:
 * - Jellyfin's FFmpeg audio decoder (EXTENSION_RENDERER_MODE_ON) for TrueHD/DTS/AC3 when not passed through;
 * - DefaultAudioSink with device AudioCapabilities (passthrough to an AVR on TV), or PCM-only when disabled;
 * - OkHttp data source on the shared pool, following the `/s/{token}` → CDN redirect on every (re)connect/seek
 *   (wrapped in SafeDataSource: https/http and `data:` only, e.g. demo-mode subtitles; never file/content URIs);
 * - side-loaded subtitles (OpenSubtitles) as MediaItem.SubtitleConfiguration, attached mid-playback by re-preparing
 *   at the current position;
 * - optional tunneled playback; a Media3 [MediaSession] so TV remotes, Assistant and BT controls work.
 */
@OptIn(UnstableApi::class)
class ExoPlayerEngine(
    context: Context,
    mediaClient: OkHttpClient,
    options: PlayerOptions = PlayerOptions(),
    /** Downloads directory: the only place `file://` URIs may point (see [SafeDataSource]). */
    localRoot: () -> File? = { null },
) : PlayerEngine {

    private val appContext = context.applicationContext
    private var listener: PlayerEngine.Listener? = null
    private var trackGroups: List<Tracks.Group> = emptyList()
    private var current: LoadRequest? = null

    /** Side-loaded subtitle to select once its track shows up. */
    private var pendingSubtitleId: String? = null

    /** Manually chosen audio format to restore after a re-prepare (track groups are rebuilt). */
    private var pendingAudio: Format? = null

    private val trackSelector = DefaultTrackSelector(appContext).apply {
        setParameters(
            buildUponParameters()
                .setTunnelingEnabled(options.tunneling)
                // Never trust the file's "default" subtitle flag; see applyPreferences.
                .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT),
        )
    }

    /** Read on the playback thread by [DelayedTextRenderer]. */
    private val subtitleDelayUs = AtomicLong(0)

    private val renderersFactory = object : DefaultRenderersFactory(appContext) {
        override fun buildTextRenderers(
            context: Context,
            output: TextOutput,
            outputLooper: Looper,
            extensionRendererMode: Int,
            out: ArrayList<Renderer>,
        ) {
            val built = ArrayList<Renderer>()
            super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, built)
            built.mapTo(out) { DelayedTextRenderer(it, subtitleDelayUs) }
        }

        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .apply {
                    @Suppress("DEPRECATION")
                    if (!options.audioPassthrough) setAudioCapabilities(AudioCapabilities.DEFAULT_AUDIO_CAPABILITIES)
                }
                .build()
    }
        .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        .setEnableDecoderFallback(true)

    private val exo: ExoPlayer = ExoPlayer.Builder(appContext, renderersFactory)
        .setTrackSelector(trackSelector)
        .setMediaSourceFactory(DefaultMediaSourceFactory(SafeDataSource.Factory(OkHttpDataSource.Factory(mediaClient), localRoot)))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(30_000)
        .build()

    private val session: MediaSession = MediaSession.Builder(appContext, exo).setId("ftbtv-" + UUID.randomUUID())
        // Artwork through the app's client too: the default loader would open file:// and content:// addresses.
        .setBitmapLoader(CacheBitmapLoader(DataSourceBitmapLoader(DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(), OkHttpDataSource.Factory(mediaClient))))
        .build()

    override val player: Player get() = exo
    override val positionMs: Long get() = exo.currentPosition
    override val durationMs: Long get() = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0L
    override val bufferedPositionMs: Long get() = exo.bufferedPosition
    override val isPlaying: Boolean get() = exo.isPlaying

    init {
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                listener?.onStateChanged(
                    when (playbackState) {
                        Player.STATE_BUFFERING -> EngineState.Buffering
                        Player.STATE_READY -> EngineState.Ready
                        Player.STATE_ENDED -> EngineState.Ended
                        else -> EngineState.Idle
                    },
                )
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                listener?.onIsPlayingChanged(isPlaying)
            }

            override fun onPlayerError(error: PlaybackException) {
                listener?.onError(toFailure(error))
            }

            override fun onTracksChanged(tracks: Tracks) {
                trackGroups = tracks.groups
                applyPendingSelections()
                listener?.onTracksChanged(tracks())
            }
        })
    }

    override fun setListener(listener: PlayerEngine.Listener?) {
        this.listener = listener
    }

    override fun load(request: LoadRequest) {
        current = request
        pendingSubtitleId = request.selectExternalId
        pendingAudio = null
        applyPreferences(request.tracks)
        exo.setMediaItem(mediaItem(request, request.externalSubtitles), request.startPositionMs.coerceAtLeast(0))
        exo.prepare()
        exo.playWhenReady = true
    }

    override fun attachSubtitles(subtitles: List<ExternalSubtitle>, selectId: String?, positionMs: Long) {
        val request = current ?: return
        val updated = request.copy(externalSubtitles = subtitles, startPositionMs = positionMs)
        current = updated
        pendingSubtitleId = selectId
        pendingAudio = selectedFormat(C.TRACK_TYPE_AUDIO)?.takeIf { exo.trackSelectionParameters.overrides.isNotEmpty() }
        val playWhenReady = exo.playWhenReady
        // The merged source's track groups are new objects, so overrides for the old ones are dropped here and
        // re-applied by applyPendingSelections() when the new tracks arrive.
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverrides().build()
        exo.setMediaItem(mediaItem(updated, subtitles), positionMs.coerceAtLeast(0))
        exo.prepare()
        exo.playWhenReady = playWhenReady
    }

    private fun mediaItem(request: LoadRequest, subtitles: List<ExternalSubtitle>): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(request.title)
            .setSubtitle(request.subtitle)
            .setDisplayTitle(request.title)
            .apply { request.artworkUrl?.let { setArtworkUri(Uri.parse(it)) } }
            .build()
        return MediaItem.Builder()
            .setUri(request.url)
            .setMimeType(request.mimeType)
            .setMediaMetadata(metadata)
            .setSubtitleConfigurations(
                subtitles.map { sub ->
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                        .setId(EXTERNAL_PREFIX + sub.id)
                        .setMimeType(sub.mimeType)
                        .setLanguage(sub.language)
                        .setLabel(sub.label)
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                },
            )
            .build()
    }

    private fun selectedFormat(type: Int): Format? = trackGroups.firstOrNull { it.type == type && it.isSelected }?.let { g ->
        (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) }
    }

    private fun externalIdOf(f: Format): String? = f.id?.substringAfter(EXTERNAL_PREFIX, "")?.takeIf { it.isNotEmpty() }
        ?: current?.externalSubtitles?.firstOrNull { it.label == f.label && TrackPreferences.normalize(it.language) == TrackPreferences.normalize(f.language) }?.id

    private fun applyPendingSelections() {
        val builder = exo.trackSelectionParameters.buildUpon()
        var changed = false
        pendingAudio?.let { want ->
            trackGroups.filter { it.type == C.TRACK_TYPE_AUDIO }.forEach { g ->
                (0 until g.length).firstOrNull { i ->
                    val f = g.getTrackFormat(i)
                    f.language == want.language && f.sampleMimeType == want.sampleMimeType && f.channelCount == want.channelCount && f.label == want.label
                }?.let { i ->
                    builder.setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)); changed = true; pendingAudio = null
                }
            }
        }
        pendingSubtitleId?.let { id ->
            trackGroups.filter { it.type == C.TRACK_TYPE_TEXT }.forEach { g ->
                (0 until g.length).firstOrNull { externalIdOf(g.getTrackFormat(it)) == id }?.let { i ->
                    builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                    changed = true; pendingSubtitleId = null
                }
            }
        }
        if (changed) exo.trackSelectionParameters = builder.build()
    }

    /**
     * Explicit preferred languages (the file's default flags are not trusted: some releases default to a foreign
     * audio track). Subtitles off ⇒ no preferred text language and the DEFAULT flag ignored, so only *forced*
     * tracks matching the selected audio language get picked. Clears manual overrides from the previous item.
     */
    private fun applyPreferences(p: ResolvedTrackPreferences) {
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setPreferredAudioLanguages(*p.audioLanguages.toTypedArray())
            .setPreferredTextLanguages(*p.textLanguages.toTypedArray())
            .setIgnoredTextSelectionFlags(if (p.subtitlesOn) 0 else C.SELECTION_FLAG_DEFAULT)
            .setSelectUndeterminedTextLanguage(p.subtitlesOn)
            .build()
    }

    override fun setSubtitleDelayMs(delayMs: Long) {
        subtitleDelayUs.set(delayMs * 1000)
    }

    override fun play() {
        if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
        exo.play()
    }

    override fun pause() = exo.pause()
    override fun seekTo(positionMs: Long) = exo.seekTo(positionMs.coerceAtLeast(0))
    override fun stop() = exo.stop()

    override fun release() {
        listener = null
        session.release()
        exo.release()
    }

    override fun tracks(): TrackLists {
        val audio = mutableListOf<TrackInfo>()
        val text = mutableListOf<TrackInfo>()
        val video = mutableListOf<TrackInfo>()
        trackGroups.forEachIndexed { gi, group ->
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                val id = "$gi:$i"
                val forced = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0
                when (group.type) {
                    C.TRACK_TYPE_AUDIO -> audio += TrackInfo(
                        id, TrackType.Audio, TrackLabels.audioLabel(f.language, f.label, f.sampleMimeType, f.channelCount),
                        f.language, TrackLabels.codecName(f.sampleMimeType), f.channelCount.takeIf { it > 0 },
                        forced, group.isTrackSelected(i), group.isTrackSupported(i),
                    )
                    C.TRACK_TYPE_TEXT -> {
                        // Media3 parses subtitles during extraction: sampleMimeType is then x-media3-cues and the
                        // original format (SRT/ASS/PGS) is in `codecs`.
                        val mime = if (f.sampleMimeType == "application/x-media3-cues") f.codecs else f.sampleMimeType
                        val external = externalIdOf(f)
                        text += TrackInfo(
                            id, TrackType.Text,
                            if (external != null && !f.label.isNullOrBlank()) f.label!! else TrackLabels.subtitleLabel(f.language, f.label, mime, forced),
                            f.language, TrackLabels.codecName(mime), null, forced, group.isTrackSelected(i), group.isTrackSupported(i),
                            externalId = external,
                        )
                    }
                    C.TRACK_TYPE_VIDEO -> video += TrackInfo(
                        id, TrackType.Video, listOfNotNull(f.height.takeIf { it > 0 }?.let { "${it}p" }, TrackLabels.codecName(f.sampleMimeType)).joinToString(" · "),
                        null, TrackLabels.codecName(f.sampleMimeType), null, false, group.isTrackSelected(i), group.isTrackSupported(i),
                    )
                }
            }
        }
        return TrackLists(audio, text, video)
    }

    override fun selectAudio(trackId: String) {
        val (group, index) = groupFor(trackId) ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
            .build()
    }

    override fun selectSubtitle(trackId: String?) {
        val builder = exo.trackSelectionParameters.buildUpon()
        if (trackId == null) {
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val (group, index) = groupFor(trackId) ?: return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        }
        exo.trackSelectionParameters = builder.build()
    }

    private fun groupFor(trackId: String): Pair<Tracks.Group, Int>? {
        val gi = trackId.substringBefore(':').toIntOrNull() ?: return null
        val ti = trackId.substringAfter(':').toIntOrNull() ?: return null
        val group = trackGroups.getOrNull(gi) ?: return null
        return if (ti in 0 until group.length) group to ti else null
    }

    private fun toFailure(error: PlaybackException): PlaybackFailure {
        var c: Throwable? = error
        while (c != null) {
            if (c is HttpDataSource.InvalidResponseCodeException) {
                val uri = c.dataSpec.uri.toString()
                val sub = current?.externalSubtitles?.firstOrNull { it.url == uri }
                return if (sub != null) PlaybackFailure(c.responseCode, "HTTP ${c.responseCode} for subtitles", error, subtitleUrl = sub.url)
                else PlaybackFailure(c.responseCode, "HTTP ${c.responseCode} for stream", error)
            }
            c = c.cause
        }
        return PlaybackFailure(null, error.errorCodeName + (error.message?.let { ": $it" } ?: ""), error)
    }

    private companion object {
        const val EXTERNAL_PREFIX = "ext:"
    }
}

/**
 * Subtitle sync: the text renderer is driven with the playback clock shifted by the delay, so cues show
 * [delayUs] later (positive) or earlier (negative). Works for embedded and side-loaded tracks alike; cues are
 * read ahead from the already-buffered samples when shown earlier.
 */
@OptIn(UnstableApi::class)
private class DelayedTextRenderer(renderer: Renderer, private val delayUs: AtomicLong) : ForwardingRenderer(renderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        super.render(positionUs - delayUs.get(), elapsedRealtimeUs)
    }
}
