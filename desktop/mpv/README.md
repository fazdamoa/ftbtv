# `:mpv`: video playback for ftbtv on Windows

`PlayerEngine` on libmpv, the Compose video window, and the desktop `DeviceProfile`. The shared
`PlaybackController` (compiled from `android/core/player` by `:core:player`) drives it exactly as it drives
ExoPlayer on Android.

```
src/main/kotlin/app/ftbtv/desktop/mpv/
  binding/LibMpv.kt        JNA interface for mpv/client.h + constants + LibMpvLoader (ftbtv.mpvDir → system path)
  binding/MpvClient.kt     MpvClient interface (fakeable), MpvEvent, JnaMpvClient (event struct decoding)
  binding/CLocale.kt       LC_NUMERIC=C before mpv_create (libmpv refuses a non-C numeric locale)
  MpvOptions.kt            MpvSettings + pure option mapping (init options, subtitle style, track languages)
  MpvTracks.kt             track-list JSON → TrackLists (ids "a:N"/"s:N"/"v:N", Android-style labels)
  StreamProber.kt          HTTP status of a failed URL (ranged GET, no redirects) + verdicts; mayOpen(), what mpv may open
  MpvEngine.kt             MpvEngine : PlayerEngine, Player
  DesktopDeviceProfileDetector.kt   DeviceProfile for this PC (+ pure mapper)
  MpvPlayer.kt             factories for :app (engine factory, profile detector)
  video/MpvCanvas.kt       heavyweight AWT Canvas whose native window is mpv's `wid`
  video/MpvVideoWindow.kt  @Composable video window + transparent overlay window
  video/FullscreenController.kt  borderless fullscreen without recreating the native peer (Win32 styles)
  video/MpvKeys.kt         AWT key → mpv key names (built-in-controls mode)
```

## Architecture

**Binding.** A JNA *interface* mapping (`LibMpv`) of the ~18 client-API calls we need, UTF-8 strings. `track-list` is
observed as `MPV_FORMAT_STRING` (mpv serialises node properties as JSON), so no `mpv_node` marshalling is needed.
Events are decoded by offset (`mpv_event`, `mpv_event_property`, `mpv_event_end_file`, `mpv_event_log_message`;
layouts checked against client.h 2.6 (Linux) and 2.7 (the shinchiro Windows build); the enums are identical).
`LibMpvLoader` loads `-Dftbtv.mpvLib` → `<ftbtv.mpvDir | FTBTV_MPV_DIR>/libmpv-2.dll` (Windows; also `mpv-2.dll`)
or `libmpv.so.2` (Linux) → the system library path, and requires client API 2.x (1.x only with
`-Dftbtv.mpvAllowApi1=true`, for Linux dev smoke runs). On Windows the folder is also passed to `SetDllDirectoryW`.

**Event thread.** One daemon thread (`mpv-events`) blocks in `mpv_wait_event`. `time-pos`, `duration` and
`demuxer-cache-time` go straight into atomics (read by `positionMs` & co. without EDT traffic per frame); every other
event is posted to the main executor (Swing EDT by default), where all engine state lives. `release()` sets a flag,
`mpv_wakeup`s the thread, joins it, then `mpv_terminate_destroy` (blocks until VO/AO are gone).

**Engine semantics** (match `ExoPlayerEngine` as `PlaybackController` sees it):
- States: `Buffering` from `load()` until mpv's first `PLAYBACK_RESTART`, and while `seeking` or `paused-for-cache`;
  `Ready` otherwise; `Ended` on `eof-reached` (we run `keep-open=yes`, so the last frame stays and seeking back
  works); `Idle` after `stop()`/errors. `isPlaying = Ready && !pause`. State changes are emitted **before**
  `onIsPlayingChanged`, the order the controller relies on (no spurious `pause` progress during seeks).
- `load()`: sets `alang`/`slang`/`subs-fallback*`/`subs-with-matching-audio` from `ResolvedTrackPreferences`, resets
  `aid/sid/vid=auto`, `start=<s>` (or `none`), `pause=no`, `force-media-title`, then `loadfile <url> replace`. The
  file's *default* flags aren't trusted (verified: German preferred audio wins over an English track flagged default,
  and with subtitles off only the forced subtitle in the audio language is shown). `mimeType` is not needed (mpv
  probes); Java `file:/x` URIs are rewritten to `file:///x`.
