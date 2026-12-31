#!/usr/bin/env bash
# Downloads the pinned Windows packaging toolchain into ~/.cache/ftbtv-desktop/ (or $FTBTV_CACHE),
# verifies every file against a pinned sha256 and unpacks it. Idempotent: re-running only re-checks.
#
# Layout:
#   downloads/        the original archives (kept so the hashes can be re-checked)
#   tools/7zz         7-Zip (official Linux build), used for the mpv .7z and to inspect installers
#   tools/zig/        zig (cross C compiler + resource compiler for the launcher / NSIS plugin)
#   tools/nsis/       makensis from the Ubuntu nsis + nsis-common .debs (run with NSISDIR=tools/nsis/share)
#   jre/              Temurin JRE for Windows x64 (unpacked, top-level dir stripped)
#   mpv/              shinchiro libmpv dev package for Windows x86_64 (unpacked)
#
# Upstream sites don't keep every file forever: shinchiro's libmpv builds in particular are deleted after about two
# months. A download that fails is therefore retried from $FTBTV_REPO_URL/releases/download/toolchain/ if that is set
# (a release tagged "toolchain" on the project's own page), and $FTBTV_TOOLCHAIN_MIRROR (a base URL holding files with the
# same names) is tried before anything else. The hashes below apply wherever a file comes from.
#
# Needs curl, tar, xz, sha256sum and dpkg-deb. Prints `KEY=value` lines for the paths at the end (build-installer.sh
# evals them).
set -euo pipefail

CACHE="${FTBTV_CACHE:-$HOME/.cache/ftbtv-desktop}"
DL="$CACHE/downloads"
mkdir -p "$DL" "$CACHE/tools"

# ---- pinned versions ---------------------------------------------------------------------------------------------
JRE_VERSION="21.0.13.1+2"
JRE_FILE="OpenJDK21U-jre_x64_windows_hotspot_21.0.13.1_2.zip"
JRE_URL="https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/$JRE_FILE"
JRE_SHA256="e15ee1e54a5a3b38027a09cedfa87bc3348d7dd3ce50866dd3d9671d7fffc6c1"

MPV_TAG="20261210"
MPV_FILE="mpv-dev-x86_64-20261210-git-afd386480c.7z"   # generic x86_64 (not -v3): runs on pre-AVX2 CPUs
MPV_URL="https://github.com/shinchiro/mpv-winbuild-cmake/releases/download/$MPV_TAG/$MPV_FILE"
MPV_SHA256="9f7cb0c52e4e1297aa5ab2e33fe59273b81646a8d93b9361042d8d4c875d3af5"

SEVENZIP_FILE="7z2606-linux-x64.tar.xz"
SEVENZIP_URL="https://github.com/ip7z/7zip/releases/download/26.06/$SEVENZIP_FILE"
SEVENZIP_SHA256="2b539cf067b2ad48e1baa5093dbaa8818b73542d1222a0ffde9dc5f2922ea62e"

ZIG_VERSION="0.17.1"
ZIG_FILE="zig-x86_64-linux-$ZIG_VERSION.tar.xz"
ZIG_URL="https://ziglang.org/download/$ZIG_VERSION/$ZIG_FILE"
ZIG_SHA256="3581863e3cbcfd0fce0efc682ce7e9e93da96668a977791d356a26d2a7e9b17a"

NSIS_VERSION="3.08-2"   # Ubuntu 22.04 (jammy) universe
NSIS_DEB="nsis_${NSIS_VERSION}_amd64.deb"
NSIS_DEB_URL="https://archive.ubuntu.com/ubuntu/pool/universe/n/nsis/$NSIS_DEB"
NSIS_DEB_SHA256="c36e6be757d7d4686c14cec3d7443746889fd48eced2a0a75f2bfecac3401176"
NSIS_COMMON_DEB="nsis-common_${NSIS_VERSION}_all.deb"
NSIS_COMMON_DEB_URL="https://archive.ubuntu.com/ubuntu/pool/universe/n/nsis/$NSIS_COMMON_DEB"
NSIS_COMMON_DEB_SHA256="a6c50d3fb74656da8ea0c64e4a8ef9a688f9475a19665d56c61c8a87c8521429"
# -------------------------------------------------------------------------------------------------------------------

log() { printf '[fetch-toolchain] %s\n' "$*" >&2; }

for tool in curl tar xz sha256sum dpkg-deb; do
  command -v "$tool" >/dev/null || { log "ERROR: $tool is missing (Debian/Ubuntu: apt install curl xz-utils dpkg)"; exit 1; }
done

# fetch <file> <url> <sha256>: download into $DL unless a verified copy is already there.
fetch() {
  local file="$1" url="$2" sha="$3" dest="$DL/$1"
  if [[ -f "$dest" ]] && echo "$sha  $dest" | sha256sum -c --status; then
    return 0
  fi
  local from urls=("$url")
  [[ -z "${FTBTV_TOOLCHAIN_MIRROR:-}" ]] || urls=("${FTBTV_TOOLCHAIN_MIRROR%/}/$file" "${urls[@]}")
  [[ -z "${FTBTV_REPO_URL:-}" ]] || urls+=("${FTBTV_REPO_URL%/}/releases/download/toolchain/$file")
  for from in "${urls[@]}"; do
    log "downloading $from"
    rm -f "$dest.part"
    curl -fL --no-progress-meter --retry 3 --retry-delay 2 -o "$dest.part" "$from" || continue
    if echo "$sha  $dest.part" | sha256sum -c --status; then
      mv "$dest.part" "$dest"
      return 0
    fi
    log "SHA256 MISMATCH for $file (expected $sha, got $(sha256sum "$dest.part" | cut -d' ' -f1))"
  done
  rm -f "$dest.part"
  log "ERROR: couldn't get $file. If it no longer exists upstream, get a copy with the same sha256 and put it in"
  log "$DL/, set FTBTV_TOOLCHAIN_MIRROR, or update the pinned version (see packaging/README.md, \"Updating a pin\")."
  exit 1
}

