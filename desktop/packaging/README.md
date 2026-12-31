# Windows installer

Builds a per-user NSIS installer with a native launcher, a bundled Java runtime and libmpv, on Linux. No Windows, wine or root
needed.

```bash
cd desktop
packaging/build-installer.sh --stage                    # build the jars, then the installer
packaging/build-installer.sh                            # reuse the jars from the last time
packaging/build-installer.sh --portable                 # also ftbtv-<versionName>-portable.zip
packaging/build-installer.sh --notes "Faster start."    # release notes, shown in the app's update screen
packaging/smoke/smoke-test.sh                           # install, run, update and uninstall it under wine (below)
```

You need an x86-64 Debian or Ubuntu machine with a JDK 17 or newer, `python3-pil`, `curl` and `xz-utils`, and about 2 GB of free
disk space. If you'd rather not install those, use the container in [`../../builder`](../../builder/README.md).

| Environment variable | What |
|---|---|
| `FTBTV_SERVER_URL` | with `--stage`: server address to bake into the app |
| `FTBTV_REPO_URL` | the project page (`https://…`), shown for the app in Windows' settings and, with `--stage`, linked in the app. Left out if unset |
| `FTBTV_UPDATE_KEY` | with `--stage`: public key that in-app updates must be signed with (see [`../README.md`](../README.md#updates)) |
| `FTBTV_CACHE` | toolchain folder, default `~/.cache/ftbtv-desktop` |
| `FTBTV_TOOLCHAIN_MIRROR` | see "Toolchain" |
| `FTBTV_MIN_FREE_MB` | refuse to build with less free disk space, default 2000; 0 = don't check |
| `FTBTV_KEEP_WORK=1` | keep the unpacked install tree in `build/packaging/payload/` |

Output in `desktop/build/dist/`:

| File | What |
|---|---|
| `ftbtv-windows-<versionCode>-<versionName>.exe` | the installer. Keep the name: servers recognise it |
| `….exe.sha256` | its hash, as a `sha256sum` line |
| `ftbtv-windows-<versionCode>-<versionName>.txt` | release notes; created empty, an existing file is kept |

To offer it on your own server, see [Putting them on your server](../../docs/building-apps.md#putting-them-on-your-server).

The version comes from `desktop/version.properties`. Raise both values for a release: installed apps compare `versionCode`,
which must stay below 65536 to fit the Windows version resource.

## Unsigned: the SmartScreen warning

The installer isn't code-signed, so Windows shows "Windows protected your PC" on the first install: **More info → Run anyway**.
Some browsers also want you to confirm the download. Updates started from the app don't show it.

With an Authenticode certificate you can sign on Linux with `osslsigncode` or `jsign`: `ftbtv-app.exe` and `ftbtvlnk.dll` before
`makensis` runs, the uninstaller with `!uninstfinalize` and the installer with `!finalize` in `installer/ftbtv.nsi`.

## Toolchain

`fetch-toolchain.sh` downloads these into `$FTBTV_CACHE`, checks every file against the SHA-256 in the script and unpacks it
(about 1 GB). `build-installer.sh` runs it; files that are already there are not downloaded again.

| Tool | Version | From |
|---|---|---|
| Java runtime | Eclipse Temurin JRE 21.0.13.1+2, Windows x64 | github.com/adoptium/temurin21-binaries |
| libmpv | `mpv-dev-x86_64-20261210-git-afd386480c.7z` (generic x86-64, also for CPUs without AVX2) | github.com/shinchiro/mpv-winbuild-cmake |
| 7-Zip | 26.06 for Linux | github.com/ip7z/7zip |
| zig | 0.17.1; cross-compiles the launcher and the NSIS plugin | ziglang.org |
| NSIS | 3.08-2, from Ubuntu's `nsis` and `nsis-common` packages, unpacked without installing | archive.ubuntu.com |

**libmpv downloads disappear.** That project keeps only its 30 newest builds, about two months' worth. If the pinned file is
gone, the script tries `$FTBTV_REPO_URL/releases/download/toolchain/<file>`; whoever publishes this project should attach the
file to a release tagged `toolchain`, with a snapshot of the sources it was built from (the GPL asks for them). You can also set `FTBTV_TOOLCHAIN_MIRROR` to any base URL that has files with the same
names (tried first), or put the file in `$FTBTV_CACHE/downloads/` yourself. The hash has to match in every case.

**Updating a pin.** Change version, URL and hash in `fetch-toolchain.sh`, and the version in the table above. For libmpv and
the Java runtime also update `licenses/THIRD-PARTY-NOTICES.txt`, which says where the source code is.
- Temurin: `curl 'https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jre&os=windows&vendor=eclipse'`
- GitHub releases list a `digest` per file: `https://api.github.com/repos/shinchiro/mpv-winbuild-cmake/releases/latest`
- zig: `https://ziglang.org/download/index.json`

The Java runtime is shipped whole except for `lib/jvm.lib`; a smaller one made with `jlink` would save about 20 MB. Of the
libmpv package only `libmpv-2.dll` is shipped.

## What gets installed

For the current user, without administrator rights: `%LOCALAPPDATA%\Programs\ftbtv-app\`

```
ftbtv-app.exe    native launcher
ftbtv.ico
app\             the jars and ftbtv.cfg (main class, classpath, JVM options; generated from app.properties)
runtime\         Java runtime
mpv\             libmpv-2.dll and an empty openssl.cnf
licenses\        licence texts and notices
uninstall.exe
```

People see the name "ftbtv" everywhere. These identifiers are internal; they must stay the same across releases and are
defined at the top of `installer/ftbtv.nsi` and `launcher/ftbtv.c`, and in `DesktopPaths.kt`:

| What | Value |
|---|---|
| Install folder, `%APPDATA%` and `%LOCALAPPDATA%` data folders, Start menu folder | `ftbtv-app` |
| Program | `ftbtv-app.exe` |
| Uninstall entry | `HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\ftbtv-app` |
| Install info | `HKCU\Software\ftbtv-app` |
| AppUserModelID (taskbar grouping) | `app.ftbtv.desktop` |
| Mutex while running | `app.ftbtv.desktop.running` |

- **Updating** replaces `app\`, `runtime\`, `mpv\` and `licenses\` completely; user data is elsewhere and stays. The installer
  refuses to install into a folder that already has such folders but no ftbtv.
- **If the app is running**, the installer waits up to 5 seconds. After that a silent install closes it and an interactive one
  asks first.
- **Switches**: `/S` silent; `/S /RELAUNCH` also starts ftbtv afterwards (what the in-app updater uses); `/D=<folder>` chooses the
  folder on a first install and must come last.
- **Desktop shortcut**: a checkbox on the last page. If another program's shortcut called "ftbtv" exists, ours is "ftbtv (2)".
- **Uninstalling** (Settings → Apps) keeps settings and sign-in unless you tick the box; with `/S` they're always kept.

## The launcher

`launcher/ftbtv.c` loads `runtime\bin\server\jvm.dll` and starts the JVM inside its own process, so Windows shows ftbtv with its
icon instead of `java.exe`. It passes the install folder to the app (`-Dftbtv.home`, `-Dftbtv.mpvDir`, `-Dftbtv.launcher`), shows a message
box when something fails, and writes `%LOCALAPPDATA%\ftbtv-app\logs\launcher.log` (the previous run is `launcher.prev.log`), which also
gets everything the app prints, without tokens. `ftbtv-app.exe --console` prints to the console instead.

It also narrows what other programs on the PC can slip in. DLLs are only looked for in the install folder and System32, never in
the current folder or on the `PATH`. And the libraries inside libmpv have folders of their build machine compiled in, which on
Windows mean `\__w\…` on the current drive, where any user can create files; the launcher points `OPENSSL_CONF` and similar
variables at the install folder instead.

## Smoke test under wine

`smoke/smoke-test.sh` needs Docker and about 6 GB of free disk space for its image (Debian's wine and a virtual screen), which it
deletes afterwards unless you pass `--keep-image`. It installs silently, checks files and registry, starts the app and takes a
screenshot, updates it while it runs, tries `--console` and uninstalls, and checks that a different program with the same
name isn't touched. Results are in `build/smoke/`: `report.txt`, logs and screenshots.

To test only the packaging, with a small stand-in for the app:

```bash
packaging/smoke/make-fake-stage.sh /tmp/fake-stage
packaging/build-installer.sh --stage-dir /tmp/fake-stage
packaging/smoke/smoke-test.sh --fake
```

wine isn't Windows. Check on a real PC before a release: the SmartScreen prompt, taskbar grouping and pinning, display scaling,
an update from inside the app, and video playback.

## Known limits

- `libmpv-2.dll` needs `vulkan-1.dll`, which every current graphics driver installs. On a PC without it (some virtual machines)
  videos can't be played; the app says so. Shipping Khronos' Vulkan loader in `mpv\` would fix that.
- Windows 10 or newer, x64 only.
- An install path with characters outside the Windows code page works only if the folder has a short (8.3) name.
