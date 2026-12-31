"""Hide titles with no good release from Home/Browse rows (not from Search, so anything can still be requested).

A movie/show is *available* when the library has a non-junk version, or a search finds a cached, positive-rank,
non-junk release (the same rules as playback: junk_reason, too_small, programs in torrents). Shows are judged by
their latest aired episode. Only titles from this year or last (or with no year) are judged. Checks run in the
background (FTBTV_LOOPS) at one title every CHECK_INTERVAL s, in the order rows are shown; titles not checked yet
are shown. Unavailable titles are re-checked every UNAVAILABLE_TTL while they keep appearing in rows, so they come back
on their own once a good release exists.
"""

import asyncio
import logging
import math
from datetime import timedelta

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition.models import TitleAvailability
from app.db import sessionmaker
from app.deps import ProblemError
from app.ids import ItemId, parse_item_id
from app.models import Version, utcnow
from app.schemas import Card

log = logging.getLogger("ftbtv.availability")

AVAILABLE_TTL = timedelta(days=3)
UNAVAILABLE_TTL = timedelta(hours=6)
ERROR_TTL = timedelta(hours=1)
SEEN_WINDOW = timedelta(days=7)  # keep re-checking titles that appeared in a row this recently
CHECK_INTERVAL = 4.0
REFRESH_INTERVAL = 1800.0
CACHE_CHECK_MAX = 50

_queue: dict[str, None] = {}  # ordered set, oldest first
_seen: dict[str, object] = {}  # item id → last time it was shown (flushed to the DB by the refresher)


def reset_state() -> None:
    _queue.clear()
    _seen.clear()


NEW_YEARS = 1  # judged: released this year or last (fakes cluster around new films); older titles always shown


def _key(card: Card) -> str | None:
    """Movie/show cards from recent years are judged; episodes/seasons never appear in these rows."""
    if card.id[:1] not in ("m", "s") or ":" in card.id:
        return None
    if card.year is not None and card.year < utcnow().year - NEW_YEARS:
        return None
    return card.id


def enqueue(keys: list[str]) -> None:
    for k in keys:
        _queue.setdefault(k, None)


async def filter_cards(db: AsyncSession, cards: list[Card]) -> list[Card]:
    """Drops cards known to have no good release, queues unknown/due ones. A library title counts as available only
    through a non-junk version (a fake added by an early play doesn't keep it in the rows)."""
    keys = [k for c in cards if (k := _key(c))]
    if not keys:
        return cards
    now = utcnow()
    rows = {
        r.item_id: r
        for r in (await db.execute(select(TitleAvailability).where(TitleAvailability.item_id.in_(keys)))).scalars()
    }
    enqueue([k for k in keys if (r := rows.get(k)) is None or r.next_check_at <= now])
    for k in keys:
        _seen[k] = now
    hidden = {k for k, r in rows.items() if r.available is False}
    return [c for c in cards if _key(c) not in hidden]


# ── checking ─────────────────────────────────────────────────────────────────
async def _library_has_good(db: AsyncSession, title, episode) -> bool:
    from app.acquisition import service

    if title.kind == "movie" or episode is not None:
        return bool(await service._library(db, title, episode))
    q = select(Version.id).where(Version.title_id == title.id, Version.status == "ok").limit(1)
    return (await db.execute(q)).first() is not None


async def evaluate(db: AsyncSession, item: ItemId) -> tuple[bool, str]:
    """(available, detail) for a movie or show id."""
    from app.acquisition import search as srch
    from app.acquisition import service
    from app.catalog import service as catalog

    title = await catalog.ensure_title(db, item)
    if await _library_has_good(db, title, None):
        return True, "in library"
    if item.kind == "show":
        last = (title.extra or {}).get("lastEpisode") or {}
        if not last.get("season") or not last.get("episode"):
            return False, "no aired episodes"
        item = ItemId("episode", item.tmdb_id, int(last["season"]), int(last["episode"]))
    title, episode = await service._ensure_item(db, item)
    if episode is not None and await _library_has_good(db, title, episode):
        return True, "in library"
    meta = await service.item_meta(db, title, episode)
    await db.commit()
    if not meta.imdb_id:
        return False, "no IMDb id"
    good = sorted((c for c in await srch.search(item, meta) if c.rank > 0), key=lambda c: c.rank, reverse=True)
    if not good:
        return False, "no good release"
    top = good[:CACHE_CHECK_MAX]
    await srch.check_cached(top, meta)
    ok = [c for c in top if c.cached and not c.dead]
    return (True, f"{len(ok)} cached") if ok else (False, f"{len(good)} good, none cached")


async def check(item_id: str) -> bool | None:
    """Evaluate one title and store the result. Never raises."""
    now = utcnow()
    try:
        item = parse_item_id(item_id)
        async with sessionmaker()() as db:
            try:
                available, detail = await evaluate(db, item)
                ttl = AVAILABLE_TTL if available else UNAVAILABLE_TTL
            except ProblemError as e:
                if e.status == 404:  # gone from TMDB
                    available, detail, ttl = False, "not on TMDB", AVAILABLE_TTL
                else:
                    available, detail, ttl = None, f"{e.status} {e.type}", ERROR_TTL
            row = await db.get(TitleAvailability, item_id)
            if row is None:
                row = TitleAvailability(item_id=item_id, last_seen_at=_seen.get(item_id, now))
                db.add(row)
            if available is not None or row.available is None:
                row.available = available
            row.detail, row.checked_at, row.next_check_at = detail[:200], now, now + ttl
            await db.commit()
            log.info("availability %s: %s (%s)", item_id, available, detail)
            return available
    except asyncio.CancelledError:
        raise
    except Exception as e:  # noqa: BLE001  (a provider/TorBox hiccup must not kill the loop)
        log.warning("availability check %s failed: %s", item_id, type(e).__name__)
        return None


async def _refresh_once() -> None:
    """Flush last-seen times, then queue due titles that were shown recently."""
    now = utcnow()
    async with sessionmaker()() as db:
        seen = dict(_seen)
        for k, t in seen.items():
            await db.execute(update(TitleAvailability).where(TitleAvailability.item_id == k).values(last_seen_at=t))
        due = (
            await db.execute(
                select(TitleAvailability.item_id)
                .where(TitleAvailability.next_check_at <= now, TitleAvailability.last_seen_at >= now - SEEN_WINDOW)
                .order_by(TitleAvailability.next_check_at)
            )
        ).scalars()
        enqueue(list(due))
        await db.commit()


async def run() -> None:
    """Worker + periodic refresh; started by acquisition.tasks when FTBTV_LOOPS=1."""
    last_refresh = -math.inf  # not 0: the clock may count from the machine's start
    loop = asyncio.get_running_loop()
    while True:
        if loop.time() - last_refresh >= REFRESH_INTERVAL:
            last_refresh = loop.time()
            try:
                await _refresh_once()
            except Exception as e:  # noqa: BLE001
                log.warning("availability refresh failed: %s", type(e).__name__)
        if not _queue:
            await asyncio.sleep(2)
            continue
        key = next(iter(_queue))
        _queue.pop(key, None)
        await check(key)
        await asyncio.sleep(CHECK_INTERVAL)
