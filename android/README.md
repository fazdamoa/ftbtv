# ftbtv for Android

One APK for phones, tablets and TVs (Android 8.0 and newer): a Material 3 phone UI and a Compose for TV UI on shared core
modules. `MainActivity` picks the UI at runtime. The app talks to your own ftbtv server; the API is described in
[`../docs/api.md`](../docs/api.md).

You don't need to build anything to use ftbtv: ready-made APKs are on the project's Releases page, and your server offers
them at `/get`. Build it yourself if you want to change it, or to bake in your server's address.

## Build

You need JDK 17 and the Android SDK (platform 35; set `ANDROID_HOME` or put `sdk.dir=…` in `local.properties`).
Opening this folder in Android Studio works too.

```bash
cd android
./gradlew :app:assembleDebug       # app/build/outputs/apk/debug/
./gradlew :app:assembleRelease     # minified; app/build/outputs/apk/release/
./gradlew testDebugUnitTest        # all unit and UI tests (no device or emulator needed)
```

APKs are named `ftbtv-<versionCode>-<versionName>.apk`. The version is set in `version.properties` and nowhere else; bump
**both** values for every release. The debug build installs next to the release build (`app.ftbtv.debug`).

With little memory, add `--max-workers=1`.

### Baking in a server address

By default the app asks for the server's address on first start. To skip that screen for the people you hand the APK to:

```bash
./gradlew :app:assembleRelease -Pftbtv.serverUrl=https://media.example.com   # or FTBTV_SERVER_URL=… in the environment
```

It stays changeable in Settings. Such a build can also open the server's TV sign-in links (`…/link?code=…`, the QR code on
the TV) in the app; the generic build leaves them to the browser.

`-Pftbtv.repoUrl=https://github.com/you/ftbtv` (or `FTBTV_REPO_URL`) adds the "Source code" and releases links in Settings.

### Signing

Release builds are unsigned unless a key is configured. Set these in the environment, or put the names in brackets in
`keystore.properties` next to this file (ignored by git):

| Environment | `keystore.properties` |
|---|---|
| `FTBTV_KEYSTORE` (path to the keystore) | `storeFile` |
| `FTBTV_KEYSTORE_PASSWORD` | `storePassword` |
| `FTBTV_KEY_ALIAS` | `keyAlias` |
| `FTBTV_KEY_PASSWORD` | `keyPassword` |

Keep the key: Android only installs an update that is signed with the same key as the installed app. That also means an
APK you built can't update one from the Releases page, or the other way round; uninstall first.

## Modules

