#!/usr/bin/env bash
# Copies what one person has watched in Plex into their ftbtv account. Meant to run every 15 minutes from cron on the
# machine Plex runs on. It works on a copy of Plex's database and never writes to Plex. See README.md.
#
# Settings: environment variables, or a file plex-sync.conf next to this script with the same names.
set -euo pipefail

HERE=$(cd "$(dirname "$(readlink -f "$0")")" && pwd)
if [[ -f $HERE/plex-sync.conf ]]; then
    # shellcheck disable=SC1091  # written by the person who installs this
    . "$HERE/plex-sync.conf"
fi

FTBTV_USER=${FTBTV_USER:?set FTBTV_USER to the ftbtv username that should get the history}
PLEX_ACCOUNT=${PLEX_ACCOUNT:-1} # 1 is the owner of the Plex server
PLEX_DATA=${PLEX_DATA:-/var/lib/plexmediaserver/Library/Application Support/Plex Media Server}
# How to run a command in ftbtv's api container. On another machine, put ssh in front (see README.md).
FTBTV_EXEC=${FTBTV_EXEC:-docker compose --project-directory $HERE/../.. exec -T api}
STATE=${STATE_DIR:-${XDG_STATE_HOME:-$HOME/.local/state}/ftbtv-plex-sync}

DB="$PLEX_DATA/Plug-in Support/Databases/com.plexapp.plugins.library.db"
[[ -r $DB ]] || { echo "plex-sync: can't read $DB (check PLEX_DATA and this user's permissions)" >&2 && exit 1; }

umask 077 # the copy holds everybody's Plex history
mkdir -p "$STATE"
exec 9>"$STATE/lock"
flock -n 9 || exit 0 # the previous run is still going

# Nothing changed in Plex since last time: done.
signature="$FTBTV_USER $PLEX_ACCOUNT $(stat -c '%s %Y' "$DB" "$DB-wal" 2>/dev/null | tr '\n' ' ' || true)"
[[ $signature != "$(cat "$STATE/signature" 2>/dev/null || true)" ]] || exit 0

tmp=$(mktemp -d "$STATE/copy.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
cp "$DB" "$tmp/library.db"
[[ ! -f $DB-wal ]] || cp "$DB-wal" "$tmp/library.db-wal"
python3 -I "$HERE/plex_export.py" "$tmp/library.db" --account "$PLEX_ACCOUNT" >"$tmp/export.jsonl"
[[ -s $tmp/export.jsonl ]] || { echo "plex-sync: nothing to export for Plex account $PLEX_ACCOUNT" >&2 && exit 1; }

last=$STATE/last-$FTBTV_USER.jsonl
if ! cmp -s "$tmp/export.jsonl" "$last"; then
    read -ra run <<<"$FTBTV_EXEC"
    printf '%s ' "$(date -Is)"
    "${run[@]}" python -m app.cli import-plex /dev/stdin --user "$FTBTV_USER" <"$tmp/export.jsonl"
    mv "$tmp/export.jsonl" "$last"
fi
printf '%s\n' "$signature" >"$STATE/signature"
