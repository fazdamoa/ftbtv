#!/usr/bin/env bash
# Runs inside the container that smoke-test.sh starts. Args: <installer .exe path> [seconds to wait for the app window]
# Writes results (logs, screenshot, report.txt) to /out. Exit code 0 = every check passed.
set -uo pipefail
INSTALLER="$1"
APP_WAIT="${2:-25}"
OUT=/out
REPORT="$OUT/report.txt"
: > "$REPORT"
FAILS=0
say() { echo "$*" | tee -a "$REPORT"; }
check() { if eval "$2"; then say "PASS  $1"; else say "FAIL  $1"; FAILS=$((FAILS + 1)); fi; }

rm -f /tmp/.X99-lock /tmp/.X11-unix/X99   # stale lock from the image build
Xvfb :99 -screen 0 1280x800x24 -ac -nolisten tcp >/dev/null 2>&1 &
for _ in $(seq 1 50); do xdpyinfo >/dev/null 2>&1 && break; sleep 0.2; done
xdpyinfo >/dev/null 2>&1 || { echo "Xvfb didn't start" | tee -a "$REPORT"; exit 1; }
U=$(whoami)
C="$WINEPREFIX/drive_c"
LAD="$C/users/$U/AppData/Local"
RAD="$C/users/$U/AppData/Roaming"
INST="$LAD/Programs/ftbtv-app"
WIN_INST='C:\users\'"$U"'\AppData\Local\Programs\ftbtv-app'
LOGS="$LAD/ftbtv-app/logs"
UNINST_KEY='HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\ftbtv-app'

# Another program that also calls itself "ftbtv" and uses that name for its folders, shortcut and registry key. Installing,
# updating and uninstalling must not touch it.
OTHER_LNK="$RAD/Microsoft/Windows/Start Menu/Programs/ftbtv.lnk"
mkdir -p "$LAD/Programs/ftbtv/app" "$RAD/ftbtv" "$LAD/ftbtv/cache" "$(dirname "$OTHER_LNK")"
for f in "$LAD/Programs/ftbtv/ftbtv.exe" "$LAD/Programs/ftbtv/app/other.jar" "$RAD/ftbtv/settings.json" "$LAD/ftbtv/cache/x" "$OTHER_LNK"; do
  echo "other app" > "$f"
done
OTHER_KEY='HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\ftbtv'
wine reg add "$OTHER_KEY" /v DisplayName /d "other ftbtv" /f >/dev/null 2>&1
other_app() {
  ( cd "$C/users/$U/AppData" && find Local/Programs/ftbtv Roaming/ftbtv Local/ftbtv "${OTHER_LNK#"$C/users/$U/AppData/"}" -type f -exec sha256sum {} + | sort
    wine reg query "$OTHER_KEY" 2>/dev/null | tr -d '\r' )
}
# shellcheck disable=SC2034  # used in a check below, through eval
OTHER_BEFORE="$(other_app)"

say "== 1. silent install"
cp "$INSTALLER" /tmp/setup.exe
timeout 300 wine /tmp/setup.exe /S; say "installer exit code $?"
wineserver -w
for f in ftbtv-app.exe ftbtv.ico uninstall.exe app/ftbtv.cfg runtime/bin/server/jvm.dll runtime/lib/modules \
         runtime/legal/java.base/LICENSE mpv/libmpv-2.dll mpv/openssl.cnf licenses/GPL-3.0.txt licenses/THIRD-PARTY-NOTICES.txt; do
  check "installed $f" "[[ -f '$INST/$f' ]]"
done
check "no headers/import libs in mpv/" "[[ -z \"\$(find '$INST/mpv' -name '*.h' -o -name '*.a' -o -name '*.lib')\" ]]"
LNK="$RAD/Microsoft/Windows/Start Menu/Programs/ftbtv-app/ftbtv.lnk"
check "start menu shortcut" "[[ -f '$LNK' ]]"
check "AUMID plugin ran on the shortcut (ShortcutAumidResult=ok)" \
  "wine reg query 'HKCU\\Software\\ftbtv-app' /v ShortcutAumidResult 2>/dev/null | grep -q 'REG_SZ *ok'"
# wine's IShellLink accepts the property but doesn't write it into the .lnk, so this is informational only:
grep -qa 'a.p.p...f.t.b.t.v...d.e.s.k.t.o.p' "$LNK" && say "info  .lnk contains the AUMID" || say "info  .lnk has no AUMID (expected under wine)"
wine reg query 'HKCU\Software\ftbtv-app' >> "$REPORT" 2>&1
wine reg query "$UNINST_KEY" > "$OUT/uninstall-key.txt" 2>&1
cat "$OUT/uninstall-key.txt" >> "$REPORT"
for v in DisplayName DisplayIcon DisplayVersion Publisher EstimatedSize UninstallString QuietUninstallString NoModify NoRepair; do
  check "uninstall key has $v" "grep -q '$v' '$OUT/uninstall-key.txt'"
done
check "DisplayName is ftbtv" "grep -Eq 'DisplayName +REG_SZ +ftbtv' '$OUT/uninstall-key.txt'"

say "== 2. launch ftbtv-app.exe (GUI subsystem, log file mode)"
( cd /tmp && timeout 600 wine "$WIN_INST\\ftbtv-app.exe" --smoke-arg ) &
APP_PID=$!
for _ in $(seq 1 "$APP_WAIT"); do
  sleep 1
  grep -q -E 'FTBTV_SMOKE window shown|Window opened|window opened' "$LOGS/launcher.log" 2>/dev/null && break
