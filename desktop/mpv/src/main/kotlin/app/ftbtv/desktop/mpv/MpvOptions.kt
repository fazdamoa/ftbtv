package app.ftbtv.desktop.mpv

import app.ftbtv.core.data.settings.AppSettings
import app.ftbtv.core.data.settings.SubtitleBackground
import app.ftbtv.core.data.settings.SubtitleColor
import app.ftbtv.core.data.settings.SubtitleEdge
import app.ftbtv.core.data.settings.SubtitlePosition
import app.ftbtv.core.data.settings.SubtitleSize
import app.ftbtv.core.data.settings.SubtitleStyle
import app.ftbtv.core.player.ResolvedTrackPreferences
import java.util.Locale

/** Where mpv draws. */
enum class MpvVideoOutput {
    /** Into a host window handle ([MpvEngine.attachVideo], `wid`). The normal app mode. */
    Embedded,

    /** No video/audio output (`vo=null`, `ao=null`): tests. */
    Headless,
}

/** Engine settings (from the user's [AppSettings] plus desktop-only switches). */
data class MpvSettings(
    /** Bitstream AC3/E-AC3/DTS/DTS-HD/TrueHD to an AV receiver over S/PDIF or HDMI (WASAPI exclusive on Windows). */
    val audioPassthrough: Boolean = false,
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    /**
     * "Use mpv's built-in controls": mpv's own on-screen controller (OSC) and default key bindings instead of
     * ftbtv's Compose overlay. The safety net if the overlay window misbehaves on someone's PC.
     */
    val builtInControls: Boolean = false,
    /** e.g. "0.1.0"; sent as `User-Agent: ftbtv-windows/<appVersion>`. */
    val appVersion: String = "dev",
    val output: MpvVideoOutput = MpvVideoOutput.Embedded,
    /** Hardware decoding (`hwdec=auto-safe`); off = software decoding. */
    val hardwareDecoding: Boolean = true,
    /** Tell the display about HDR content (switches an HDR-enabled Windows display to HDR10 output). */
    val hdrOutput: Boolean = true,
    /** Forward demuxer cache (RAM). TorBox's CDN does ~100 MB/s, so this mainly smooths seeks and Wi-Fi hiccups. */
    val cacheMegabytes: Int = 400,
    val cacheBackMegabytes: Int = 100,
    val readaheadSeconds: Int = 120,
    val networkTimeoutSeconds: Int = 30,
    /** Starting volume 0..100 (mpv `volume`). */
    val volume: Int = 100,
    /** mpv log level forwarded to the logger ("warn", "info", "v" ...). */
    val logLevel: String = "warn",
    /** Overrides `vo` (e.g. "x11" for a GPU-less Linux smoke test); null = gpu-next with gpu as fallback. */
    val videoOutputDriver: String? = null,
) {
    companion object {
        fun from(settings: AppSettings, appVersion: String, builtInControls: Boolean = false) = MpvSettings(
            audioPassthrough = settings.audioPassthrough,
            subtitleStyle = settings.subtitleStyle,
            builtInControls = builtInControls,
            appVersion = appVersion,
        )
    }
}

/** An mpv option/property value; [fallbackName] is tried when mpv doesn't know [name] (older/newer mpv renames). */
data class MpvOption(val name: String, val value: String, val fallbackName: String? = null)

/** Pure mapping from [MpvSettings] / [SubtitleStyle] / track preferences to mpv options (unit-tested). */
object MpvOptions {

    /** Codecs passed through with `audio-spdif` when passthrough is on (mpv names). */
    const val SPDIF_CODECS = "ac3,eac3,dts,dts-hd,truehd"

