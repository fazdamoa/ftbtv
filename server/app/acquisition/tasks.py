"""Background loops (follows, probe, reconcile). `start()` returns an async stop() or None.

Loops run only when FTBTV_LOOPS=1 (settings.ftbtv_loops), so dev servers and tests never start them."""

import asyncio
import logging
import uuid
from datetime import date

from sqlalchemy import select

from app.acquisition import device as dev
from app.acquisition.acquire import set_account_index
from app.config import get_settings
from app.db import sessionmaker
from app.ids import ItemId
from app.models import Episode, Follow, Job, Season, Title, Torrent, Version, utcnow

log = logging.getLogger("ftbtv.acquisition.loops")

FOLLOW_INTERVAL = 6 * 3600
PROBE_INTERVAL = 120  # × probe.PROBE_BATCH (2) ⇒ ≤ 60 requestdl links per hour
RECONCILE_INTERVAL = 24 * 3600
FOLLOW_MAX_PER_SHOW = 10
ACTIVE = ("queued", "searching", "downloading")


# ── follows ───────────────────────────────────────────────────────────────────
async def _has_ok_version(db, episode: Episode) -> bool:
    q = select(Version.id).where(Version.episode_id == episode.id, Version.status == "ok").limit(1)
    return (await db.execute(q)).first() is not None


async def _has_active_job(db, item_id: str) -> bool:
    q = select(Job.id).where(Job.item_id == item_id, Job.status.in_(ACTIVE)).limit(1)
    return (await db.execute(q)).first() is not None


async def follows_once(today: date | None = None) -> dict:
    """For each followed show: refresh the current and next season, then acquire aired episodes with no
    ok Version (cached ⇒ add now; uncached ⇒ a 'follow' request job)."""
    from app.acquisition import service
    from app.catalog import service as catalog

    today_s = (today or utcnow().date()).isoformat()
    stats = {"shows": 0, "added": 0, "requested": 0}
    async with sessionmaker()() as db:
        title_ids = list((await db.execute(select(Follow.title_id).distinct())).scalars())
    for tid in title_ids:
        try:
            async with sessionmaker()() as db:
                title = await db.get(Title, tid)
                if title is None or title.kind != "show":
                    continue
                stats["shows"] += 1
                await catalog.ensure_title(db, ItemId("show", title.tmdb_id))
                seasons = list((await db.execute(select(Season).where(Season.title_id == tid))).scalars())
                aired = [s.number for s in seasons if s.number >= 1 and s.air_date and s.air_date <= today_s]
                if not aired:
                    continue
                cur = max(aired)
                todo: list[Episode] = []
                for n in (cur, cur + 1):
                    if n != cur and not any(s.number == n for s in seasons):
                        continue
                    for ep in await catalog.ensure_season_episodes(db, title, n):
                        if ep.air_date and ep.air_date <= today_s and not await _has_ok_version(db, ep):
                            todo.append(ep)
                await db.commit()
                items = [ItemId("episode", title.tmdb_id, e.season, e.number) for e in todo][:FOLLOW_MAX_PER_SHOW]
            for item in items:
                async with sessionmaker()() as db:
                    if await _has_active_job(db, str(item)):
                        continue
                res = await service._search_and_add(item, dev.TV_BEST_PROFILE, "local", None, set())
                if res.version_id:
                    stats["added"] += 1
                    continue
                async with sessionmaker()() as db:
                    job = Job(
                        id=str(uuid.uuid4()),
                        item_id=str(item),
                        kind="follow",
                        status="queued",
                        device=dev.TV_BEST_PROFILE.model_dump(by_alias=False),
                        purpose="local",
                    )
                    db.add(job)
                    await db.commit()
                    service.spawn(service.run_request(job.id, item))
                    stats["requested"] += 1
        except Exception:  # noqa: BLE001 — one bad show must not stop the loop
            log.exception("follow refresh failed for title %s", tid)
    log.info("follows: %s", stats)
    return stats


# ── reconcile ─────────────────────────────────────────────────────────────────
async def reconcile_once() -> dict:
    """One list_torrents() call: refresh torbox_id/state by infohash, mark vanished torrents missing."""
    from app.acquisition.acquire import files_json
    from app.clients.torbox import get_torbox

    live = await get_torbox().list_torrents()
    set_account_index(live)
    by_hash = {t.hash: t for t in live if t.hash}
    stats = {"seen": 0, "updated": 0, "missing": 0}
    async with sessionmaker()() as db:
        for row in (await db.execute(select(Torrent))).scalars():
            stats["seen"] += 1
            t = by_hash.get(row.infohash)
            row.last_checked_at = utcnow()
            if t is None:
                if row.state != "missing":
                    row.state = "missing"
                    stats["missing"] += 1
                continue
            if row.torbox_id != t.id or row.state != t.download_state:
                stats["updated"] += 1
            row.torbox_id, row.state = t.id, t.download_state
            if t.files and not row.files:
                row.files = files_json(t)
        await db.commit()
    log.info("reconcile: %s", stats)
    return stats


async def resume_requests() -> int:
    """Restart polling for request/follow jobs that were downloading when the server stopped."""
    from app.acquisition import service
    from app.ids import parse_item_id

    n = 0
    async with sessionmaker()() as db:
        jobs = list(
            (await db.execute(select(Job).where(Job.kind.in_(("request", "follow")), Job.status.in_(ACTIVE)))).scalars()
        )
        for job in jobs:
            item = parse_item_id(job.item_id)
            if job.status == "downloading" and job.torrent_id:
                t = await db.get(Torrent, job.torrent_id)
                service.spawn(service.wait_and_store(job.id, item, job.torrent_id, (t.name if t else "") or "", None))
            else:
                service.spawn(service.run_request(job.id, item))
            n += 1
    return n


# ── loop runner ───────────────────────────────────────────────────────────────
async def _every(name: str, seconds: float, fn, initial_delay: float = 0) -> None:
    await asyncio.sleep(initial_delay)
    while True:
        try:
            await fn()
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            log.exception("%s loop iteration failed", name)
        await asyncio.sleep(seconds)


async def start():
    if not get_settings().ftbtv_loops:
        return None
    from app.acquisition import availability
    from app.acquisition.probe import probe_pending

    await resume_requests()
    tasks = [
        asyncio.create_task(_every("reconcile", RECONCILE_INTERVAL, reconcile_once, 30)),
        asyncio.create_task(_every("probe", PROBE_INTERVAL, probe_pending, 60)),
        asyncio.create_task(_every("follows", FOLLOW_INTERVAL, follows_once, 120)),
        asyncio.create_task(availability.run()),
    ]
    log.info("acquisition loops started")

    async def stop() -> None:
        for t in tasks:
            t.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)

    return stop