# A stamp file records which archive a directory was unpacked from, so a version bump re-unpacks.
unpacked() { [[ -f "$1/.ftbtv-stamp" && "$(cat "$1/.ftbtv-stamp")" == "$2" ]]; }
stamp() { echo "$2" > "$1/.ftbtv-stamp"; }

# 7-Zip ------------------------------------------------------------------------------------------------------------
fetch "$SEVENZIP_FILE" "$SEVENZIP_URL" "$SEVENZIP_SHA256"
SZ_DIR="$CACHE/tools/7zip"
if ! unpacked "$SZ_DIR" "$SEVENZIP_SHA256"; then
  log "unpacking 7-Zip"
  rm -rf "$SZ_DIR"; mkdir -p "$SZ_DIR"
  tar -xJf "$DL/$SEVENZIP_FILE" -C "$SZ_DIR" 7zz
  stamp "$SZ_DIR" "$SEVENZIP_SHA256"
fi
SEVENZ="$SZ_DIR/7zz"

# zig --------------------------------------------------------------------------------------------------------------
fetch "$ZIG_FILE" "$ZIG_URL" "$ZIG_SHA256"
ZIG_DIR="$CACHE/tools/zig"
if ! unpacked "$ZIG_DIR" "$ZIG_SHA256"; then
  log "unpacking zig $ZIG_VERSION"
  rm -rf "$ZIG_DIR"; mkdir -p "$ZIG_DIR"
  tar -xJf "$DL/$ZIG_FILE" -C "$ZIG_DIR" --strip-components=1
  stamp "$ZIG_DIR" "$ZIG_SHA256"
fi
ZIG="$ZIG_DIR/zig"

# NSIS (makensis for Linux, from the Ubuntu .debs; no root needed) -------------------------------------------------
fetch "$NSIS_DEB" "$NSIS_DEB_URL" "$NSIS_DEB_SHA256"
fetch "$NSIS_COMMON_DEB" "$NSIS_COMMON_DEB_URL" "$NSIS_COMMON_DEB_SHA256"
NSIS_DIR="$CACHE/tools/nsis"
if ! unpacked "$NSIS_DIR" "$NSIS_DEB_SHA256/$NSIS_COMMON_DEB_SHA256"; then
  log "unpacking NSIS $NSIS_VERSION"
  rm -rf "$NSIS_DIR"; mkdir -p "$NSIS_DIR/x"
  dpkg-deb -x "$DL/$NSIS_DEB" "$NSIS_DIR/x"
  dpkg-deb -x "$DL/$NSIS_COMMON_DEB" "$NSIS_DIR/x"
  mv "$NSIS_DIR/x/usr/bin/makensis" "$NSIS_DIR/makensis"
  mv "$NSIS_DIR/x/usr/share/nsis" "$NSIS_DIR/share"
  rm -rf "$NSIS_DIR/x"
  stamp "$NSIS_DIR" "$NSIS_DEB_SHA256/$NSIS_COMMON_DEB_SHA256"
fi
MAKENSIS="$NSIS_DIR/makensis"
NSISDIR="$NSIS_DIR/share"

# Temurin JRE (Windows x64) ----------------------------------------------------------------------------------------
fetch "$JRE_FILE" "$JRE_URL" "$JRE_SHA256"
JRE_DIR="$CACHE/jre"
if ! unpacked "$JRE_DIR" "$JRE_SHA256"; then
  log "unpacking Temurin JRE $JRE_VERSION"
  rm -rf "$JRE_DIR" "$CACHE/jre.tmp"; mkdir -p "$CACHE/jre.tmp"
  "$SEVENZ" x -y -bso0 -bsp0 -o"$CACHE/jre.tmp" "$DL/$JRE_FILE"
  mv "$CACHE/jre.tmp"/jdk-* "$JRE_DIR"
  rm -rf "$CACHE/jre.tmp"
  stamp "$JRE_DIR" "$JRE_SHA256"
fi

# libmpv (Windows x86_64) ------------------------------------------------------------------------------------------
fetch "$MPV_FILE" "$MPV_URL" "$MPV_SHA256"
MPV_DIR="$CACHE/mpv"
if ! unpacked "$MPV_DIR" "$MPV_SHA256"; then
  log "unpacking libmpv $MPV_TAG"
  rm -rf "$MPV_DIR"; mkdir -p "$MPV_DIR"
  "$SEVENZ" x -y -bso0 -bsp0 -o"$MPV_DIR" "$DL/$MPV_FILE"
  stamp "$MPV_DIR" "$MPV_SHA256"
fi

cat <<EOF
FTBTV_CACHE=$CACHE
SEVENZ=$SEVENZ
ZIG=$ZIG
MAKENSIS=$MAKENSIS
NSISDIR=$NSISDIR
JRE_DIR=$JRE_DIR
JRE_VERSION=$JRE_VERSION
MPV_DIR=$MPV_DIR
MPV_VERSION=$MPV_FILE
EOF
