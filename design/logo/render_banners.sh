#!/usr/bin/env bash
# Renders the Android TV launcher banner (16:9): emblem + "ftbtv" wordmark, with headless Chromium (Playwright's build).
# Usage: design/logo/render_banners.sh [path/to/chrome]
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
CHROME=${1:-$(ls -d ~/.cache/ms-playwright/chromium-*/chrome-linux64/chrome | tail -1)}
RES="$HERE/../../android/app/src/main/res"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
for spec in "xhdpi 320 180" "xxxhdpi 640 360"; do
  set -- $spec
  cat > "$tmp/b.html" <<HTML
<!doctype html><html><body style="margin:0;width:${2}px;height:${3}px;overflow:hidden;display:flex;align-items:center;
justify-content:center;gap:$(( $2 / 64 ))px;background:radial-gradient(110% 140% at 25% 45%,#232850 0%,#12142a 50%,#0a0a0f 100%)">
<img src="file://$HERE/emblem.png" style="width:$(( $2 * 32 / 100 ))px">
<img src="file://$HERE/wordmark.svg" style="width:$(( $2 * 40 / 100 ))px"></body></html>
HTML
  mkdir -p "$RES/drawable-$1"
  "$CHROME" --headless=new --no-sandbox --disable-gpu --hide-scrollbars --allow-file-access-from-files \
    --screenshot="$RES/drawable-$1/tv_banner.png" --window-size="$2,$3" "file://$tmp/b.html" 2>/dev/null
done
