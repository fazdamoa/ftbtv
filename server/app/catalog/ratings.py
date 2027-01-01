"""ItemDetail.ratings: TMDB vote average + MDBList (Rotten Tomatoes critics/audience, IMDb, Metacritic).

Cached per title in `Title.extra["ratings"] = {"data": {...}, "fetchedAt": iso}`. Fresh for 7 days (24 h for titles
released in the last 60 days). A stale/missing entry triggers one MDBList call (single-flight per title, daily
budget in the client); the detail request waits at most `TIMEOUT` seconds for it, then serves what's cached and the
call finishes and persists in the background. Errors serve stale data and back off for an hour."""

import asyncio
import logging
import time
from datetime import UTC, date, datetime, timedelta

from sqlalchemy import select

from app.clients.mdblist import MdblistError, get_mdblist
from app.db import sessionmaker
from app.models import Title, utcnow
from app.schemas import Ratings

log = logging.getLogger("ftbtv.ratings")

TIMEOUT = 3.0
FRESH = timedelta(days=7)
FRESH_RECENT = timedelta(hours=24)
RECENT_DAYS = 60
ERROR_BACKOFF = 3600.0

_clock = time.monotonic
_inflight: dict[tuple[str, int], asyncio.Task] = {}
_backoff: dict[tuple[str, int], float] = {}
_background: set[asyncio.Task] = set()


def reset_state() -> None:
    _inflight.clear()
    _backoff.clear()


async def drain() -> None:
    """Tests: wait for background persists."""
    while _background:
        await asyncio.gather(*list(_background), return_exceptions=True)


# ── mapping ──────────────────────────────────────────────────────────────────
def _num(v) -> float | None:
    try:
        f = float(v)
    except (TypeError, ValueError):
        return None
    return f if f > 0 else None  # MDBList uses 0/null for "no rating"


def _pct(r: dict | None) -> int | None:
    if not r:
        return None
    v = _num(r.get("value"))
    if v is None:
        v = _num(r.get("score"))
    return round(v) if v is not None and v <= 100 else None


def _votes(r: dict | None) -> int | None:
    v = _num(r.get("votes")) if r else None
    return int(v) if v is not None else None


def map_mdblist(body: dict | None) -> dict:
    """MDBList body → the stored subset {tomatometer, audienceScore, imdb, metacritic, criticCount,
    audienceCount} (ints/floats or None)."""
    by_src: dict[str, dict] = {}
    for r in (body or {}).get("ratings") or []:
        if isinstance(r, dict) and r.get("source"):
            by_src.setdefault(str(r["source"]).lower(), r)
    imdb = by_src.get("imdb")
    imdb_v = _num(imdb.get("value")) if imdb else None
    if imdb_v is None and imdb:
        s = _num(imdb.get("score"))
        imdb_v = s / 10 if s is not None else None
    if imdb_v is not None and imdb_v > 10:
        imdb_v = imdb_v / 10
    audience = by_src.get("popcorn") or by_src.get("tomatoesaudience") or by_src.get("audience")
    return {
        "tomatometer": _pct(by_src.get("tomatoes")),
        "audienceScore": _pct(audience),
        "imdb": round(imdb_v, 1) if imdb_v is not None else None,
        "metacritic": _pct(by_src.get("metacritic")),
        "criticCount": _votes(by_src.get("tomatoes")),
        "audienceCount": _votes(audience),
    }


def build(data: dict | None, tmdb: float | None) -> Ratings | None:
    d = data or {}
    tm, au = d.get("tomatometer"), d.get("audienceScore")
    out = Ratings(
        tomatometer=tm,
        tomatometer_state=None if tm is None else ("fresh" if tm >= 60 else "rotten"),
        audience_score=au,
        audience_state=None if au is None else ("upright" if au >= 60 else "spilled"),
        imdb=d.get("imdb"),
        metacritic=d.get("metacritic"),
        tmdb=round(tmdb, 1) if tmdb else None,
        critic_count=d.get("criticCount") if tm is not None else None,
        audience_count=d.get("audienceCount") if au is not None else None,
    )
    return out if any(v is not None for v in out.model_dump().values()) else None