done
sleep 4   # let it paint
import -window root "$OUT/screenshot.png" 2>/dev/null && say "screenshot saved"
cp "$LOGS/launcher.log" "$OUT/launcher-1.log" 2>/dev/null
check "launcher log written" "[[ -s '$LOGS/launcher.log' ]]"
check "JVM created" "grep -q 'JVM created' '$LOGS/launcher.log'"
check "main called" "grep -q 'calling app/ftbtv/desktop/MainKt.main' '$LOGS/launcher.log'"
if [[ -n "${FTBTV_FAKE:-}" ]]; then
  check "fake app reached main (stdout captured)" "grep -q 'FTBTV_SMOKE main reached' '$LOGS/launcher.log'"
  check "stderr captured" "grep -q 'FTBTV_SMOKE stderr works' '$LOGS/launcher.log'"
  check "ftbtv.home passed" "grep -qi 'ftbtv.home=C:.*Programs.ftbtv-app' '$LOGS/launcher.log'"
  check "ftbtv.mpvDir passed" "grep -qi 'ftbtv.mpvDir=C:.*Programs.ftbtv-app.mpv' '$LOGS/launcher.log'"
  check "OpenSSL inside libmpv reads its configuration from the install folder" "grep -qi 'OPENSSL_CONF=C:.*Programs.ftbtv-app.mpv.openssl.cnf' '$LOGS/launcher.log'"
  check "libmpv found by the app" "grep -q 'libmpv present=true' '$LOGS/launcher.log'"
  check "second classpath jar used" "grep -q 'dep=from second jar' '$LOGS/launcher.log'"
  check "user args passed through" "grep -q 'args=\[--smoke-arg\]' '$LOGS/launcher.log'"
  check "window shown" "grep -q 'FTBTV_SMOKE window shown' '$LOGS/launcher.log'"
  # main returns at once; the process must stay alive until the window is disposed (DestroyJavaVM waits for the EDT)
  wait "$APP_PID"; say "app exit code $?"
  cp "$LOGS/launcher.log" "$OUT/launcher-1.log"
  check "process outlived main until the window closed" \
    "awk '/FTBTV_SMOKE main returning/{m=NR} /FTBTV_SMOKE window closing/{w=NR} END{exit !(m && w && w>m)}' '$LOGS/launcher.log' && grep -q 'JVM destroyed, exit code 0' '$LOGS/launcher.log'"
else
  check "main didn't throw" "! grep -q 'main threw' '$LOGS/launcher.log'"
  check "no JVM crash" "! grep -q 'A fatal error has been detected' '$LOGS/launcher.log'"
  say "(real app: left running; the update test closes it)"
fi

say "== 3. update while running: /S /RELAUNCH must close the app, upgrade in place and start it again"
mkdir -p "$RAD/ftbtv-app"; echo '{"keep":"me"}' > "$RAD/ftbtv-app/settings-smoke.json"
if [[ -n "${FTBTV_FAKE:-}" ]]; then
  ( cd /tmp && timeout 600 wine "$WIN_INST\\ftbtv-app.exe" --seconds=120 ) &
  sleep 12
fi
check "app is running before the update" "pgrep -f 'ftbtv-app.exe' >/dev/null"
T0=$(date +%s)
timeout 300 wine /tmp/setup.exe /S /RELAUNCH; say "update installer exit code $? after $(( $(date +%s) - T0 ))s"
sleep 15
check "relaunched app started (new launcher.log)" "grep -q 'JVM created' '$LOGS/launcher.log' && [[ \$(stat -c %Y '$LOGS/launcher.log') -ge $T0 ]]"
cp "$LOGS/launcher.log" "$OUT/launcher-2.log" 2>/dev/null
cp "$LOGS/launcher.prev.log" "$OUT/launcher-1b.log" 2>/dev/null
import -window root "$OUT/screenshot-relaunch.png" 2>/dev/null
wine taskkill /F /IM ftbtv-app.exe >/dev/null 2>&1; sleep 3

say "== 4. --console mode (std handles inherited from the caller)"
if [[ -n "${FTBTV_FAKE:-}" ]]; then
  ( cd /tmp && timeout 120 wine "$WIN_INST\\ftbtv-app.exe" --console --no-gui > "$OUT/console.txt" 2>&1 )
  check "--console: app output goes to the console" "grep -q 'FTBTV_SMOKE main reached' '$OUT/console.txt'"
else
  ( cd /tmp && timeout 45 wine "$WIN_INST\\ftbtv-app.exe" --console > "$OUT/console.txt" 2>&1 )
fi
check "--console: launcher output goes to the console" "grep -q 'JVM created' '$OUT/console.txt'"
wine taskkill /F /IM ftbtv-app.exe >/dev/null 2>&1; sleep 2; wineserver -k; sleep 1

mkdir -p "$OUT/logs"; cp -r "$LOGS"/. "$OUT/logs/" 2>/dev/null

say "== 5. silent uninstall"
wine "$WIN_INST\\uninstall.exe" /S; wineserver -w; sleep 2
check "program files removed" "[[ ! -e '$INST/ftbtv-app.exe' && ! -e '$INST/runtime' && ! -e '$INST/app' ]]"
check "install dir removed" "[[ ! -e '$INST' ]]"
check "start menu shortcut removed" "[[ ! -e '$LNK' ]]"
check "uninstall key removed" "! wine reg query '$UNINST_KEY' >/dev/null 2>&1"
check "user data kept" "[[ -f '$RAD/ftbtv-app/settings-smoke.json' ]]"
check "start menu folder removed" "[[ ! -e '$(dirname "$LNK")' ]]"
check "a program with the same name was left alone (files, data, shortcut, registry)" "[[ \"\$(other_app)\" == \"\$OTHER_BEFORE\" ]]"

say "== result: $FAILS failed check(s)"
exit $(( FAILS > 0 ))