- Tracks: ids `a:<mpv id>`, `s:<id>`, `v:<id>` (stable for the loaded file); `selectAudio` → `aid`,
  `selectSubtitle(null)` → `sid=no`. Labels reuse the shared `TrackLabels` (ffmpeg codec names are mapped to the MIME
  vocabulary first), languages are normalised to ISO 639-1 like Media3 does. Cover-art video tracks are dropped.
- Side-loaded subtitles: `sub-add <url> select|auto <label> <lang>` / `sub-remove <id>` **on the running file**.
  Unlike ExoPlayer nothing is re-prepared, so `attachSubtitles`' `positionMs` is unused. Before the file opens, the
  list is kept and added on `FILE_LOADED` (re-resolves keep them, as the controller expects). Matching back to
  `ExternalSubtitle.id` is by `external-filename == url`.
- `setSubtitleDelayMs` → `sub-delay` (seconds; positive = later, same sign as Android). Volume/mute:
  `setVolume`, `setMuted`, `toggleMute`, `volume: StateFlow<MpvVolume>` (observed). `applySubtitleStyle(style)` and
  `setAudioPassthrough(on)` change things live.
- **Errors.** mpv doesn't expose the HTTP status of `/s/<token>`. On `END_FILE(error)`, a failed `loadfile`, or an
  EOF more than max(30 s, 2 %) before the known duration (a network read error the demuxer took for EOF), the engine
  probes the stream URL with OkHttp (`GET`, `Range: bytes=0-0`, redirects **not** followed; `/s/` answers 302 when
  fine) and holds its state meanwhile:
  - 404 / 410 / 403 → `onError(PlaybackFailure(httpStatus))`: the controller re-POSTs `/v1/play` (404 with
    `excludeSourceIds`, 410/403 for a fresh session), as on Android.
  - 2xx/3xx (the URL is fine: dropped connection, CDN link expired mid-file, see "Redirects" below) → the engine
    reloads the same URL at the same position with the same audio/subtitle tracks, up to `MAX_RECOVERIES` (2) per
    `load()`; after that a generic `PlaybackFailure(null, …)` (for premature EOF: `Ended`).
  - Probe unreachable → the last `HTTP error NNN` mpv/ffmpeg logged, else a generic failure.
  - A failing `sub-add` → `PlaybackFailure(status?, subtitleUrl = url)`; the controller detaches it.
  - libmpv missing / `mpv_initialize` failed → `PlaybackFailure(null, "Couldn't start the video player (libmpv): …")`
    on `load()`. `MpvEngine.isAvailable` / `MpvPlayer.isAvailable()` let the UI say so earlier.

**Redirects.** FFmpeg follows the `/s/` 302 and later range requests (seeks, reconnects) may go to the cached CDN
location rather than back through `/s/`. If the CDN link has expired by then, the open fails, the probe of `/s/`
says 302 (fine), and the engine reloads at the same position through `/s/`, which mints a fresh link. That's the
desktop equivalent of Android's "every reconnect goes through /s/".

### An untrusted server

Stream and subtitle addresses come from a server that may be hostile, and mpv can open far more than video.
- `mayOpen()` lets only plain `http://` and `https://` addresses through, http only to the local network. Files, network shares
  and mpv's or FFmpeg's own protocols are reported as a failure.
- `MpvOptions.network(url)` is set before each file: a list of protocols FFmpeg may use, which for an https address leaves out
  http, so redirects and references to it fail; and a list of containers and subtitle formats, which leaves out HLS, DASH and
  concat lists.
- `curl-enabled=no` makes mpv use FFmpeg's http client, because its own libcurl client doesn't know that list.
- `access-references=no`, `load-unsafe-playlists=no`, `autoload-files=no` and `ytdl=no` keep a file from pulling in others. If
  mpv still takes the "video" for a playlist, the engine stops with an error.
- For a server on the local network over http, FFmpeg may follow a redirect to any http address. The prober refuses such a
  redirect, so a failed stream isn't retried through it.

