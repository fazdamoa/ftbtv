# Name, logo and colours

**What you get:** your own name, logo and accent colour in the web app, the install and admin pages, and the Android,
TV and Windows apps.

**What's a setting:** only the name of the person who runs the server (`SERVER_OWNER`), used in "ask … for an invite".
Everything else here is code. The web part takes effect with your server; for the apps you have to [build your
own](../building-apps.md).

You may call your version what you like and share it under the [GPL-3.0](../../LICENSE). Leave the licence notices and
the TMDB sentence in place.

## Accent colour

The colour is written down once per interface. Three values belong together: the colour, a darker one, and the text on
it.

| Where | What to change |
|---|---|
| Android, TV and Windows | `Accent`, `AccentDim`, `OnAccent` in `android/core/ui/src/main/java/app/ftbtv/core/ui/theme/Tokens.kt` |
| Glow behind the phone's sign-in | `loginGlow()` in `android/feature/mobile/…/login/LoginScreens.kt` |
| Android's own controls | `ft_accent` in `android/app/src/main/res/values/themes.xml` |
| Hovered button on Windows | `AccentHover` in `desktop/app/…/desktop/components/Buttons.kt` |
| Web app | `--accent`, `--accent-dim`, `--on-accent` at the top of `server/app/static/web/app.css`, `.btn.primary:hover`, and `rgba(255,112,89,.25)` in `.spin` (the ring of the loading spinner: the accent as decimal numbers) |
| `/get` | `_CSS` in `server/app/install_page.py`: `--accent`, `--accent-fg`, once for dark and once for light |
| `/join`, `/link` | the style block in `server/app/auth/join.py` and `server/app/auth/link.py`, dark and light |
| `/admin` | `CSS` in `server/app/admin/web.py`, dark and light |

`OnAccent` is the text on buttons. Check the contrast of each pair with any contrast checker; it should be at least
4.5 to 1. On a TV, the accent is also what shows which item is selected, so it has to stand out from across the room.

To find what you missed: `grep -rniE 'ff7059|bf4630|255, ?112, ?89' android/*/ desktop server/app`.

## Font

[Figtree](https://github.com/erikdkennedy/figtree) in the apps and the web app. To use another one, replace `figtree.ttf` in the three places
[THIRD-PARTY.md](../../THIRD-PARTY.md) lists, with a variable font that has all weights, and run the screenshot tests: a wider font
makes lines wrap. Android TV draws the interface at 1080p even on a 4K TV, so avoid thin weights there.

## Name

| Where | What to change |
|---|---|
| Under the icon on Android | `app_name` in `android/app/src/main/res/values/strings.xml` |
| In the apps | `BRAND_NAME` in `Tokens.kt` |
| Web app on a home screen | `name` and `short_name` in `_MANIFEST`, and the title and `apple-mobile-web-app-title` in `shell_html()`, all in `server/app/webapp.py` |
| Windows | `APP_NAME` in `desktop/packaging/installer/ftbtv.nsi` and `desktop/packaging/launcher/ftbtv.c`; `FileDescription` and `ProductName` in `ftbtv.rc` |

Some sentences contain the name as plain text. This lists them, with some false hits:

```bash
grep -rnE '"[^"]*\bftbtv\b[^"]*"' --include=*.kt android/*/ desktop | grep -vE '/build/|/test/|import |package '
grep -rnE '\bftbtv\b' server/app/static/web/*.js server/app/install_page.py server/app/auth server/app/admin server/app/webapp.py
```

**Don't rename** what programs rely on. None of it is visible to people:

- app files: `ftbtv-<code>-<name>.apk` and `ftbtv-windows-<code>-<name>.exe`. The server only recognises
  these.
- the Kotlin package `app.ftbtv`, and the Android `namespace`
- the database `ftbtv.db`, the browser's `ftbtv.auth`, `ftbtv.settings` and `ftbtv-owner`
- the words inside signing keys in `playback/tokens.py`, `subtitles/tokens.py` and `TokenProtector.kt`
- the `ftbtv` script and Docker's names

A search-and-replace over the whole repository breaks all of these.

## Logo

`design/logo/emblem.svg` is the source of the mark, and `TEXT` in `design/logo/make_logo.py` is the word next to it.
Change those, then let the scripts make every size. [design/logo/README.md](../../design/logo/README.md) has the
commands. They need Python, Playwright's Chromium and the Outfit font (or another font file).

Afterwards, by hand:

1. If the word got wider or narrower, `make_logo.py` prints its size, such as `wordmark 287.4x74.0`. Put those numbers
   in place of `237.9` and `75.0` in `Brand.kt` (Android), `DesktopBrand.kt` (Windows) and `brand()` in
   `server/app/install_page.py`.
2. Copy the pictures for the Windows app:

   ```bash
   B=desktop/core/ui/src/main/resources/ftbtv/brand
   cp server/app/static/brand/emblem.png "$B/emblem_256.png"
   cp server/app/static/brand/wordmark.svg "$B/wordmark.svg"
   ```

   Then add `width="287.4" height="74.0"` (your numbers) to the `<svg` tag of that last file, as it had before.
3. The dark tile behind the icon is `NAVY` in `make_emblem.py`, in `desktop/packaging/icons/make_icons.py`, and in the
   background of `render_banners.sh`.

The pictures of the apps on `/get` are in `server/app/static/demo/`.

## An app id of your own

The app id decides whether Android sees two apps as the same one. Give your build its own id if you want to publish
it, or have it next to the original on one device. Do it before the first person installs it, because it can't be
changed later without everyone installing again.

- **Android**: only `applicationId` in `android/app/build.gradle.kts`, for example `com.example.alextv`. Leave
  `namespace` and the Kotlin packages alone.
- **Windows**: `APP_ID`, `APP_EXE`, `AUMID` and `RUNNING_MUTEX` in `desktop/packaging/installer/ftbtv.nsi`, the same
  values in `desktop/packaging/launcher/ftbtv.c`, `APP_DIR_NAME` in `DesktopPaths.kt`, and the names in
  `build-installer.sh`, `ftbtv.rc`, `ftbtv.manifest` and `packaging/smoke/`. More work, and rarely needed; the display
  name alone usually does.

## Check it

- Server: `cd server && uv run pytest`, then open `/`, `/signin`, `/get`, `/join`, `/link` and `/admin/login`, with
  the system in light and in dark mode.
- Apps: [screenshots](tv-and-app-look.md#look-at-a-change-without-a-device). Then install a build and look at the
  icon, the TV's launcher banner and the sign-in screen.

## Keep it when you update

Work on [your own fork](../customising.md#keeping-your-changes-when-you-update). The name and colours touch many
files, so expect conflicts now and then. Make them one commit. For pictures, keep yours; if `emblem.svg` or a script
changed, run the scripts again.

## Prompt for a coding agent

> Read AGENTS.md and docs/guides/branding.md. Rename this app to "NAME" and change the accent colour to #RRGGBB, in
> the web app, the server's pages, and the Android, TV and Windows apps. Pick a darker variant and a text colour with
> a contrast of at least 4.5:1, for dark and light. Don't rename file names, packages, storage keys or anything in the
> guide's "Don't rename" list. Don't touch the logo. Run the server tests, make the screenshots for Android and
> desktop if this machine can run Gradle, and show me a list of places where the old name is still visible.
