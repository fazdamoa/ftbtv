"""Watch state from outside ftbtv (Plex), merged into `progress` so it counts everywhere: episodes and movies show
as watched, Next up continues shows you're watching elsewhere, Continue watching picks up a recent partial play, and
recommendations leave out what you've seen.

Input records (JSON lines, from extras/plex-sync/plex_export.py):
  {"itemId": "s1396:1:3" | "m603", "watched": bool, "positionMs": int, "durationMs": int, "plays": int, "at": unix s}

Credits records (`{"itemId", "creditsMs"}`: length of the end credits, from Plex's markers) go to credits_marks and
feed the "watched" rule (finish.py); afterwards unwatched progress that now counts as finished is marked watched.

Rules: ftbtv's own row wins if it's as new or newer (`updated_at >= at`); watched is sticky (a later partial play
elsewhere doesn't unmark it); nothing is ever deleted. Re-importing the same file changes nothing."""

import json
from dataclasses import dataclass
from datetime import UTC, datetime

from sqlalchemy import delete, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.ids import parse_item_id
from app.models import Progress, TasteSeed, utcnow
from app.playback import finish
from app.playback.models import CreditsMark


@dataclass(slots=True)
class ImportResult:
    read: int = 0
    added: int = 0
    updated: int = 0
    unchanged: int = 0
    skipped: int = 0


def parse_lines(text: str) -> list[dict]:
    out = []
    for line in text.splitlines():
        line = line.strip()
        if line:
            out.append(json.loads(line))
    return out


async def import_watch_state(db: AsyncSession, user_id: int, records: list[dict], source: str = "plex") -> ImportResult:
    """Doesn't commit. Also drops this user's title-level taste seeds from `source` (the episode-level rows replace
    them, and keeping both would count the same viewing twice)."""
    r = ImportResult()
    best: dict[str, dict] = {}
    for d in records:
        if "at" not in d and "creditsMs" in d:
            continue  # a credits record (import_credits)
        r.read += 1
        try:
            item = parse_item_id(str(d["itemId"]))
            at = datetime.fromtimestamp(int(d["at"]), UTC).replace(tzinfo=None)
        except (KeyError, ValueError, TypeError, OverflowError):
            r.skipped += 1
            continue
        if item.kind not in ("movie", "episode"):
            r.skipped += 1
            continue
        rec = {
            "item": item,
            "at": at,
            "watched": bool(d.get("watched")),
            "position": min(finish.MAX_MS, max(0, int(d.get("positionMs") or 0))),
            "duration": min(finish.MAX_MS, max(0, int(d.get("durationMs") or 0))),
            "plays": min(10_000, max(0, int(d.get("plays") or 0))),
        }
        prev = best.get(str(item))
        if prev is None or (rec["watched"], rec["at"]) > (prev["watched"], prev["at"]):
            best[str(item)] = rec
    if not best:
        return r
    existing = {
        p.item_id: p
        for p in (
            await db.execute(select(Progress).where(Progress.user_id == user_id, Progress.item_id.in_(list(best))))
        ).scalars()
    }
    for key, rec in best.items():
        p = existing.get(key)
        if p is not None and p.updated_at >= rec["at"]:
            r.unchanged += 1
            continue
        if not rec["watched"] and (rec["position"] <= 0 or (p is not None and p.watched)):
            r.unchanged += 1  # nothing to add, or a partial re-watch of something already watched
            continue
        if p is None:
            item = rec["item"]
            p = Progress(
                user_id=user_id,
                item_id=key,
                show_tmdb_id=item.tmdb_id if item.kind == "episode" else None,
                position_ms=0,
                duration_ms=0,
                watched=False,
                play_count=0,
            )
            db.add(p)
            r.added += 1
        else:
            r.updated += 1
        if rec["duration"]:
            p.duration_ms = rec["duration"]
        if rec["watched"]:
            p.watched = True
            p.position_ms = 0
            p.play_count = max(p.play_count or 0, rec["plays"] or 1)
        else:
            p.position_ms = rec["position"]
        p.updated_at = rec["at"]
    await db.execute(delete(TasteSeed).where(TasteSeed.user_id == user_id, TasteSeed.source == source))
    return r


async def import_credits(db: AsyncSession, records: list[dict], source: str = "plex") -> int:
    """Upserts credits lengths; returns how many changed. Doesn't commit."""
    marks: dict[str, int] = {}
    for d in records:
        try:
            item = parse_item_id(str(d["itemId"]))
            ms = int(d["creditsMs"])
        except (KeyError, ValueError, TypeError):
            continue
        if item.kind in ("movie", "episode") and 0 < ms <= 30 * 60_000:
            marks[str(item)] = ms
    if not marks:
        return 0
    have = {
        m.item_id: m
        for m in (await db.execute(select(CreditsMark).where(CreditsMark.item_id.in_(list(marks))))).scalars()
    }
    changed = 0
    for key, ms in marks.items():
        m = have.get(key)
        if m is None:
            db.add(CreditsMark(item_id=key, credits_ms=ms, source=source, updated_at=utcnow()))
        elif m.credits_ms != ms:
            m.credits_ms, m.updated_at = ms, utcnow()
        else:
            continue
        changed += 1
    return changed


async def sweep_finished(db: AsyncSession) -> int:
    """Marks unwatched progress (any user) watched where it now counts as finished, e.g. stopped in the credits
    before the credits rule existed, or a Plex partial play. Keeps updated_at. Doesn't commit."""
    rows = (
        (
            await db.execute(
                select(Progress).where(Progress.watched.is_(False), Progress.position_ms > 0, Progress.duration_ms > 0)
            )
        )
        .scalars()
        .all()
    )
    if not rows:
        return 0
    credits = dict(
        (
            await db.execute(
                select(CreditsMark.item_id, CreditsMark.credits_ms).where(
                    CreditsMark.item_id.in_([p.item_id for p in rows])
                )
            )
        ).all()
    )
    n = 0
    for p in rows:
        if finish.finished(p.item_id, p.position_ms, p.duration_ms, credits.get(p.item_id)):
            p.watched = True
            p.play_count = (p.play_count or 0) + 1
            n += 1
    return n
