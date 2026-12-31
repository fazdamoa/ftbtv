# Building the apps yourself

You don't have to: the server downloads ready-made ones by itself. Build them if you
change something, want your server's address already filled in, or prefer not to run other people's builds.

- [With Docker](#with-docker) · [Without Docker](#without-docker) · [The signing keys](#the-signing-keys)
- [New versions](#new-versions) · [Publishing a release](#publishing-a-release) · [The release workflow](#the-release-workflow)

## With Docker

On an Intel/AMD (x86-64) machine with about 4 GB of free memory and 10 GB of free disk:

```bash
builder/build-apps.sh              # both, or: builder/build-apps.sh android / windows
```

The first build downloads the Android SDK and the Windows packaging tools and takes a while. The finished files go to
`dist/`. Building accepts the
[Android SDK licence](https://developer.android.com/studio/terms) for you.

Add `--server-url https://media.example.com` to fill in your address, so the apps go straight to the sign-in screen. It
can still be changed in the app's settings. Leave it out for apps you give to others.

ARM machines (Raspberry Pi, ARM cloud servers) can't build them, because Google's Android build tools only exist for x86-64.
Build on a PC and copy `dist/` to the server.

### Putting them on your server

```bash
chmod 644 dist/ftbtv-*
docker compose cp dist/. api:/data/downloads/
```

Also put `APPS_DOWNLOAD=false` in `.env`. Otherwise the server fetches the project's apps next to yours, and offers those as an update
as soon as they have a higher number.

## Without Docker

With JDK 17 (and the Android SDK for the Android app):

```bash
cd android && ./gradlew :app:assembleRelease     # app/build/outputs/apk/release/
cd desktop && ./gradlew :app:run                 # runs the desktop app on this machine
cd desktop && packaging/build-installer.sh --stage   # Windows installer, on Linux → build/dist/
```

[android/README.md](../android/README.md), [desktop/README.md](../desktop/README.md) and
[desktop/packaging/README.md](../desktop/packaging/README.md) have the details, including tests, and [builder/README.md](../builder/README.md) describes the Docker image.

## The signing keys

An installed app only accepts updates from whoever built it, whatever a server says. Android checks that itself, and the
Windows app checks a signature with a key that's built into it. The first builds create the keys in `secrets/`:

- `secrets/release.keystore` and `secrets/signing.env`: the Android key and its password
- `secrets/update-signing.pem`: the key for Windows updates. The build puts the signature in a `.exe.sig` file next to the
  installer; keep the two together

**Back up that folder, and keep it private.** Without it you can never update apps you built: everyone would have to
uninstall and start again. Someone else who has it could make an "update" your devices accept.

For the same reason, apps you built and the ones from Releases can't replace each other. Choose one; to switch,
uninstall first (downloaded films on that device are lost, everything else is on the server).

The Windows installer has no code-signing certificate, so Windows warns when somebody runs it by hand. The update signature
is separate from that.

## New versions

Apps look for a higher `versionCode`. Raise `versionCode` and `versionName` in `android/version.properties` or
`desktop/version.properties` (they count separately) before each build you hand out. The files are named after them:

```
ftbtv-<versionCode>-<versionName>.apk
ftbtv-windows-<versionCode>-<versionName>.exe
```

A text file with the same name but ending in `.txt` holds a line or two about what's new; the app shows it with the
update.

If you publish your builds on a fork, servers with `APPS_REPO=<you>/ftbtv` in `.env` download them from there.

## Publishing a release

For whoever maintains a repository that servers download from. A server reads the release GitHub marks as
**Latest**, when it starts, and expects these files attached to it:

| File | |
|---|---|
| `ftbtv-<code>-<name>.apk` | Android app |
| `ftbtv-windows-<code>-<name>.exe` | Windows installer |
| `ftbtv-windows-<code>-<name>.exe.sig` | its signature; without it, installed Windows apps refuse the update |
| the app names with `.txt` | optional: what's new |
| `SHA256SUMS` | made with `sha256sum`: one line per file, `<64 hex digits>  <file name>` |

Anything else is ignored, and so is a file that isn't in `SHA256SUMS` or doesn't match it. Attach **both** apps every
time, also when only one changed: a new server only looks at the latest release.

Build them **without** `--server-url`, otherwise your own address is in everybody's app. Then:

```bash
mkdir release && cp dist/ftbtv-42-*.{apk,txt} dist/ftbtv-windows-7-*.{exe,exe.sig,txt} release/
cd release && sha256sum ftbtv-* > SHA256SUMS && cat SHA256SUMS
gh release create apps-2026-01-31 --latest --title "Apps, 31 January 2026" --notes "What's new" ./*
```

## The release workflow

Optional: `.github/workflows/release-apps.yml` does the same on GitHub's machines. It only runs when you start it, and it
makes a **draft** that you check and publish yourself.

It needs your signing keys. In Settings → Environments, make one called `release`, add yourself as a required reviewer,
and give it these secrets:

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | output of `base64 -w0 secrets/release.keystore` |
| `ANDROID_KEYSTORE_PASSWORD` | `FTBTV_KEYSTORE_PASSWORD` from `secrets/signing.env` |
| `UPDATE_SIGNING_KEY` | the contents of `secrets/update-signing.pem` |

Then: Actions → **Release apps** → Run workflow, and enter what's new. When it's done, look at the draft under Releases,
and publish it **as the latest release**. Until then no server sees it.

Whoever can change workflows in the repository can get at those secrets, so give write access accordingly. If that
bothers you, build on your own machine; the result is the same.
