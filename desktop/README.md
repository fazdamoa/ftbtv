# ftbtv for Windows

A Compose Multiplatform (JVM) app for Windows 10/11 x64. It **compiles the Android app's shared code directly**: the same
API client, repositories, playback logic and ViewModels run on both. Video is played by libmpv.

You don't need any of this to use ftbtv: ready-made installers are on the project's Releases page. To build one without
installing anything but Docker, see [`../builder/README.md`](../builder/README.md).

| Directory | What |
|---|---|
| `app/` | `main()`, the window and all screens |
| `core/` | desktop versions of the few Android-only files, compiled together with `../android/core` |
| `mpv/` | the libmpv engine and the video window ([README](mpv/README.md)) |
| `packaging/` | installer, launcher exe, smoke test ([README](packaging/README.md)) |

## Build and test

You need a JDK 17 (`JAVA_HOME`, or `java` on the `PATH`) and nothing else: building the jars and running the tests works on
Linux, macOS and Windows. The installer is built on Linux.

```bash
cd desktop
./gradlew test                    # unit tests (including Android's tests of the shared code) and headless UI tests
./gradlew :app:run                # run it on this machine, as a dev build (demo mode, HTTP logging)
./gradlew :app:stageWindows       # app/build/stage/windows/, the input of the installer
packaging/build-installer.sh --stage     # → build/dist/ftbtv-windows-<code>-<name>.exe (Linux x86-64)
```

The UI tests write a picture of every screen to `app/build/screenshots/`.

| Gradle property | What |
|---|---|
| `-Pftbtv.serverUrl=https://media.example.com` (or env `FTBTV_SERVER_URL`) | bakes in a server address; the app then starts at the sign-in screen |
| `-Pftbtv.repoUrl=https://…` (or env `FTBTV_REPO_URL`) | project page, for the source and releases links in Settings; none if unset |
| `-Pftbtv.updateKey=…` (or env `FTBTV_UPDATE_KEY`) | public key that updates must be signed with (base64 X.509, Ed25519). Without it the app doesn't install updates |
| `-Pftbtv.dev=true` | a dev build: demo mode and HTTP logging, also when staged |

Versions of the libraries are in `gradle/libs.versions.toml`. Keep Kotlin, coroutines, serialization, Retrofit/OkHttp and
zxing the same as in `../android/gradle/libs.versions.toml`. The app's version is in `version.properties` and independent
of Android's; raise both values for a release.

## First start and the server address

Without a baked-in address the app opens on "Connect to your server" (`app/.../server/ServerSetupScreen.kt`). The address can
be changed later from the sign-in screen and in Settings → Server. Validation, the check of `/healthz` and the rule that
`http://` is only allowed on the local network are shared with Android (`ServerAddress`, `ServerChecker`, `CleartextGuard`,
`ServerSetupViewModel`).

## The server isn't trusted

People connect this app to any server somebody tells them about, so nothing a server sends may do more than show or play
something:

- **Updates** need the publisher's signature (below).
- **Video and subtitle addresses** must be http(s) and follow the http rule before mpv gets them (`mayOpen` in `:mpv`). mpv gets a
  list of protocols without plain http when the server uses https, and may not open files, playlists or references. See
  [`mpv/README.md`](mpv/README.md#an-untrusted-server).
- **Images** are only loaded from the web, and **links** that open in the browser are compiled in.
- **Logs** never contain the tokens in stream and subtitle addresses (`LogRedactor`, installed first thing in `main()`).

## Modules and shared source

`app → core:ui → core:player → core:data → core:model`, and `app → mpv → core:player`.

Each `:core:*` module adds `../android/core/<module>/src/main/java` as a source directory and **excludes** the files that need
Android (see each `build.gradle.kts`). Replacements are in the module's own `src/main/kotlin`, with the same package and
public API, so the shared code that uses them compiles unchanged. Exclude patterns apply to every source directory, so
replacements have different file names (`Desktop*.kt`).

| Excluded Android file | Desktop replacement |
|---|---|
| `data/DataModule.kt` | `DesktopDataModule.kt` (`DataModule`, `BuildInfo`) |
| `data/auth/DataStoreTokenStore.kt`, `SecretCipher.kt` | `auth/DesktopTokenStore.kt`, `TokenProtector.kt` |
| `data/downloads/DownloadRepository.kt` | `downloads/DesktopDownloadRepository.kt` (always empty: no offline downloads on Windows) |
| `data/update/SystemApkLauncher.kt`, `ApkUpdateVerifier.kt` | `update/WindowsInstallerLauncher.kt`, `WindowsUpdateVerifier.kt` |
| `player/PlayerModule.kt` | `DesktopPlayerModule.kt` |
| `player/ExoPlayerEngine.kt`, `DeviceProfileDetector.kt`, … | `:mpv` |
| `ui/di/AppContainer.kt` | `di/DesktopAppContainer.kt` |
| `ui/components/Brand.kt`, `PreviewImages.kt` | `components/DesktopBrand.kt`, `DesktopPreviewImages.kt` |
| `ui/components/SubtitleStyles.kt`, `VideoSurface.kt` | none: mpv draws subtitles and video |

Two tricks let a few files compile unchanged: `:core:player` has an empty `androidx.media3.common.Player` interface (an engine
returns its video handle as one), and DataStore is `compileOnly`, because `SettingsStore.kt` and `TrackMemory.kt` also contain
the Android implementations.

**A new Android import in a shared file breaks this build.** Find them with

```bash
grep -rlE '^import (android\.|androidx\.(datastore|core|media3|activity))' ../android/core/*/src/main
```

and either move the Android-only part to its own file and exclude it here, or add a replacement. A field added to `AppSettings`
must also be mapped in `core/data/.../settings/JsonStores.kt`; a test fails until it is.

## Files on the user's PC

| What | Windows | Elsewhere (dev, tests) | Override |
|---|---|---|---|
| Sign-in, settings, track choices, window position | `%APPDATA%\ftbtv-app\` | `~/.config/ftbtv-app-dev/` | `-Dftbtv.dataDir` |
| Update downloads, image cache | `%LOCALAPPDATA%\ftbtv-app\cache\` | `~/.cache/ftbtv-app-dev/` | `-Dftbtv.cacheDir` |
| libmpv | `<install dir>\mpv` | `~/.cache/ftbtv-desktop/mpv` | `-Dftbtv.mpvDir` |

Access and refresh tokens are encrypted with Windows DPAPI for the current user. On other systems, which are only used for
development, they are stored as plain text in a file only the user can read.

## Updates

Settings → Updates asks the server (`GET /v1/app/update?platform=windows`) and downloads the installer it offers. The app
installs it only if all of this holds (`WindowsUpdateVerifier`):

- the file has the SHA-256 the server announced;
- the server passed on a `signature`, and it's valid for this version and hash with the key compiled into the app;
- the version is newer than the installed one.

Everything is checked after the download and again right before the start, with the file locked against changes
(`WindowsInstallerLauncher`). If something doesn't fit, the file is deleted and the app offers the project's releases page, if one
was compiled in. Otherwise it starts the installer with `/S /RELAUNCH` and quits; the installer waits for the app to close,
replaces it and starts it again.

[`builder/build.sh`](../builder/README.md#the-signing-keys) makes the key and the signature. A build made by hand with
`packaging/build-installer.sh` isn't signed and, without `FTBTV_UPDATE_KEY`, installs no updates.

## Staging contract

`:app:stageWindows` writes `app/build/stage/windows/` for the packaging scripts:

- `lib/*.jar`: the app's jar, then the runtime classpath with the Windows x64 natives of Skiko.
- `app.properties`: `mainClass`, `classpath` (jar names, `;`-separated), `versionCode`, `versionName`, `jvmOptions`, and
  `jreModules` (a jlink module list, not used at present).

## Writing screens

- One package per feature in `app/src/main/kotlin/app/ftbtv/desktop/`; destinations are registered in `shell/Shell.kt`,
  sidebar entries in `shell/Sections.kt`.
- ViewModels come from the shared factories: `val vm = ftViewModel(key = id) { detailViewModel(id) }`.
- Split a screen into a stateful wrapper and a stateless `XxxContent(state, actions)`, and draw the latter in a test with
  `Screenshots.capture("name") { XxxContent(sample) }`. `FakeFtbtvApi` has sample data. Tests of stateful screens need
  `WithTestLifecycle { }`, because a headless scene has no lifecycle.
- The player opens its own native window at the main window's place, which is hidden meanwhile. See
  `player/PlayerScreen.kt` and [`mpv/README.md`](mpv/README.md).

## Licence

GPL-3.0, like the rest of the project. What ships with the installer and under which licences:
[`packaging/licenses/THIRD-PARTY-NOTICES.txt`](packaging/licenses/THIRD-PARTY-NOTICES.txt).