`UntrustedServerIntegrationTest` checks this against a real libmpv.

## Options (MpvOptions.initial) and why

| Option | Value | Why |
|---|---|---|
| `vo` | `gpu-next,gpu` | libplacebo: HDR10/HLG/DV tone-mapping, best scaling; `gpu` as fallback |
| `gpu-api` | `auto` | D3D11 on Windows |
| `hwdec` | `auto-safe` | hardware decode where it's known-good, else software (mpv decodes everything) |
| `target-colorspace-hint` | `yes` | lets an HDR-enabled Windows display switch to HDR10 output |
| `force-window` | `yes` | black window before the first frame; OSC can draw while loading |
| `keep-open`, `idle` | `yes` | last frame stays at the end (seek back works, like ExoPlayer ENDED); core stays alive between files |
| `ytdl`, `config`, `load-scripts`, `terminal`, `input-terminal` | `no` | never spawn yt-dlp for http URLs, ignore the user's mpv.conf/scripts |
| `osc`, `input-default-bindings`, `input-builtin-bindings`, `input-cursor`, `osd-level`, `cursor-autohide` | off / `0` (overlay mode), on (built-in mode) | our Compose overlay drives the UI, or mpv's OSC in fallback mode |
| `input-vo-keyboard` | `no` | keys always come from AWT (an embedded child window doesn't reliably get focus) |
| `cache`, `demuxer-max-bytes`, `demuxer-max-back-bytes`, `demuxer-readahead-secs`, `cache-pause-initial` | yes, 400 MiB, 100 MiB, 120 s, no | smooth seeks/Wi-Fi hiccups; start fast |
| `user-agent` | `ftbtv-windows/<version>` | |
| `network-timeout`, `tls-verify` | 30, yes | |
| `hr-seek` | `yes` | exact seeks (resume positions, ±10 s) |
| `volume`, `volume-max` | 100, 100 | |
| `audio-spdif` | `ac3,eac3,dts,dts-hd,truehd` only when the passthrough setting is on, else empty | AVR bitstreaming |
| `sub-ass-override=force`, `sub-font-size`, `sub-color`, `sub-bold`, `sub-margin-y`, `sub-border-style`, `sub-back-color`, `sub-outline-size`/`-color`, `sub-shadow-*` | from `SubtitleStyle` | same look as Android's TV values: sizes are the TV fractions × 720 (Medium = 38 = mpv's default), position = bottom fraction × 720 (Low 29 / Normal 58 / High 115), box = `background-box` with `#99000000`/`#FF000000` |
| `sub-auto`, `audio-file-auto`, `cover-art-auto`, `autoload-files` | `no` | don't look for files next to an http URL |
| `access-references`, `load-unsafe-playlists`, `ordered-chapters-files`, `resume-playback` | no, no, empty, no | a file must not make mpv open others |
| per file: `stream-lavf-o`, `demuxer-lavf-o` | protocol and format lists | see "An untrusted server" |
| per file: `alang`, `slang`, `subs-fallback`, `subs-fallback-forced`, `subs-with-matching-audio`, `aid/sid/vid` | see Engine | |

Screenshots aren't bound in overlay mode; in built-in mode the screenshot keys are swallowed by the host.
Unknown options are logged and ignored; renamed ones have a fallback name (`sub-outline-size` → `sub-border-size`).

## Video host (`video/MpvVideoWindow`)

```kotlin
@Composable
fun MpvVideoWindow(
    engine: MpvEngine,
    title: String,
    fullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    onCloseRequest: () -> Unit,
    onKeyEvent: (KeyEvent) -> Boolean = { false },
    hideControlsAfterMs: Long = 3_000,
    onWindowCreated: (JFrame) -> Unit = {},
    overlay: @Composable MpvOverlayScope.() -> Unit,   // controlsVisible, isFullscreen, showControls(), holdControls(), toggleFullscreen()
)
```

- A plain Swing `JFrame` holds an `MpvCanvas` (heavyweight `java.awt.Canvas`). Once its native window exists, its id
  (`Native.getComponentID`: HWND / X11 window) is handed to `engine.attachVideo(wid)`, which sets `wid` and runs
  `mpv_initialize` (anything called before, e.g. `load`, is queued). mpv creates a child window and keeps it sized.
