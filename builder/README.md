# App builder

Builds the Android APK and the Windows installer in a container, so you don't need a JDK, the Android SDK or Windows.

**You probably don't need this.** Ready-made apps are on the project's Releases page, and the server downloads them by itself. Build your
own if you want your server's address baked in, changed something, or prefer to build what you run.

```bash
builder/build-apps.sh            # both; or: builder/build-apps.sh android | windows
```

The results land in `dist/`. [Building the apps](../docs/building-apps.md#putting-them-on-your-server) says how to put them on your server.

## What it needs

- An **x86-64 (amd64)** Linux machine with Docker. Google's Android build tools don't exist for ARM Linux; on an ARM
  server, use the ready-made apps or build on a PC and copy the files over.
- About 4 GB of free memory and 10 GB of free disk space (roughly 1.5 GB for the image, the rest for the cache volume).
- Internet access. The first build downloads the image, Gradle, the libraries and the Windows toolchain and can take half
  an hour or more; later ones reuse the cache.

Building the image accepts the [Android SDK License Agreement](https://developer.android.com/studio/terms) on your behalf.

## The signing keys

**Back up the `secrets/` folder.** Without the keys in it, installed apps can't be updated. An existing key is never replaced,
and `build.sh` never prints a password or a private key.

### Android

The first Android build creates `secrets/release.keystore` and `secrets/signing.env` (random password, readable only by
you). Android only updates an app with a build signed by the same key; without it, everyone has to
uninstall the app first. An existing key is never replaced. To use your own key, put the keystore in `secrets/` and write
`signing.env` with `FTBTV_KEYSTORE` (file name), `FTBTV_KEYSTORE_PASSWORD`, `FTBTV_KEY_ALIAS` and `FTBTV_KEY_PASSWORD`.

For the same reason, an app you built can't update one installed from the Releases page, or the other way round: pick one
source, or uninstall when you switch.

### Windows updates

The first Windows build creates `secrets/update-signing.pem`, an Ed25519 private key. Its public half is compiled into the app,
which installs an update by itself only if it was signed with that key. The app doesn't trust the server it's connected to, so a
hacked server can't use updates to run something on people's PCs. `build.sh` signs the installer and writes the signature next to
it as `….exe.sig`; keep the two files together, because the server passes the signature on.

An app from the Releases page therefore refuses an update you built, and the other way round. To switch, download the installer
from your server's `/get` page and run it once: settings and sign-in are kept.

The signature is over the UTF-8 text `ftbtv-update-v1\nwindows\n<versionCode>\n<SHA-256 of the .exe>\n`. It has nothing to do
with Windows' own code signing, so SmartScreen still warns about the installer.

If you change the code, raise the version in `android/version.properties` or `desktop/version.properties`: apps only offer an
update when `versionCode` went up.

## Without `build-apps.sh`

```bash
docker build -t ftbtv-builder builder
mkdir -p dist secrets
docker run --rm --user "$(id -u):$(id -g)" \
  -v "$PWD/android:/src/android:ro" -v "$PWD/desktop:/src/desktop:ro" -v "$PWD/design:/src/design:ro" \
  -v "$PWD/builder:/src/builder:ro" -v "$PWD/LICENSE:/src/LICENSE:ro" \
  -v "$PWD/dist:/out" \
  -v "$PWD/secrets:/secrets" \
  -v ftbtv-builder-cache:/cache \
  -e FTBTV_SERVER_URL=https://media.example.com \
  ftbtv-builder all                      # or: android, windows
```

| Mount | What |
|---|---|
| `/src` | these five parts of the repository, so that the build never sees `.env`. Only read: the build works on a copy in the cache volume |
| `/out` | `ftbtv-<code>-<name>.apk`, `ftbtv-windows-<code>-<name>.exe` with its `.exe.sig`, and `SHA256SUMS`, owned by you |
| `/secrets` | the signing keys. A Windows build only uses `update-signing.pem`, an Android build only the other two |
| `/cache` | Gradle, libraries, the Windows toolchain, the working copy. Safe to delete: `docker volume rm ftbtv-builder-cache` |

| Variable | Default | What |
|---|---|---|
| `FTBTV_SERVER_URL` | empty | server address baked into the apps. Empty: they ask on first start |
| `FTBTV_REPO_URL` | empty | project page: the source and releases links in the apps, and the entry in Windows' settings |
| `FTBTV_TOOLCHAIN_MIRROR` | empty | where to look first for the Windows toolchain, see `desktop/packaging/README.md` |
| `FTBTV_MIN_FREE_MB` | 4000 | refuse to start with less free space in the cache; 0 = don't check |

Without `--user` the build runs as the owner of the repository, not as root.

## What's pinned

The base image (by digest), the Android command-line tools (by SHA-256), the SDK packages (`platforms;android-35`,
`build-tools;35.0.0`), Gradle (SHA-256 in `gradle-wrapper.properties`) and every file of the Windows toolchain (SHA-256 in
`desktop/packaging/fetch-toolchain.sh`). When you raise `compileSdk` or the Android Gradle plugin, update the `sdkmanager`
line in the Dockerfile.
