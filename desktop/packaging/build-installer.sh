#!/usr/bin/env bash
# Builds the ftbtv Windows installer (and optionally a portable zip) on Linux.
#
#   desktop/packaging/build-installer.sh [--stage] [--stage-dir DIR] [--portable] [--notes TEXT]
#
#   --stage          run `./gradlew :app:stageWindows` first (otherwise the existing stage dir is used)
#   --stage-dir DIR  use DIR instead of desktop/app/build/stage/windows (e.g. a fake stage from smoke/make-fake-stage.sh)
#   --portable       also write ftbtv-<versionName>-portable.zip
#   --notes TEXT     write TEXT into the .txt release notes (default: keep an existing .txt, else create it empty)
#
# Output (desktop/build/dist/):
#   ftbtv-windows-<versionCode>-<versionName>.exe     installer; the server scans downloads/ for this name pattern
#   ftbtv-windows-<versionCode>-<versionName>.exe.sha256
#   ftbtv-windows-<versionCode>-<versionName>.txt     release notes shown in the app's update row
#   ftbtv-<versionName>-portable.zip                     with --portable
# Intermediate files: desktop/build/packaging/. Toolchain: ~/.cache/ftbtv-desktop/ (fetch-toolchain.sh).
#
# Needs an x86-64 Debian/Ubuntu machine with a JDK 17 or newer (JAVA_HOME or `java` on the PATH) and Python 3 with Pillow.
# Env:
#   FTBTV_REPO_URL     the project page (https://…), shown for the installed app in Windows' settings. Default: left out
#   FTBTV_CACHE        toolchain folder. Default: ~/.cache/ftbtv-desktop
#   FTBTV_MIN_FREE_MB  refuse to build with less free disk space than this. Default 2000 (0 = don't check)
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
DESKTOP="$(cd "$HERE/.." && pwd)"
STAGE="$DESKTOP/app/build/stage/windows"
RUN_STAGE=0
PORTABLE=0
NOTES=""
NOTES_SET=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --stage) RUN_STAGE=1 ;;
    --stage-dir) STAGE="$(cd "$2" && pwd)"; shift ;;
    --portable) PORTABLE=1 ;;
    --notes) NOTES="$2"; NOTES_SET=1; shift ;;
    -h|--help) sed -n '2,/^set -euo/p' "$0" | sed '$d'; exit 0 ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
  shift
done

log() { printf '[build-installer] %s\n' "$*" >&2; }
die() { printf '[build-installer] ERROR: %s\n' "$*" >&2; exit 1; }

[[ "$(uname -s) $(uname -m)" == "Linux x86_64" ]] || die "the packaging tools are x86-64 Linux programs; this is $(uname -s) $(uname -m)"
python3 -I -c 'import PIL' 2>/dev/null || die "Python 3 with Pillow is needed for the icons (Debian/Ubuntu: apt install python3-pil)"

# The JDK: only its C header (jni.h) is used here, and Gradle needs it with --stage.
if [[ -z "${JAVA_HOME:-}" ]] && command -v javac >/dev/null; then
  JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
  export JAVA_HOME
fi
JDK_INCLUDE="${JAVA_HOME:-}/include"
[[ -n "${JAVA_HOME:-}" && -f "$JDK_INCLUDE/jni.h" ]] || die "no JDK found: set JAVA_HOME to a JDK 17 or newer"

