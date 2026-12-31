#!/usr/bin/env bash
# Smoke-tests a built installer under wine in docker (no Windows needed):
#   silent install → files/registry/shortcut AUMID → run ftbtv-app.exe under Xvfb (screenshot) → update over a running app
#   with /S /RELAUNCH → --console → silent uninstall (user data kept).
#
#   desktop/packaging/smoke/smoke-test.sh [--fake] [--keep-image] [installer.exe]
#
#   --fake        the installer was built from smoke/make-fake-stage.sh (enables the stand-in app's extra checks)
#   --keep-image  don't delete the ~2 GB image afterwards
# Default installer: the newest desktop/build/dist/ftbtv-windows-*.exe. Results: desktop/build/smoke/
# (report.txt, launcher logs, screenshot.png). Exit code 0 = all checks passed.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
DESKTOP="$(cd "$HERE/../.." && pwd)"
IMAGE="${FTBTV_SMOKE_IMAGE:-ftbtv-wine-smoke}"   # image and container name
FAKE=0; KEEP=0; EXE=""
for a in "$@"; do
  case "$a" in
    --fake) FAKE=1 ;;
    --keep-image) KEEP=1 ;;
    *) EXE="$a" ;;
  esac
done
[[ -n "$EXE" ]] || EXE=$(ls -t "$DESKTOP"/build/dist/ftbtv-windows-*.exe | head -n1)
EXE="$(cd "$(dirname "$EXE")" && pwd)/$(basename "$EXE")"
OUT="$DESKTOP/build/smoke"
rm -rf "$OUT"; mkdir -p "$OUT"; chmod 777 "$OUT"

avail_kb=$(df -Pk /var/lib/docker 2>/dev/null | awk 'NR==2 {print $4}'); avail_kb=${avail_kb:-$(df -Pk / | awk 'NR==2 {print $4}')}
need_gb=6; docker image inspect "$IMAGE" >/dev/null 2>&1 && need_gb=3   # ~2.5 GB for the image, ~1 GB per run
(( avail_kb > need_gb * 1024 * 1024 )) || { echo "less than $need_gb GB free; not running" >&2; exit 1; }

echo "building $IMAGE (~2 GB; cached layers after the first time)" >&2
docker build -q -t "$IMAGE" "$HERE" >&2
set +e
docker run --rm --name "$IMAGE-run" --memory 2g --shm-size 256m \
  -e FTBTV_FAKE="$( ((FAKE)) && echo 1 )" \
  -v "$EXE:/in/setup.exe:ro" -v "$OUT:/out" "$IMAGE" /in/setup.exe 40
rc=$?
set -e
if (( ! KEEP )); then
  docker image rm "$IMAGE" >/dev/null
  echo "removed image $IMAGE (rebuild: docker build -t $IMAGE desktop/packaging/smoke)" >&2
fi
echo "results in $OUT (exit $rc)" >&2
exit $rc
