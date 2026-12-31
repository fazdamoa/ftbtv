"""TorBox add + DB upserts (Torrent, Version). Every add goes through `app.clients.torbox`."""

import asyncio
import contextlib
import logging
import math
import time

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition.files import FileRef, episode_map, match_file, pick_movie_file
from app.acquisition.parsing import off_loop, parse_release
from app.acquisition.providers import TitleMeta
from app.clients.torbox import TorboxTorrent, get_torbox
from app.models import Episode, Title, Torrent, Version, utcnow

log = logging.getLogger("ftbtv.acquisition")

ACCOUNT_INDEX_TTL = 3600.0


class AcquireError(Exception):
    pass


# ── account index (hash → torbox id) so hashes already there are reused without an add ──
# "at": time.monotonic() of the last load. That clock may start at 0 when the machine does, so "never" isn't 0.
_account: dict = {"at": -math.inf, "by_hash": {}, "task": None}


def set_account_index(torrents: list[TorboxTorrent]) -> None:
    _account["by_hash"] = {t.hash: t.id for t in torrents if t.hash}
    _account["at"] = time.monotonic()


def reset_account_index() -> None:
    _account.update(at=-math.inf, by_hash={}, task=None)


async def _refresh_account() -> None:
    try:
        set_account_index(await get_torbox().list_torrents())
    except Exception as e:  # noqa: BLE001
        log.warning("account index refresh failed: %s", type(e).__name__)


async def account_lookup(infohash: str, wait: float = 6.0) -> int | None:
    """TorBox id of a hash already in the account, from an index refreshed at most hourly."""
    fresh = time.monotonic() - _account["at"] < ACCOUNT_INDEX_TTL
    if not fresh:
        task = _account.get("task")
        if task is None or task.done():
            task = asyncio.create_task(_refresh_account())
            _account["task"] = task
        if _account["at"] == -math.inf:  # never loaded: worth a short wait
            with contextlib.suppress(TimeoutError):
                await asyncio.wait_for(asyncio.shield(task), wait)
    return _account["by_hash"].get(infohash)


# ── torrents ──────────────────────────────────────────────────────────────────
def files_json(t: TorboxTorrent) -> list[dict]:
    return [
        {"id": f.id, "name": f.name, "short_name": f.short_name, "size": f.size, "mimetype": f.mimetype}
        for f in t.files
    ]


def refs_of(t: TorboxTorrent | Torrent) -> list[FileRef]:
    if isinstance(t, TorboxTorrent):
        return [FileRef(f.name, f.short_name, f.size, f.id) for f in t.files]
    return [
        FileRef(f.get("name") or "", f.get("short_name") or "", int(f.get("size") or 0), f.get("id"))
        for f in (t.files or [])
    ]


async def _get_with_files(torbox_id: int, tries: int = 4) -> TorboxTorrent | None:
    tb = get_torbox()
    t = None
    for i in range(tries):
        t = await tb.get_torrent(torbox_id)
        if t is None or t.files:
            return t
        await asyncio.sleep(0.5 * (i + 1))
    return t


async def get_torrent_row(db: AsyncSession, infohash: str) -> Torrent | None:
    return (await db.execute(select(Torrent).where(Torrent.infohash == infohash))).scalar_one_or_none()


def _update_row(row: Torrent, t: TorboxTorrent) -> None:
    row.torbox_id = t.id
    row.name = row.name or t.name
    row.size = t.size or row.size
    if t.files:
        row.files = files_json(t)
    row.state = t.download_state or row.state
    row.last_checked_at = utcnow()