    /** Options set before mpv_initialize. Order matters only for readability. */
    fun initial(s: MpvSettings): List<MpvOption> = buildList {
        // Video: libplacebo renderer (HDR tone mapping, Dolby Vision reshaping), D3D11 on Windows via gpu-api=auto.
        if (s.output == MpvVideoOutput.Headless) {
            add(MpvOption("vo", "null"))
            add(MpvOption("ao", "null"))
        } else {
            add(MpvOption("vo", s.videoOutputDriver ?: "gpu-next,gpu"))
            add(MpvOption("gpu-api", "auto"))
            add(MpvOption("hwdec", if (s.hardwareDecoding) "auto-safe" else "no"))
            // A black window before the first frame, and the OSC can draw while loading in built-in mode.
            add(MpvOption("force-window", "yes"))
            if (s.hdrOutput) add(MpvOption("target-colorspace-hint", "yes"))
        }
        // Keep the last frame at the end (seek back works, like ExoPlayer's ENDED); stay alive between files.
        add(MpvOption("keep-open", "yes"))
        add(MpvOption("idle", "yes"))
        // The server is chosen by the user but not trusted: a "video" must not make mpv open anything else, on this PC or
        // elsewhere (files next to it, references inside it, playlists with local paths). See also [network].
        add(MpvOption("access-references", "no")) // MKV/MOV files and EDL/CUE lists pointing at other files
        add(MpvOption("load-unsafe-playlists", "no"))
        add(MpvOption("ordered-chapters-files", ""))
        add(MpvOption("autoload-files", "no"))
        add(MpvOption("audio-file-auto", "no"))
        add(MpvOption("cover-art-auto", "no"))
        add(MpvOption("resume-playback", "no"))
        // Never shell out to yt-dlp for http URLs, never read the user's mpv.conf/scripts, no terminal.
        add(MpvOption("ytdl", "no"))
        add(MpvOption("config", "no"))
        add(MpvOption("load-scripts", "no"))
        add(MpvOption("terminal", "no"))
        add(MpvOption("input-terminal", "no"))
        // Controls: our overlay drives the UI, or mpv's OSC (fallback mode). Keys always come from AWT (forwarded with
        // `keypress` in built-in mode) because an embedded child window doesn't reliably get keyboard focus.
        add(MpvOption("osc", if (s.builtInControls) "yes" else "no"))
        add(MpvOption("input-default-bindings", if (s.builtInControls) "yes" else "no"))
        add(MpvOption("input-builtin-bindings", if (s.builtInControls) "yes" else "no"))
        add(MpvOption("input-vo-keyboard", "no"))
        add(MpvOption("input-cursor", if (s.builtInControls) "yes" else "no"))
        add(MpvOption("cursor-autohide", if (s.builtInControls) "1000" else "no"))
        add(MpvOption("osd-level", if (s.builtInControls) "1" else "0"))
        // mpv's own libcurl client (newer than 0.42.0) follows redirects from https to http and can't be told not to. FFmpeg's client
        // respects the protocol list set in [network].
        add(MpvOption("curl-enabled", "no"))
        // Network streams: /s/<token> → 302 → TorBox CDN (range requests).
        add(MpvOption("cache", "yes"))
        add(MpvOption("demuxer-max-bytes", "${s.cacheMegabytes}MiB"))
        add(MpvOption("demuxer-max-back-bytes", "${s.cacheBackMegabytes}MiB"))
        add(MpvOption("demuxer-readahead-secs", s.readaheadSeconds.toString()))
        add(MpvOption("cache-pause-initial", "no"))
        add(MpvOption("user-agent", "ftbtv-windows/${s.appVersion}"))
        add(MpvOption("network-timeout", s.networkTimeoutSeconds.toString()))
        add(MpvOption("tls-verify", "yes"))
        add(MpvOption("hr-seek", "yes"))
        add(MpvOption("volume", s.volume.coerceIn(0, 100).toString()))
        add(MpvOption("volume-max", "100"))
        addAll(audio(s.audioPassthrough))
        addAll(subtitleStyle(s.subtitleStyle))
        add(MpvOption("sub-auto", "no")) // don't scan for sidecar files next to an http URL
    }

    /**
     * What FFmpeg may open for [url], set before each file. For an https address, plain http isn't on the list, so mpv
     * can't follow a redirect or a reference to it. ("libcurl" is the name of FFmpeg's libcurl-based http(s) client; TLS,
     * TCP and proxies are protocols of their own.) Only the containers and subtitle formats a server offers are
     * recognised, which leaves out FFmpeg's playlist-like formats (HLS, DASH, concat, image sequences).
     */
    fun network(url: String): List<MpvOption> {
        val protocols = if (url.startsWith("https:", ignoreCase = true)) HTTPS_PROTOCOLS else "http,$HTTPS_PROTOCOLS"
        return listOf(
            MpvOption("stream-lavf-o", "protocol_whitelist=[$protocols]"),
            MpvOption("demuxer-lavf-o", "protocol_whitelist=[$protocols],format_whitelist=[$FORMATS]"),
        )
    }

    private const val HTTPS_PROTOCOLS = "https,libcurl,tls,tcp,httpproxy"
    private const val FORMATS = "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2,mpegts,mpeg,avi,flv,asf,ogg," +
        "srt,ass,webvtt,subviewer,microdvd,sami,sup"

    fun audio(passthrough: Boolean): List<MpvOption> = listOf(MpvOption("audio-spdif", if (passthrough) SPDIF_CODECS else ""))

    // --- Subtitle style (matches core/ui SubtitleStyles' TV values; mpv sizes are in "scaled pixels" of a 720p window) ---

    private const val MPV_REFERENCE_HEIGHT = 720f

    /** SubtitleStyles.textSize(size, tv = true) × 720: Medium ≈ 38 = mpv's own default. */
    fun fontSize(size: SubtitleSize): Int = when (size) {
        SubtitleSize.Small -> 0.045f
        SubtitleSize.Medium -> 0.053f
        SubtitleSize.Large -> 0.062f
        SubtitleSize.ExtraLarge -> 0.075f
    }.let { Math.round(it * MPV_REFERENCE_HEIGHT) }