WEBSITE="${FTBTV_REPO_URL:-}"
[[ -z "$WEBSITE" || "$WEBSITE" =~ ^https://[A-Za-z0-9./_~%-]+$ ]] || die "FTBTV_REPO_URL must be a plain https:// address"

# A build needs about 0.7 GB of scratch space, plus 1 GB for the toolchain the first time.
min_mb="${FTBTV_MIN_FREE_MB:-2000}"
avail_mb=$(( $(df -Pk "$DESKTOP" | awk 'NR==2 {print $4}') / 1024 ))
(( min_mb == 0 || avail_mb >= min_mb )) || die "only $avail_mb MB free on $(df -P "$DESKTOP" | awk 'NR==2 {print $6}'), \
$min_mb MB needed (set FTBTV_MIN_FREE_MB to change this)"

toolchain="$("$HERE/fetch-toolchain.sh")" || die "the toolchain isn't complete"
eval "$toolchain"
export ZIG_GLOBAL_CACHE_DIR="$FTBTV_CACHE/zig-cache" ZIG_LOCAL_CACHE_DIR="$FTBTV_CACHE/zig-cache"

if (( RUN_STAGE )); then
  log "staging the app (gradlew :app:stageWindows)"
  ( cd "$DESKTOP" && ./gradlew --console=plain :app:stageWindows ) >&2
fi
[[ -f "$STAGE/app.properties" ]] || die "no $STAGE/app.properties (run with --stage, or --stage-dir DIR)"

prop() { sed -n "s/^$1=//p" "$STAGE/app.properties" | tail -n1 | tr -d '\r'; }
MAIN_CLASS="$(prop mainClass)"
CLASSPATH="$(prop classpath)"
VERSION_CODE="$(prop versionCode)"
VERSION_NAME="$(prop versionName)"
JVM_OPTIONS="$(prop jvmOptions)"
[[ -n "$MAIN_CLASS" && -n "$CLASSPATH" ]] || die "app.properties needs mainClass and classpath"
[[ "$VERSION_CODE" =~ ^[0-9]+$ ]] || die "versionCode '$VERSION_CODE' is not a number"
[[ "$VERSION_NAME" =~ ^[0-9A-Za-z._+-]+$ ]] || die "versionName '$VERSION_NAME' has odd characters"
(( VERSION_CODE <= 65535 )) || die "versionCode must fit the Windows version resource (<= 65535)"

# Four-part numeric version for the PE resources: major.minor.patch.versionCode
IFS=. read -r V1 V2 V3 _ <<<"$(sed -E 's/[^0-9.].*$//' <<<"$VERSION_NAME")"
V1=$((10#${V1:-0})); V2=$((10#${V2:-0})); V3=$((10#${V3:-0}))
VI_VERSION="$V1.$V2.$V3.$VERSION_CODE"
BASENAME="ftbtv-windows-$VERSION_CODE-$VERSION_NAME"
log "ftbtv $VERSION_NAME ($VERSION_CODE), main $MAIN_CLASS, PE version $VI_VERSION"

WORK="$DESKTOP/build/packaging"
DIST="$DESKTOP/build/dist"
PAYLOAD="$WORK/payload"
rm -rf "$WORK"
mkdir -p "$WORK/assets" "$WORK/launcher" "$WORK/plugins" "$PAYLOAD/app" "$PAYLOAD/mpv" "$DIST"

# ---- icons -------------------------------------------------------------------------------------------------------
python3 -I "$HERE/icons/make_icons.py" "$WORK/assets" >&2

# ---- launcher + NSIS plugin --------------------------------------------------------------------------------------
cat > "$WORK/launcher/version.h" <<EOF
#define FTBTV_VER_MAJOR $V1
#define FTBTV_VER_MINOR $V2
#define FTBTV_VER_PATCH $V3
#define FTBTV_VER_CODE $VERSION_CODE
#define FTBTV_VERSION_STR "$VERSION_NAME ($VERSION_CODE)"
EOF
cp "$WORK/assets/ftbtv.ico" "$HERE/launcher/ftbtv.manifest" "$WORK/launcher/"
log "compiling ftbtv-app.exe (zig $("$ZIG" version))"
( cd "$WORK/launcher" && "$ZIG" build-exe -target x86_64-windows-gnu -O ReleaseSmall -lc -lkernel32 -luser32 -lshell32 \
    --subsystem windows --name ftbtv-app \
    -cflags -std=c11 -Wall -Wextra -Werror -Wno-unused-parameter -I"$HERE/launcher/include" -I"$JDK_INCLUDE" \
      "-DFTBTV_LAUNCHER_VERSION_STR=\"$VERSION_NAME ($VERSION_CODE)\"" -- "$HERE/launcher/ftbtv.c" \
    -rcflags /i "$WORK/launcher" -- "$HERE/launcher/ftbtv.rc" )
log "compiling ftbtvlnk.dll (NSIS plugin)"
( cd "$WORK/plugins" && "$ZIG" build-lib -dynamic -target x86_64-windows-gnu -O ReleaseSmall -lc -lole32 -lshell32 \
    --name ftbtvlnk -cflags -std=c11 -Wall -Wextra -Werror -- "$HERE/installer/plugin/ftbtvlnk.c" \
  && rm -f ftbtvlnk.lib ftbtvlnk.pdb )

# ---- payload -----------------------------------------------------------------------------------------------------
cp "$WORK/launcher/ftbtv-app.exe" "$WORK/assets/ftbtv.ico" "$PAYLOAD/"

CFG="$PAYLOAD/app/ftbtv.cfg"
{
  echo "# ftbtv launcher config, generated by desktop/packaging/build-installer.sh. One entry per line."
  echo "version=$VERSION_NAME ($VERSION_CODE)"
  echo "main=$MAIN_CLASS"
} > "$CFG"
IFS=';' read -r -a JARS <<<"$CLASSPATH"
for jar in "${JARS[@]}"; do
  [[ -z "$jar" ]] && continue
  [[ "$jar" == */* || "$jar" == *\\* ]] && die "classpath entry '$jar' must be a plain file name in lib/"
  [[ -f "$STAGE/lib/$jar" ]] || die "classpath entry $jar is missing from $STAGE/lib"
  cp "$STAGE/lib/$jar" "$PAYLOAD/app/"
  echo "classpath=app\\$jar" >> "$CFG"
done
extra=$(comm -23 <(ls "$STAGE/lib" | sort) <(printf '%s\n' "${JARS[@]}" | sort) || true)
[[ -z "$extra" ]] || log "note: not on the classpath, not shipped: $(echo $extra)"
# jvmOptions: whitespace-separated (options containing spaces aren't supported; use ${APPDIR} for the install dir).
for opt in $JVM_OPTIONS; do echo "jvm=$opt" >> "$CFG"; done
sed -i 's/$/\r/' "$CFG"   # CRLF, so it reads fine in Notepad

log "copying the JRE ($JRE_VERSION)"
mkdir "$PAYLOAD/runtime"
cp -a "$JRE_DIR/." "$PAYLOAD/runtime/"
rm -f "$PAYLOAD/runtime/.ftbtv-stamp" "$PAYLOAD/runtime/lib/jvm.lib"     # link library, useless at run time
find "$PAYLOAD/runtime" \( -name '*.pdb' -o -name '*.map' -o -name 'src.zip' \) -delete

log "copying libmpv ($MPV_VERSION)"
find "$MPV_DIR/" -maxdepth 1 -type f -iname '*.dll' -exec cp {} "$PAYLOAD/mpv/" \;   # no include/, no .dll.a
[[ -f "$PAYLOAD/mpv/libmpv-2.dll" ]] || die "libmpv-2.dll missing from $MPV_DIR"
cat > "$PAYLOAD/mpv/openssl.cnf" <<'EOF'
# Configuration of the OpenSSL inside libmpv-2.dll. Empty on purpose: ftbtv-app.exe points OPENSSL_CONF here, so that no
# other file is read.
EOF

# Licence texts and notices for the app and everything shipped with it (the JRE has its own in runtime\legal).
mkdir -p "$PAYLOAD/licenses"
cp "$DESKTOP/../LICENSE" "$PAYLOAD/licenses/GPL-3.0.txt"
cp "$HERE"/licenses/*.txt "$PAYLOAD/licenses/"
find "$PAYLOAD/licenses" -name '*.txt' -exec sed -i 's/\r$//; s/$/\r/' {} +

# ---- installer ---------------------------------------------------------------------------------------------------
OUT="$DIST/$BASENAME.exe"
rm -f "$OUT" "$OUT.sha256"
log "running makensis (warnings are errors)"
NSISDIR="$NSISDIR" "$MAKENSIS" -WX -V2 -INPUTCHARSET UTF8 \
  "-DPAYLOAD=$PAYLOAD" "-DASSETS=$WORK/assets" "-DPLUGINS=$WORK/plugins" \
  "-DVERSION_NAME=$VERSION_NAME" "-DVERSION_CODE=$VERSION_CODE" "-DVI_VERSION=$VI_VERSION" "-DOUTFILE=$OUT" \
  ${WEBSITE:+"-DWEBSITE=$WEBSITE"} \
  "$HERE/installer/ftbtv.nsi" >&2

( cd "$DIST" && sha256sum "$BASENAME.exe" > "$BASENAME.exe.sha256" )
if (( NOTES_SET )); then
  printf '%s\n' "$NOTES" > "$DIST/$BASENAME.txt"
elif [[ ! -f "$DIST/$BASENAME.txt" ]]; then
  : > "$DIST/$BASENAME.txt"
  log "wrote an empty $BASENAME.txt: put a line or two about what changed in it before publishing"
fi

if (( PORTABLE )); then
  ZIP="$DIST/ftbtv-$VERSION_NAME-portable.zip"
  rm -f "$ZIP"
  rm -rf "$WORK/portable"; mkdir -p "$WORK/portable"
  mv "$PAYLOAD" "$WORK/portable/ftbtv"
  ( cd "$WORK/portable" && "$SEVENZ" a -tzip -mx=9 -bso0 -bsp0 "$ZIP" ftbtv )
  mv "$WORK/portable/ftbtv" "$PAYLOAD"
  rmdir "$WORK/portable"
  log "portable zip: $ZIP ($(du -h "$ZIP" | cut -f1))"
fi

# Payload staging isn't needed after the build (the smoke test only needs the .exe).
[[ "${FTBTV_KEEP_WORK:-0}" == 1 ]] || rm -rf "$PAYLOAD"

size=$(stat -c %s "$OUT")
log "installer: $OUT"
log "size: $((size / 1024 / 1024)) MB ($size bytes); sha256 $(cut -d' ' -f1 "$OUT.sha256")"
(( size < 150 * 1024 * 1024 )) || log "WARNING: installer is over the 150 MB target"
echo "$OUT"