# ── cache policy ─────────────────────────────────────────────────────────────
def _released_recently(t: Title) -> bool:
    try:
        rel = date.fromisoformat(t.release_date or "")
    except ValueError:
        return False
    return (datetime.now(UTC).date() - rel).days <= RECENT_DAYS


def _fresh(t: Title, entry: dict | None) -> bool:
    if not entry or not entry.get("fetchedAt"):
        return False
    if "criticCount" not in (entry.get("data") or {}):
        return False  # stored before counts existed: fetch once more
    try:
        fetched = datetime.fromisoformat(entry["fetchedAt"])
    except ValueError:
        return False
    return utcnow() - fetched < (FRESH_RECENT if _released_recently(t) else FRESH)


def _entry(data: dict) -> dict:
    return {"data": data, "fetchedAt": utcnow().isoformat(timespec="seconds")}


def _store(t: Title, entry: dict) -> None:
    t.extra = {**(t.extra or {}), "ratings": entry}  # reassign: JSON columns don't track in-place mutation


async def _fetch(kind: str, tmdb_id: int) -> dict:
    body = await get_mdblist().get_title(kind, tmdb_id)
    return map_mdblist(body)


async def _persist_when_done(task: asyncio.Task, kind: str, tmdb_id: int) -> None:
    try:
        data = await task
    except Exception:  # noqa: BLE001  (already handled by the waiting request)
        return
    try:
        async with sessionmaker()() as db:
            t = (
                await db.execute(select(Title).where(Title.kind == kind, Title.tmdb_id == tmdb_id))
            ).scalar_one_or_none()
            if t is not None:
                _store(t, _entry(data))
                await db.commit()
    except Exception as e:  # noqa: BLE001
        log.warning("ratings persist failed for %s %s: %s", kind, tmdb_id, type(e).__name__)


def _spawn(coro) -> None:
    task = asyncio.ensure_future(coro)
    _background.add(task)
    task.add_done_callback(_background.discard)


def apply(t: Title, entry: dict | None) -> None:
    """Store a fresh cache entry from `lookup` on the Title (caller's session; the caller commits)."""
    if entry is not None:
        _store(t, entry)


async def ratings_for(t: Title, *, timeout: float = TIMEOUT) -> Ratings | None:  # noqa: ASYNC109
    out, entry = await lookup(t, timeout=timeout)
    apply(t, entry)
    return out


async def lookup(t: Title, *, timeout: float = TIMEOUT) -> tuple[Ratings | None, dict | None]:  # noqa: ASYNC109
    """(ratings, new cache entry or None). Doesn't touch the session, so it can run concurrently with other DB
    work; pass the entry to `apply`. When MDBList is slower than `timeout`, the in-flight call persists through
    its own session when it completes."""
    entry = (t.extra or {}).get("ratings")
    cached = entry.get("data") if isinstance(entry, dict) else None
    mdb = get_mdblist()
    key = (t.kind, t.tmdb_id)
    if not mdb.enabled or _fresh(t, entry) or _backoff.get(key, 0) > _clock() or mdb.budget_left() <= 0:
        return build(cached, t.rating), None

    task = _inflight.get(key)
    if task is None:
        task = asyncio.ensure_future(_fetch(t.kind, t.tmdb_id))
        _inflight[key] = task
        task.add_done_callback(lambda _f, k=key: _inflight.pop(k, None))
    try:
        data = await asyncio.wait_for(asyncio.shield(task), timeout)
    except TimeoutError:
        log.info("MDBList slow for %s %s; serving cache, refreshing in background", *key)
        _spawn(_persist_when_done(task, *key))
        return build(cached, t.rating), None
    except MdblistError as e:
        log.warning("MDBList failed for %s %s: %s", key[0], key[1], e.code)
        _backoff[key] = _clock() + ERROR_BACKOFF
        return build(cached, t.rating), None
    except Exception as e:  # noqa: BLE001
        log.warning("ratings lookup failed for %s %s: %s", key[0], key[1], type(e).__name__)
        _backoff[key] = _clock() + ERROR_BACKOFF
        return build(cached, t.rating), None
    return build(data, t.rating), _entry(data)
