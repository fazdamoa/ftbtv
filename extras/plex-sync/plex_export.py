"""Export one Plex account's watch state as ftbtv import records (JSON lines on stdout).

    python3 -I plex_export.py <copy of com.plexapp.plugins.library.db> [--account 1] [--partial-days 30]

Reads a *copy* of the Plex database (plex-sync.sh makes it; never open the live file). Stdlib only.
Records: {"itemId": "s1396:1:3" | "m603", "watched": bool, "positionMs", "durationMs", "plays", "at": unix s}
- watched: anything in the account's view history, or marked watched (view_count > 0)
- partly watched (resume point, not watched): only if touched in the last --partial-days days
Titles Plex can't tie to a TMDB id (no tmdb:// guid) are skipped.
Also, for every movie/episode where Plex detected end credits: {"itemId", "creditsMs"} (credits length = file
duration − start of the last credits marker, if that's in the final 30 % of the file).
"""

import argparse
import json
import sqlite3
import sys
import time


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("db")
    ap.add_argument("--account", type=int, default=1)
    ap.add_argument("--partial-days", type=int, default=30)
    a = ap.parse_args()
    c = sqlite3.connect(f"file:{a.db}?mode=ro", uri=True)

    tmdb: dict[str, int] = {}  # show/movie guid → TMDB id
    q = """select mi.guid, t.tag from metadata_items mi join taggings tg on tg.metadata_item_id = mi.id
           join tags t on t.id = tg.tag_id where t.tag_type = 314 and t.tag like 'tmdb://%'"""
    for guid, tag in c.execute(q):
        try:
            tmdb[guid] = int(tag[7:])
        except ValueError:
            pass

    # guid → (itemId, duration ms) for what's in the library now
    items: dict[str, tuple[str, int]] = {}
    for guid, dur in c.execute("select guid, duration from metadata_items where metadata_type = 1"):
        if guid in tmdb:
            items[guid] = (f"m{tmdb[guid]}", dur or 0)
    q = """select e.guid, e."index", s."index", sh.guid, e.duration from metadata_items e
           join metadata_items s on s.id = e.parent_id join metadata_items sh on sh.id = s.parent_id
           where e.metadata_type = 4"""
    for guid, ep, season, show_guid, dur in c.execute(q):
        if show_guid in tmdb and ep is not None and season is not None:
            items[guid] = (f"s{tmdb[show_guid]}:{season}:{ep}", dur or 0)

    out: dict[str, dict] = {}

    def rec(item_id: str) -> dict:
        return out.setdefault(
            item_id, {"itemId": item_id, "watched": False, "positionMs": 0, "durationMs": 0, "plays": 0, "at": 0}
        )

    # view history (kept even after a file is deleted from the library)
    q = """select metadata_type, guid, grandparent_guid, parent_index, "index", viewed_at from metadata_item_views
           where account_id = ? and metadata_type in (1, 4)"""
    for mtype, guid, show_guid, season, ep, viewed in c.execute(q, (a.account,)):
        if mtype == 1:
            item_id = items.get(guid, (f"m{tmdb[guid]}", 0))[0] if guid in tmdb or guid in items else None
        else:
            item_id = f"s{tmdb[show_guid]}:{season}:{ep}" if show_guid in tmdb and season is not None and ep is not None else None
        if item_id is None:
            continue
        r = rec(item_id)
        r["watched"] = True
        r["plays"] += 1
        r["at"] = max(r["at"], int(viewed or 0))

    # per-item settings: marked watched, play counts, resume points
    cutoff = time.time() - a.partial_days * 86400
    q = """select guid, view_offset, view_count, last_viewed_at, updated_at from metadata_item_settings
           where account_id = ?"""
    for guid, offset, count, last_viewed, updated in c.execute(q, (a.account,)):
        if guid not in items:
            continue
        item_id, dur = items[guid]
        at = int(last_viewed or updated or 0)
        if count and count > 0:
            r = rec(item_id)
            r["watched"] = True
            r["plays"] = max(r["plays"], count)
            r["at"] = max(r["at"], at)
        elif offset and offset > 0 and at >= cutoff:
            r = rec(item_id)
            if not r["watched"]:
                r["positionMs"] = int(offset)
                r["at"] = max(r["at"], at)
        if item_id in out and dur:
            out[item_id]["durationMs"] = int(dur)

    # end credits: length from the end of the file (fits other versions of the same cut)
    guid_item = {g: v[0] for g, v in items.items()}
    q = """select mi.guid, max(tg.time_offset), (select max(md.duration) from media_items md where md.metadata_item_id = mi.id)
           from taggings tg join tags t on t.id = tg.tag_id join metadata_items mi on mi.id = tg.metadata_item_id
           where t.tag_type = 12 and tg.text = 'credits' and mi.metadata_type in (1, 4) group by mi.id"""
    credits: dict[str, int] = {}
    for guid, start, dur in c.execute(q):
        if guid in guid_item and start and dur and 0.7 * dur <= start < dur:
            credits[guid_item[guid]] = int(dur - start)

    for r in sorted(out.values(), key=lambda r: r["itemId"]):
        if r["at"] > 0:
            sys.stdout.write(json.dumps(r, separators=(",", ":")) + "\n")
    for item_id in sorted(credits):
        sys.stdout.write(json.dumps({"itemId": item_id, "creditsMs": credits[item_id]}, separators=(",", ":")) + "\n")


if __name__ == "__main__":
    main()