| Module | What's in it |
|---|---|
| `:core:model` | kotlinx.serialization types for every body in `docs/api.md`. Unknown keys and enum values are tolerated. |
| `:core:data` | Retrofit API and its in-memory fake, HTTP clients, token storage and refresh, settings, downloads, app updates, the server address rules. |
| `:core:player` | `ExoPlayerEngine` (Media3 with Jellyfin's FFmpeg audio decoder), `PlaybackController` (the play state machine), device profile detection, track preferences. |
| `:core:ui` | Design tokens and `FtTheme`, shared composables, **all ViewModels and their UI state**, navigation `Route`s, `AppContainer` (manual dependency injection). |
| `:feature:mobile` | Phone and tablet UI: `MobileApp()`, downloads, Cast. |
| `:feature:tv` | TV UI: `TvApp()`, navigation rail, focus handling. |
| `:app` | `FtbtvApp`, `MainActivity`, manifest, R8 rules, icons. |

Dependencies point one way: `feature → core:ui → core:player → core:data → core:model`. Feature modules never use Retrofit
or ExoPlayer directly.

**The Windows app compiles the `core` sources too** (see [`../desktop/README.md`](../desktop/README.md), "Shared
source"). A new `import android.*`, `androidx.datastore`, `androidx.core` or `androidx.media3` in a shared `core` file
breaks it: put Android-only code in its own file and exclude that file in the desktop build.

## Adding a screen

1. Put the logic in a ViewModel in `core/ui/vm`: one `@Immutable` state class exposed as a `StateFlow`, plain functions as
   actions, errors as ready-to-show text (`Throwable.apiError.userMessage`). Add a one-line factory to
   `di/ViewModelFactories.kt`. Both UIs should be able to use it; focus, scroll and open sheets stay in the feature module.
2. Add a `@Serializable` destination to `core/ui/nav/Routes.kt`.
3. In the feature module, split the screen into a stateful route and a stateless `XxxContent(state, actions)`:
   ```kotlin
   composable<Route.Person> { entry ->
       val route = entry.toRoute<Route.Person>()
       val vm = ftViewModel(key = route.personId) { personViewModel(route.personId) }
       val state by vm.state.collectAsStateWithLifecycle()
       PersonContent(state, PersonActions(onOpen = { nav.navigate(Route.Detail(it.id)) }, onRetry = vm::retry))
   }
   ```
   (`feature/mobile/nav/MobileRoutes.kt` and `feature/tv/TvApp.kt` hold the two navigation graphs.)
4. Add the content to `MobileScreenshotTest` / `TvScreenshotTest` with sample state; `FakeFtbtvApi(latencyMs = 0)` gives
   realistic data. On TV, also check that something is focused on entry and that every control can be reached with the D-pad
   (`TvFocusTest`, `TvServerScreenTest`).
5. Need a new endpoint? Add it to `FtbtvApi`, `RetrofitFtbtvApi`, `SwitchableFtbtvApi` and `FakeFtbtvApi`, and a JSON fixture
   to `core/model/src/test/resources/fixtures`.

Use the tokens in `core/ui/theme/Tokens.kt` (`FtColors`, `FtType`, `FtSpacing`, `FtShapes`; TV sizes in `TvType` and
`TvDims`) instead of raw values. The UI is dark only. Keep TV content inside `FtSpacing.tvSafeHorizontal`/`tvSafeVertical`.

## Screenshots without a device

```bash
./gradlew recordRoborazziDebug     # or :feature:tv:recordRoborazziDebug
```

writes a PNG of every screen to `feature/*/build/screenshots/`. They are for looking at; none are kept in git, and the
normal test run doesn't need them. Artwork is downloaded from TMDB once into `build/`; offline you get placeholders.
Robolectric renders with SDK 34, because SDK 35 needs a newer JDK.

## Demo mode

Debug builds offer **demo mode** on the first screen: every call goes to `FakeFtbtvApi` and no server is needed. Playback
uses open films from the Blender Foundation. A few titles are scripted: anything in the library plays at once, anything else
goes through "searching → downloading → ready" first, *Everything Everywhere All at Once* has no source (so you can try
Request), and *Pulp Fiction*'s first source is gone (so the player retries with another). Any user name signs in; the
password `wrong` fails.

## How things work

**Server address.** `ServerAddress.parse` (`core/data/net`) is the only place that decides what an address may look like:
`https://` is assumed, paths are dropped, and `http://` is accepted only for addresses on the local network.
`ServerSetupViewModel` checks `GET /healthz` before saving one. An empty address means "not set up": the first-run screen is
shown and requests fail without touching the network. The manifest has to allow plain http, because home servers aren't known at
build time; `CleartextGuard`, installed in every HTTP client, refuses it for anything else, and refuses redirects from https to
http. Only publicly trusted certificates are accepted, not self-signed ones or those of a private certificate authority. (Downloads run in Android's
DownloadManager: their start address is checked, the redirects it follows are not.)

**The server isn't trusted.** People can type any address, so whatever a server sends is treated as hostile: addresses to play,
load or download must pass `ServerAddress.webUrl` (web addresses only, never files or content providers), images go through
`WebImagesOnly`, downloads always get one of four video types, the access token only goes to the configured server's own
origin, and plain http only to an address that really is local, whatever its name says. Keep to that when you use a new field
from a response.

**Sign-in.** Access and refresh tokens are encrypted with a key in the Android Keystore. `TokenAuthenticator` refreshes once per
expiry however many requests hit 401; a refused refresh signs out. A TV shows a code that a signed-in phone approves in
Settings → Sign in a TV, or in any browser at `/link`.

**Playback.** `PlaybackController` sends the device's profile to `POST /v1/play`. A 202 answer is polled until its job is ready.
The stream URL redirects to the file on every reconnect or seek. If a source has gone (404) it asks again without that source;
on an expired link (403/410) it starts a new session; both resume at the same position, up to twice. Audio and subtitle choices
are remembered per show. Progress is reported on start, every 10 s, and on pause, stop and end.

**Updates.** `AppUpdater` asks the server (`GET /v1/app/update`) and downloads the APK. It opens the system installer only if the
file has the announced SHA-256 and `ApkUpdateVerifier` accepts it: same package, same signing certificate, newer version. Both
are checked again right before every launch. A server can therefore offer an update, but not one that you didn't sign.

**TV focus.** Back goes from content to the rail, to Home, to "Press Back again to exit". Going back to the content returns to
the element you left. Never disable or remove a control while it is focused, or the D-pad focus is lost.

**Media3 and FFmpeg.** Jellyfin publishes the FFmpeg decoder for specific Media3 versions; bump `media3` and `jellyfinFfmpeg`
in `gradle/libs.versions.toml` together.

## Licence

GPL-3.0, like the rest of the repository; the APK links Jellyfin's GPL-3.0 FFmpeg decoder. This product uses the TMDB API but
is not endorsed or certified by TMDB.
