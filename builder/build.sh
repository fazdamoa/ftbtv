#!/usr/bin/env bash
# Builds the ftbtv apps. Runs inside the image from builder/Dockerfile (see builder/README.md):
#
#   build.sh android|windows|all
#
# Mounts:   /src      this repository, or just its android, desktop, design, builder and LICENSE (only read; the build
#                     works on a copy in the cache)
#           /out      finished files: ftbtv-<code>-<name>.apk, ftbtv-windows-<code>-<name>.exe + .exe.sig, SHA256SUMS
#           /secrets  signing keys, each created on the first build that needs it: release.keystore + signing.env (Android),
#                     update-signing.pem (Windows updates)
#           /cache    downloads, Gradle caches and the working copy (a named volume)
# Env:      FTBTV_SERVER_URL   server address to bake into the apps (default: none, the app asks on first start)
#           FTBTV_REPO_URL     project page, for the source and releases links in the apps (default: none)
#           FTBTV_TOOLCHAIN_MIRROR   see desktop/packaging/README.md
#           FTBTV_MIN_FREE_MB  free space required in /cache before building (default 4000; 0 = don't check)
# FTBTV_SRC, FTBTV_OUT, FTBTV_SECRETS and FTBTV_BUILD_CACHE override the four paths, to run it without docker.
set -euo pipefail
umask 022

SRC="${FTBTV_SRC:-/src}"
OUT="${FTBTV_OUT:-/out}"
SECRETS="${FTBTV_SECRETS:-/secrets}"
CACHE="${FTBTV_BUILD_CACHE:-/cache}"

log() { printf '[build-apps] %s\n' "$*" >&2; }
die() { printf '[build-apps] ERROR: %s\n' "$*" >&2; exit 1; }
usage() { sed -n '2,/^set -euo/p' "$0" | sed '$d; s/^# \{0,1\}//'; }

TARGET="${1:-all}"
case "$TARGET" in
  android|windows|all) ;;
  -h|--help|help) usage; exit 0 ;;
  *) usage >&2; die "unknown target '$TARGET' (use android, windows or all)" ;;