async def ensure_in_account(
    db: AsyncSession, infohash: str, name: str, *, allow_add: bool = True, timings: dict | None = None
) -> tuple[Torrent, TorboxTorrent]:
    """Torrent row + live TorBox torrent for a hash. Reuses our row's torbox id, then the account index
    (added some other way), and only then adds (cached ⇒ instant). Flushes."""
    t0 = time.monotonic()
    row = await get_torrent_row(db, infohash)
    live: TorboxTorrent | None = None
    if row and row.torbox_id:
        live = await _get_with_files(row.torbox_id, tries=1)
        if live and live.hash and live.hash != infohash:
            live = None
    if live is None:
        tid = await account_lookup(infohash)
        if tid is not None:
            live = await _get_with_files(tid, tries=1)
            if live and live.hash and live.hash != infohash:
                live = None
    added = False
    if live is None:
        if not allow_add:
            raise AcquireError("not in account")
        tid = await get_torbox().add_magnet(infohash)
        added = True
        live = await _get_with_files(tid)
        if live is None:
            raise AcquireError("torrent vanished right after add")
        _account["by_hash"][infohash] = tid
    if row is None:
        row = Torrent(infohash=infohash, name=name, added_by="ftbtv")
        db.add(row)
    _update_row(row, live)
    await db.flush()
    if timings is not None:
        timings["add_s" if added else "reuse_s"] = round(time.monotonic() - t0, 3)
    return row, live


# ── versions ──────────────────────────────────────────────────────────────────
async def upsert_version(
    db: AsyncSession,
    title: Title,
    episode: Episode | None,
    torrent: Torrent,
    f: FileRef,
    release_name: str,
    rank: int | None = None,
) -> Version:
    assert f.id is not None
    q = select(Version).where(
        Version.title_id == title.id,
        Version.torrent_id == torrent.id,
        Version.file_id == f.id,
        Version.episode_id == episode.id if episode else Version.episode_id.is_(None),
    )
    v = (await db.execute(q)).scalar_one_or_none()
    a, r = parse_release(release_name, f.short_name)
    if v is None:
        v = Version(
            title_id=title.id,
            episode_id=episode.id if episode else None,
            torrent_id=torrent.id,
            file_id=f.id,
            source="ftbtv",
            probe_status="pending",
        )
        db.add(v)
    v.file_name = f.short_name
    v.size = f.size
    v.release_name = release_name
    if v.probe_status != "ok":  # probe results win over names
        v.resolution, v.video_codec, v.hdr = a.resolution, a.video_codec, a.hdr
        v.dv_profile, v.audio, v.container = a.dv_profile, a.audio, a.container
    v.rank = rank if rank is not None else r
    v.status, v.status_reason = "ok", None
    await db.flush()
    return v


async def versions_from_torrent(
    db: AsyncSession,
    title: Title,
    meta: TitleMeta,
    torrent: Torrent,
    live: TorboxTorrent,
    release_name: str,
    rank: int | None,
    wanted: FileRef | None = None,
) -> Version | None:
    """Create Versions for a live torrent: the movie file, or every parseable episode in a pack
    (one Version per episode for multi-episode files). Returns the Version for the requested item."""
    from app.catalog import service as catalog

    refs = refs_of(live)
    if meta.kind == "movie":
        f = (match_file(refs, wanted) if wanted else None) or pick_movie_file(refs)
        if f is None:
            return None
        v = await upsert_version(db, title, None, torrent, f, release_name, rank)
        await catalog.mark_in_library(db, title)
        return v
    a, _ = parse_release(release_name)
    default_season = a.seasons[0] if len(a.seasons) == 1 else None
    emap = await off_loop(episode_map, refs, default_season)
    if wanted and (meta.season, meta.episode) not in emap and (m := match_file(refs, wanted)):
        emap[(meta.season, meta.episode)] = m
    target: Version | None = None
    by_season: dict[int, dict[int, Episode]] = {}
    for (season, number), f in sorted(emap.items()):
        if season not in by_season:
            try:
                eps = await catalog.ensure_season_episodes(db, title, season)
            except Exception as e:  # noqa: BLE001 — unknown season on TMDB: skip it
                log.info("season %s of %s not on TMDB: %s", season, title.tmdb_id, type(e).__name__)
                eps = []
            by_season[season] = {e.number: e for e in eps}
        ep = by_season[season].get(number)
        if ep is None:
            continue
        v = await upsert_version(db, title, ep, torrent, f, release_name, rank)
        if season == meta.season and number == meta.episode:
            target = v
    if target is not None:
        await catalog.mark_in_library(db, title)
    return target