- Compose can't draw over that heavyweight surface, so the controls live in a **transparent, undecorated
  `ComposeDialog` owned by the frame** (owned ⇒ always above it, minimised with it, no taskbar button), created with
  `DialogWindow(create = …)` inside the caller's composition, so CompositionLocals (theme, view models) flow in. It
  tracks the canvas' screen bounds (component/window listeners: move, resize, minimise, fullscreen). Its root is
  filled with black at alpha 1/255: invisible, but it makes every pixel hit-testable (fully transparent pixels of a
  Windows layered window are click-through, and we need mouse moves everywhere for the auto-hide).
- Cursor + controls auto-hide after 3 s without mouse/keyboard activity (`controlsVisible`, blank cursor);
  `holdControls(true)` keeps them (e.g. while paused or a panel is open). Double-click toggles fullscreen.
- **Keyboard to one place**: whenever the frame is activated the overlay is brought to front (takes focus); keys reach
  `onKeyEvent` after the overlay's focused children, and a `KeyEventDispatcher` forwards keys that still land on the
  frame. Unconsumed F11 / Alt+Enter toggle fullscreen, Esc leaves it.
- Fullscreen: `FullscreenController`, borderless on the frame's monitor without recreating the peer (that would
  destroy mpv's window): on Windows the vlcj technique (strip `WS_CAPTION|WS_THICKFRAME`, `SetWindowPos` to the
  monitor rect, restore styles/rect/maximised state on exit); elsewhere it maximises.
- Lifetime: leaving composition **releases the engine** (before the canvas' native window is destroyed; also guarded
  in `MpvCanvas.removeNotify`) and disposes the frame. One engine per window.
- No translucency (X11 without a compositor): the overlay becomes an opaque 140 px strip at the bottom of the video.