esac
(( $# <= 1 )) || die "expected one target, got: $*"

[[ "$(uname -m)" == x86_64 ]] || die "the apps can only be built on an x86-64 (amd64) machine; this one is $(uname -m). \
Use the ready-made apps from the project's Releases page (https://github.com/fazdamoa/ftbtv/releases) instead."
for part in builder/build.sh android/gradlew desktop/gradlew design/logo LICENSE; do
  [[ -e "$SRC/$part" ]] || die "$SRC/$part is missing: mount the ftbtv repository (or its android, desktop, design, builder and LICENSE) at /src"
done

# Never build as root: the finished files and the signing key must belong to the person who runs this. If the container
# was started without --user, continue as the owner of the repository. (Ask this file: /src itself belongs to root when only
# parts of the repository are mounted in it.)
if [[ "$(id -u)" == 0 && -z "${FTBTV_ALLOW_ROOT:-}" ]]; then
  owner="$(stat -c '%u:%g' "$SRC/builder/build.sh")"
  if [[ "${owner%%:*}" == 0 ]]; then
    export FTBTV_ALLOW_ROOT=1   # the repository is root's: root is the calling user
  else
    mkdir -p "$OUT" "$SECRETS" "$CACHE"
    # A bind mount that docker had to create belongs to root. The files in it are left alone.
    for d in "$OUT" "$SECRETS" "$CACHE"; do
      [[ "$(stat -c %u "$d")" != 0 ]] || chown "$owner" "$d"
    done
    exec setpriv --reuid="${owner%%:*}" --regid="${owner##*:}" --clear-groups bash "$SRC/builder/build.sh" "$TARGET"
  fi
fi

for d in "$OUT" "$CACHE"; do
  mkdir -p "$d" 2>/dev/null || true
  [[ -d "$d" && -w "$d" ]] || die "can't write to $d as user $(id -u)"
done

min_mb="${FTBTV_MIN_FREE_MB:-4000}"
free_mb=$(( $(df -Pk "$CACHE" | awk 'NR==2 {print $4}') / 1024 ))
(( min_mb == 0 || free_mb >= min_mb )) || die "only $free_mb MB free for the build cache; $min_mb MB needed \
(set FTBTV_MIN_FREE_MB to change this)"

# Everything a tool might want to write to a home directory goes to the cache. The uid may have no passwd entry, in
# which case Java can't work out user.home by itself.
export HOME="$CACHE/home"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$CACHE/gradle}"
export ANDROID_USER_HOME="$HOME/.android"
export FTBTV_CACHE="${FTBTV_CACHE:-$CACHE/windows-toolchain}"
export JAVA_TOOL_OPTIONS="-Duser.home=$HOME"
mkdir -p "$HOME" "$GRADLE_USER_HOME" "$ANDROID_USER_HOME" "$FTBTV_CACHE"

# One build at a time per cache: two would overwrite each other's working copy.
exec 9>"$CACHE/build.lock"
flock -n 9 || die "another build is using this cache"

# Work on a copy, so the repository stays clean and can be mounted read-only. Build directories in the copy are kept
# between runs (faster rebuilds). Local machine settings and any developer signing config are left out on purpose.
WORK="$CACHE/work"
mkdir -p "$WORK"
log "copying the source"
rsync -a --delete --no-owner --no-group \
  --exclude=build/ --exclude=.gradle/ --exclude=.kotlin/ --exclude=.git/ \
  --exclude=local.properties --exclude=keystore.properties --exclude='*.keystore' --exclude='*.jks' \
  "$SRC/android" "$SRC/desktop" "$SRC/design" "$SRC/LICENSE" "$WORK/"

prop() { sed -n "s/^$2=//p" "$1" | tail -n1 | tr -d '\r'; }

# publish <file>...: put finished files into /out and record their hashes in SHA256SUMS (other entries are kept).
publish() {
  local f name sums="$OUT/SHA256SUMS" tmp="$OUT/.SHA256SUMS.$$"
  for f in "$@"; do
    name="$(basename "$f")"
    install -m 644 "$f" "$OUT/.$name.part"
    mv -f "$OUT/.$name.part" "$OUT/$name"
    # Drop this file's old line and lines of files that are gone, then add the new one.
    { if [[ -f "$sums" ]]; then
        while read -r hash file; do
          file="${file#\*}"
          [[ -n "$file" && "$file" != "$name" && -f "$OUT/$file" ]] && printf '%s  %s\n' "$hash" "$file"
        done < "$sums"
      fi
      ( cd "$OUT" && sha256sum "$name" )
    } | LC_ALL=C sort -k2 > "$tmp"
    chmod 644 "$tmp"
    mv -f "$tmp" "$sums"
    log "finished: $name ($(numfmt --to=iec "$(stat -c %s "$OUT/$name")"))"
  done
}

# The folder for the signing keys, private if it has to be created.
secrets_dir() {
  ( umask 077; mkdir -p "$SECRETS" 2>/dev/null ) || true
  [[ -d "$SECRETS" ]] || die "there's no $SECRETS folder for the signing keys"
}

# Creates or loads the Android signing key. Android only installs an update signed with the same key as the installed
# app, so an existing key is never replaced. Passwords only ever go to signing.env and the environment, not to the log
# or a command line.
signing_key() {
  secrets_dir
  local keystore="$SECRETS/release.keystore" envfile="$SECRETS/signing.env" key value
  if [[ ! -e "$keystore" && ! -e "$envfile" ]]; then
    [[ -w "$SECRETS" ]] || die "can't write to $SECRETS as user $(id -u)"
    log "creating the Android signing key (release.keystore + signing.env in the secrets folder)"
    local pass new
    pass="$(head -c 256 /dev/urandom | sha256sum | cut -c1-48)"
    new="$(mktemp -d "$SECRETS/.new-key.XXXXXX")"   # mode 700
    FTBTV_NEW_PASS="$pass" keytool -genkeypair -keystore "$new/release.keystore" -storetype PKCS12 -alias ftbtv \
      -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=ftbtv" \
      -storepass:env FTBTV_NEW_PASS -keypass:env FTBTV_NEW_PASS >/dev/null 2>"$new/log" \
      || { sed '/^Picked up/d' "$new/log" >&2; rm -rf "$new"; die "keytool couldn't create the signing key"; }
    ( umask 077
      cat > "$new/signing.env" <<EOF
# Password of release.keystore, the key your Android app is signed with. Back up both files: without them, installed
# apps can't be updated (they would have to be removed and installed again). Keep them private.
FTBTV_KEYSTORE=release.keystore
FTBTV_KEYSTORE_PASSWORD=$pass
FTBTV_KEY_ALIAS=ftbtv
FTBTV_KEY_PASSWORD=$pass
EOF
    )
    chmod 600 "$new/release.keystore" "$new/signing.env"
    mv "$new/signing.env" "$envfile"
    mv "$new/release.keystore" "$keystore"
    rm -rf "$new"
    log "back up the secrets folder: without this key, installed apps can't be updated"
  fi
  [[ -f "$envfile" ]] || die "release.keystore exists but signing.env is missing: restore it from your backup \
(or remove release.keystore to start with a new key; installed apps then have to be reinstalled)"
  # Parsed, not sourced: a password may contain shell characters.
  while IFS='=' read -r key value || [[ -n "$key" ]]; do
    value="${value%$'\r'}"
    if [[ "$value" == \"*\" || "$value" == \'*\' ]]; then value="${value:1:${#value}-2}"; fi
    case "$key" in FTBTV_KEYSTORE|FTBTV_KEYSTORE_PASSWORD|FTBTV_KEY_ALIAS|FTBTV_KEY_PASSWORD) export "$key=$value" ;; esac
  done < "$envfile"
  for key in FTBTV_KEYSTORE FTBTV_KEYSTORE_PASSWORD FTBTV_KEY_ALIAS FTBTV_KEY_PASSWORD; do
    [[ -n "${!key:-}" ]] || die "signing.env has no $key"
  done
  [[ "$FTBTV_KEYSTORE" == /* ]] || export FTBTV_KEYSTORE="$SECRETS/$FTBTV_KEYSTORE"
  [[ -f "$FTBTV_KEYSTORE" ]] || die "the signing key $(basename "$FTBTV_KEYSTORE") is missing: restore it from your \
backup (or remove signing.env to start with a new key; installed apps then have to be reinstalled)"
}

# The key that Windows updates are signed with. The app has the public half compiled in and installs nothing that isn't
# signed with it, because it can't trust the server it gets updates from. Sets UPDATE_PEM and FTBTV_UPDATE_KEY.
update_key() {
  secrets_dir
  UPDATE_PEM="$SECRETS/update-signing.pem"
  if [[ ! -e "$UPDATE_PEM" ]]; then
    [[ -w "$SECRETS" ]] || die "can't write to $SECRETS as user $(id -u)"
    log "creating the signing key for Windows updates (update-signing.pem in the secrets folder)"
    local new
    new="$(mktemp "$SECRETS/.update-signing.XXXXXX")"   # mode 600
    openssl genpkey -algorithm ed25519 -out "$new" 2>/dev/null || { rm -f "$new"; die "openssl couldn't create the signing key"; }
    chmod 600 "$new"
    mv -n "$new" "$UPDATE_PEM"
    rm -f "$new"
    log "back up the secrets folder: without this key, installed Windows apps can't be updated from inside the app"
  fi
  [[ -r "$UPDATE_PEM" ]] || die "can't read update-signing.pem as user $(id -u)"
  openssl pkey -in "$UPDATE_PEM" -noout -text 2>/dev/null | grep -qi '^ED25519 Private-Key' \
    || die "update-signing.pem isn't an Ed25519 private key: restore it from your backup"
  FTBTV_UPDATE_KEY="$(openssl pkey -in "$UPDATE_PEM" -pubout -outform DER | base64 -w0)"
  export FTBTV_UPDATE_KEY
}

# sign_update <exe> <versionCode>: writes <exe>.sig, one line of base64. The signed text is the same as in
# desktop/core/data/…/update/WindowsUpdateVerifier.kt.
sign_update() {
  local exe="$1" code="$2" tmp
  tmp="$(mktemp -d)"
  printf 'ftbtv-update-v1\nwindows\n%s\n%s\n' "$code" "$(sha256sum "$exe" | cut -d' ' -f1)" > "$tmp/message"
  openssl pkeyutl -sign -rawin -inkey "$UPDATE_PEM" -in "$tmp/message" -out "$tmp/sig"
  # Check it with the public key that was compiled into the app.
  base64 -d <<<"$FTBTV_UPDATE_KEY" > "$tmp/key.der"
  openssl pkeyutl -verify -rawin -pubin -keyform DER -inkey "$tmp/key.der" -in "$tmp/message" -sigfile "$tmp/sig" >/dev/null \
    || { rm -rf "$tmp"; die "the update signature doesn't verify"; }
  base64 -w0 "$tmp/sig" > "$exe.sig"
  echo >> "$exe.sig"
  rm -rf "$tmp"
}

gradle_in() {
  local dir="$1"; shift
  ( cd "$WORK/$dir" && bash ./gradlew --no-daemon --console=plain "$@" ) >&2
}

build_android() {
  local sdk="${ANDROID_HOME:-/opt/android-sdk}" code name apk
  [[ -d "$sdk/platforms" ]] || die "no Android SDK in ${sdk} (set ANDROID_HOME)"
  export ANDROID_HOME="$sdk"
  code="$(prop "$WORK/android/version.properties" versionCode)"
  name="$(prop "$WORK/android/version.properties" versionName)"
  log "building the Android app $name ($code)"
  rm -rf "$WORK/android/app/build/outputs/apk/release"
  # In a subshell so the signing passwords never reach the Windows build. The configuration cache would write them to disk.
  (
    signing_key
    gradle_in android --no-configuration-cache :app:assembleRelease
  )
  apk="$WORK/android/app/build/outputs/apk/release/ftbtv-$code-$name.apk"
  [[ -f "$apk" ]] || die "the build finished but $(basename "$apk") is missing"
  "$(ls -d "$sdk"/build-tools/* | sort -V | tail -n1)/apksigner" verify "$apk" >/dev/null 2>&1 || die "the APK isn't signed correctly"
  publish "$apk"
}

build_windows() {
  local code name dist="$WORK/desktop/build/dist"
  code="$(prop "$WORK/desktop/version.properties" versionCode)"
  name="$(prop "$WORK/desktop/version.properties" versionName)"
  log "building the Windows app $name ($code)"
  rm -rf "$dist"
  update_key
  gradle_in desktop :app:stageWindows
  bash "$WORK/desktop/packaging/build-installer.sh" >/dev/null
  [[ -f "$dist/ftbtv-windows-$code-$name.exe" ]] || die "the build finished but the installer is missing"
  sign_update "$dist/ftbtv-windows-$code-$name.exe" "$code"
  # The signature first: a server that finds the installer then always has it.
  publish "$dist/ftbtv-windows-$code-$name.exe.sig" "$dist/ftbtv-windows-$code-$name.exe"
}

if [[ -n "${FTBTV_SERVER_URL:-}" ]]; then log "baking in the server address $FTBTV_SERVER_URL"
else log "no server address baked in: the apps ask for it on first start"; fi

[[ "$TARGET" == windows ]] || build_android
[[ "$TARGET" == android ]] || build_windows
log "done: $OUT"