    /** SubtitleStyles.bottomPadding(position) × 720. */
    fun marginY(position: SubtitlePosition): Int = when (position) {
        SubtitlePosition.Low -> 0.04f
        SubtitlePosition.Normal -> 0.08f
        SubtitlePosition.High -> 0.16f
    }.let { Math.round(it * MPV_REFERENCE_HEIGHT) }

    /** mpv colours are `#RRGGBB` or `#AARRGGBB`. */
    fun color(c: SubtitleColor): String = when (c) {
        SubtitleColor.White -> "#FFFFFF"
        SubtitleColor.Yellow -> "#FFE14D"
        SubtitleColor.LightGrey -> "#D0D0D0"
    }

    /**
     * The user's style for text subtitles. `sub-ass-override=force` makes ASS/SSA files use it too (like Android, which
     * ignores embedded styles); PGS/VobSub are bitmaps and unaffected.
     * Box: `sub-border-style=background-box` (mpv ≥ 0.38) with `sub-back-color`.
     */
    fun subtitleStyle(style: SubtitleStyle): List<MpvOption> = buildList {
        add(MpvOption("sub-ass-override", "force"))
        add(MpvOption("sub-font-size", fontSize(style.size).toString()))
        add(MpvOption("sub-color", color(style.color)))
        add(MpvOption("sub-bold", if (style.bold) "yes" else "no"))
        add(MpvOption("sub-margin-y", marginY(style.position).toString()))
        add(MpvOption("sub-scale-by-window", "yes"))
        val box = style.background != SubtitleBackground.None
        if (box) {
            add(MpvOption("sub-border-style", "background-box"))
            add(MpvOption("sub-back-color", if (style.background == SubtitleBackground.Black) "#FF000000" else "#99000000"))
            add(MpvOption("sub-outline-size", "0", fallbackName = "sub-border-size"))
            add(MpvOption("sub-shadow-offset", "0"))
        } else {
            add(MpvOption("sub-border-style", "outline-and-shadow"))
            add(MpvOption("sub-back-color", "#00000000"))
            when (style.edge) {
                SubtitleEdge.Outline -> {
                    add(MpvOption("sub-outline-color", "#000000", fallbackName = "sub-border-color"))
                    add(MpvOption("sub-outline-size", "2.5", fallbackName = "sub-border-size"))
                    add(MpvOption("sub-shadow-offset", "0"))
                }
                SubtitleEdge.DropShadow -> {
                    add(MpvOption("sub-outline-size", "0", fallbackName = "sub-border-size"))
                    add(MpvOption("sub-shadow-color", "#C0000000"))
                    add(MpvOption("sub-shadow-offset", "2.5"))
                }
                SubtitleEdge.None -> {
                    add(MpvOption("sub-outline-size", "0", fallbackName = "sub-border-size"))
                    add(MpvOption("sub-shadow-offset", "0"))
                }
            }
        }
    }

    // --- Track selection (mirrors ExoPlayerEngine.applyPreferences) ---

    /**
     * Per-file language preferences. The file's "default" flags are not trusted: explicit `alang`; subtitles off ⇒ no
     * `slang`, no default-flag fallback, but forced subtitles in the audio language are still picked
     * (`subs-fallback-forced`). Subtitles on ⇒ `slang` plus the default-flagged track when no language matches.
     * `aid`/`sid` go back to auto so a manual pick from the previous item doesn't stick.
     */
    fun trackSelection(p: ResolvedTrackPreferences): List<MpvOption> = listOf(
        MpvOption("alang", languageList(p.audioLanguages)),
        MpvOption("slang", if (p.subtitlesOn) languageList(p.textLanguages) else ""),
        MpvOption("subs-fallback", if (p.subtitlesOn) "default" else "no"),
        MpvOption("subs-fallback-forced", "yes"),
        MpvOption("subs-with-matching-audio", if (p.subtitlesOn) "yes" else "forced"),
        MpvOption("aid", "auto"),
        MpvOption("sid", "auto"),
        MpvOption("vid", "auto"),
    )

    /** ISO 639-2/B codes that differ from Java's 639-2/T ones. */
    private val BIBLIOGRAPHIC = mapOf(
        "fr" to "fre", "de" to "ger", "nl" to "dut", "zh" to "chi", "cs" to "cze", "el" to "gre", "fa" to "per",
        "ro" to "rum", "sk" to "slo", "sq" to "alb", "hy" to "arm", "eu" to "baq", "my" to "bur", "ka" to "geo",
        "is" to "ice", "mk" to "mac", "mi" to "mao", "ms" to "may", "bo" to "tib", "cy" to "wel",
    )

    /** ["en", "de"] → "en,eng,de,deu,ger": mpv matches tags literally on older versions, so list every spelling. */
    fun languageList(codes: List<String>): String = codes.flatMap(::spellings).distinct().joinToString(",")

    fun spellings(code: String): List<String> {
        val c = code.trim().lowercase().substringBefore('-').substringBefore('_')
        if (c.isEmpty()) return emptyList()
        val iso3 = runCatching { Locale(c).isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }
        return listOfNotNull(c, iso3, BIBLIOGRAPHIC[c]).distinct()
    }
}