**Fallback mode, "Use mpv's built-in controls"** (`MpvSettings.builtInControls = true`): no overlay window; mpv's OSC
and default bindings are on. AWT keys are forwarded with `keypress` (`MpvKeys`), except q/Q/Ctrl+C/Ctrl+W
(→ `onCloseRequest`; mpv's own `quit` would kill the core), f/F11/Alt+Enter (→ `onFullscreenChange`), Esc (leave
fullscreen) and the screenshot keys (dropped). The OSC's fullscreen button / double-click flip mpv's `fullscreen`
property, which the window mirrors (`engine.mpvFullscreen`). The OSC is a Lua script: `engine.oscAvailable` is false on
Lua-less builds (conda-forge's Linux mpv); the shinchiro Windows build has Lua (checked in its strings).

An in-window variant (controls drawn in the same window as the video) isn't provided: it would need mpv's render API
(`mpv_render_context` with OpenGL/D3D11 into a Skia surface), a much bigger and riskier job than the owned window.

## Device profile

`DesktopDeviceProfileMapper.map(DesktopCapabilities(model, displays, audioPassthrough), quality)`:
`formFactor=tv` (a big screen: quality defaults to `best`, no phone heuristics on the server), max resolution = the
largest attached display by area (physical pixels: AWT display mode, or bounds × scale), landscape, ≥ 3840 wide or
≥ 2160 tall ⇒ at least 3840x2160; 1920x1080 when headless. `videoCodecs` h264/hevc/av1/vp9/mpeg2 + `mpeg4`/`vc1`,
`hdr` hdr10/hdr10plus/hlg/dv, `dolbyVisionProfiles` [5, 8] (libplacebo RPU reshaping; P7 falls back to its HDR10
base layer server-side), all nine audio codecs decoded, `audioPassthrough` the five bitstream codecs only when the
setting is on, containers mkv/mp4/webm/ts + `avi`.

## Wiring

`:app` creates the engine in `PlayerWiring.kt` (settings, last volume, "Use mpv's built-in player controls") and hosts the window in
`player/PlayerScreen.kt`. `playerViewModel.player as? MpvEngine` gives the screen its engine; `PlayerEngine.player` is the
engine itself. Audio passthrough is off by default on Windows. The launcher sets
`-Dsun.awt.noerasebackground=true` (no flashes over the video on resize) and `-Dftbtv.mpvDir=<install dir>\mpv`.

## Tests

```bash
cd desktop
./gradlew :mpv:test                       # unit tests with a fake libmpv
FTBTV_MPV_IT=1 ./gradlew :mpv:test        # plus integration tests against a real libmpv, without video or audio output
```

The integration tests need a Linux libmpv with client API 2.x in `FTBTV_MPV_DIR` (default `~/.cache/ftbtv-desktop/libmpv-linux/lib`)
and ffmpeg (`FTBTV_FFMPEG`, default the one on the `PATH`) to make a one-minute test video. They cover playback through a redirect, track
selection and preferred languages, seeking, playing to the end, side-loaded subtitles, and re-resolving after 404 and 410 with the
shared `PlaybackController`. One way to get such a libmpv without installing it system-wide is conda-forge's `mpv` package:
`micromamba create -p ~/.cache/ftbtv-desktop/libmpv-linux -c conda-forge mpv`.

`xvfb-run -a -s "-screen 0 1600x900x24" ./gradlew :mpv:videoHostSmoke` opens the real video window on a virtual X screen and saves
pictures to `build/smoke/` (`-PsmokeMode=builtin` for mpv's own controls). It needs the test video from an integration run and a
libmpv with X11 output, which conda-forge's doesn't have; Ubuntu's `libmpv1` or `libmpv2` works.

## To check on a real PC

The automated tests run on Linux and under wine without a GPU. They can't cover the following, so look at these on Windows after
changing the engine or the video window:

1. **HWND embedding** (`wid` + d3d11): mpv creates a child of the AWT canvas HWND; resizing/fullscreen relies on
   mpv following the parent's client rect. Watch for a black or stale frame after resize/DPI change and for AWT
   erasing over it (`-Dsun.awt.noerasebackground=true`). If Java2D's D3D pipeline fights with it, try `-Dsun.java2d.d3d=false`.
2. **Transparent overlay**: Compose's transparent `ComposeDialog` over a D3D11 swapchain. If the overlay shows a black
   background instead of the video (skiko render API/driver dependent), try `-Dskiko.renderApi=OPENGL` or SOFTWARE;
   the user-facing escape hatch is "Use mpv's built-in controls". Click-through relies on the alpha-1/255 fill.
3. **Focus/activation**: the owned overlay takes focus when the frame is activated (`toFront`), so the frame's title
   bar can look inactive; Alt+Tab, taskbar clicks and focus after fullscreen toggles need checking. Media keys
   (keyboard play/pause) aren't wired (AWT doesn't deliver them; would need SMTC or a low-level hook).
4. **DPI scaling**: overlay bounds come from AWT logical coordinates (`canvas.locationOnScreen` + size). Fine on one
   monitor; moving between monitors with different scale factors may offset/resize the overlay until the next move.
   The device profile reads physical pixels (display mode, or bounds × scale).
5. **Fullscreen**: Win32 style stripping on an AWT frame (vlcj's approach); AWT insets must update after
   `SWP_FRAMECHANGED`. Check the taskbar hides, the overlay follows, and restore returns to the old rect/maximised state.
6. **d3d11 + HDR**: `target-colorspace-hint=yes` switches HDR10 output only when Windows HDR is on; check SDR displays
   (tone mapping) and HDR displays (no washed-out colours, the overlay looks right on an HDR swapchain).
   DV profile 5 relies on libplacebo reshaping.
7. **Audio**: `audio-spdif` with WASAPI uses exclusive mode; other apps' sound stops while it plays, and a device that
   claims support but fails gives silence. mpv should fall back to PCM when spdif init
   fails (verify). Volume uses mpv's software volume (100 max).
8. **Hardware decoding**: `auto-safe` (d3d11va); exotic GPUs/drivers may need `hwdec=no` (`MpvSettings.hardwareDecoding`).
9. **Size**: the shinchiro `libmpv-2.dll` is ~123 MB (static FFmpeg etc.).
10. **Screensaver**: mpv's `stop-screensaver` should keep the display awake while playing in embedded mode; check.
11. **Locale**: `mpv_create` needs `LC_NUMERIC=C`; set via ucrtbase/msvcrt `setlocale` on Windows (best effort), which
    should be a no-op there.
