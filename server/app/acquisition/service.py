"""Finding, choosing and adding releases: the interface the playback routes use."""

import asyncio
import logging
import re
import time
import uuid
from dataclasses import dataclass, field
from datetime import date

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition import device as dev
from app.acquisition import search as srch
from app.acquisition.acquire import (
    AcquireError,
    ensure_in_account,
    files_json,
    get_torrent_row,
    refs_of,
    versions_from_torrent,
)
from app.acquisition.files import FileRef, match_file
from app.acquisition.parsing import Attrs, junk_reason, parse_release
from app.acquisition.providers import TitleMeta
from app.catalog import tmdb_map
from app.clients.torbox import TorboxError, get_torbox
from app.db import sessionmaker
from app.deps import ProblemError
from app.ids import ItemId
from app.models import Episode, Job, Title, Torrent, Version, utcnow
from app.schemas import DeviceProfile, SourceInfo

log = logging.getLogger("ftbtv.acquisition")

REQUEST_POLL_SECONDS = 30.0
UPGRADE_BUDGET_SECONDS = 8.0  # how long play waits for a better release than the library's before using it
REQUEST_MAX_SECONDS = 3 * 24 * 3600
SOURCES_MAX = 60
FINISHED_STATES = {"completed", "cached", "uploading", "seeding", "finished"}

_background: set[asyncio.Task] = set()
_item_locks: dict[str, asyncio.Lock] = {}


def spawn(coro) -> asyncio.Task:
    """Fire-and-forget task that is kept referenced until done."""
    t = asyncio.create_task(coro)
    _background.add(t)
    t.add_done_callback(_background.discard)
    return t


@dataclass(slots=True)
class Ready:
    version: Version
    source: SourceInfo


@dataclass(slots=True)
class Pending:
    job: Job


@dataclass(slots=True)
class NoSource:
    detail: str
    candidates: list[SourceInfo] = field(default_factory=list)  # uncached-but-playable, for "Request"


# ── helpers ───────────────────────────────────────────────────────────────────
async def _ensure_item(db: AsyncSession, item: ItemId) -> tuple[Title, Episode | None]:
    from app.catalog import service as catalog

    if item.kind not in ("movie", "episode"):
        raise ProblemError(400, "validation", "Movie or episode id required", f"{item} is a {item.kind}")
    title = await catalog.ensure_title(db, item)
    episode = await catalog.ensure_episode(db, item) if item.kind == "episode" else None
    return title, episode


def title_meta(title: Title, episode: Episode | None) -> TitleMeta:
    runtime = (episode.runtime_min if episode else None) or title.runtime_min or (None if episode is None else 45)
    return TitleMeta(
        kind=title.kind,
        tmdb_id=title.tmdb_id,
        imdb_id=title.imdb_id,
        title=title.title,
        original_title=title.original_title,
        year=title.year,
        original_language=title.original_language,
        runtime_min=runtime,
        season=episode.season if episode else None,
        episode=episode.number if episode else None,
    )


async def item_meta(db: AsyncSession, title: Title, episode: Episode | None) -> TitleMeta:
    """title_meta plus, for an episode, how far the show has aired (for rejecting impossible packs)."""
    meta = title_meta(title, episode)
    if episode is not None:
        today = tmdb_map.today()
        last = await db.scalar(
            select(func.max(Episode.number)).where(
                Episode.title_id == title.id,
                Episode.season == episode.season,
                Episode.air_date.is_not(None),
                Episode.air_date <= today,
            )
        )
        meta.aired_episodes = max(last or 0, episode.number)
        stored = ((title.extra or {}).get("lastEpisode") or {}).get("season") or 0
        meta.aired_seasons = max(int(stored), episode.season)
    return meta


def not_aired(episode: Episode | None) -> str | None:
    """Why an episode can't be played yet (it airs in the future), else None. Unknown air dates are allowed."""
    if episode is None or not episode.air_date or episode.air_date <= tmdb_map.today():
        return None
    try:
        when = date.fromisoformat(episode.air_date).strftime("%a %-d %b %Y")
    except ValueError:
        when = episode.air_date
    return f"This episode hasn't aired yet. It airs on {when}."


def version_attrs(v: Version) -> Attrs:
    a, _ = parse_release(v.release_name or v.file_name, v.file_name)
    a.resolution = v.resolution or a.resolution
    a.video_codec = v.video_codec or a.video_codec
    a.hdr = list(v.hdr) if v.hdr is not None else a.hdr
    a.dv_profile = v.dv_profile if v.dv_profile is not None else a.dv_profile
    a.audio = list(v.audio) if v.audio is not None else a.audio
    a.container = v.container or a.container
    return a


def version_source(v: Version, device: DeviceProfile, purpose: str) -> tuple[SourceInfo, dev.Orderable]:
    a = version_attrs(v)
    playable, reason = dev.playability(a, device, purpose, v.size)
    rank = v.rank if v.rank is not None else parse_release(v.release_name or v.file_name)[1]
    info = SourceInfo(
        source_id=f"v{v.id}",
        label=dev.label(a),
        release_name=v.release_name or v.file_name,
        size_bytes=v.size,
        resolution=a.resolution if a.resolution in dev.RES_HEIGHT else "unknown",
        video_codec=a.video_codec,
        hdr=list(a.hdr),
        audio=list(a.audio),
        container=a.container,
        cached=True,
        in_library=True,
        playable=playable,
        reason=reason,
        rank=rank,
    )
    return info, dev.Orderable(a, rank, v.size, True, True, playable)


async def _library(db: AsyncSession, title: Title, episode: Episode | None) -> list[Version]:
    """OK versions of the item, minus junk (fakes, hard-coded subs, unlabelled zero-rank; see junk_reason)."""
    q = select(Version).where(Version.title_id == title.id, Version.status == "ok")
    q = q.where(Version.episode_id == episode.id) if episode else q.where(Version.episode_id.is_(None))
    runtime = title_meta(title, episode).runtime_min
    out = []
    for v in (await db.execute(q)).scalars():
        name = v.release_name or v.file_name
        a, rank = parse_release(name, v.file_name)
        rank = v.rank if v.rank is not None else rank
        if why := junk_reason(a, rank, name, title.original_language, v.size, runtime, library=True):
            log.info("hiding library version %s (%s): %s", v.id, name[:80], why)
            continue
        out.append(v)
    return out


async def _best_library(
    db: AsyncSession, title: Title, episode: Episode | None, device, purpose, runtime, exclude: set[str]
) -> tuple[Version, SourceInfo, dev.Orderable] | None:
    rows = await _library(db, title, episode)
    if rows and any(x.startswith("h") for x in exclude):
        ids = {v.torrent_id for v in rows}
        hashes = dict((await db.execute(select(Torrent.id, Torrent.infohash).where(Torrent.id.in_(ids)))).all())
        rows = [v for v in rows if f"h{hashes.get(v.torrent_id)}" not in exclude]
    rows = [v for v in rows if f"v{v.id}" not in exclude]
    scored = [(v, *version_source(v, device, purpose)) for v in rows]
    scored = [s for s in scored if s[1].playable]
    if not scored:
        return None
    return max(scored, key=lambda s: dev.sort_key(s[2], device, purpose, runtime))


def _version_id(source_id: str | None) -> int | None:
    """v123 → 123: a library version (search results are h<infohash>)."""
    m = re.fullmatch(r"v([0-9]{1,12})", source_id or "")
    return int(m[1]) if m else None


async def _excluded_hashes(db: AsyncSession, exclude: set[str]) -> set[str]:
    ids = [i for s in exclude if (i := _version_id(s)) is not None]
    out = {f"h{s[1:]}" for s in exclude if s.startswith("h")}
    if ids:
        q = select(Torrent.infohash).join(Version, Version.torrent_id == Torrent.id).where(Version.id.in_(ids))
        out |= {f"h{h}" for h in (await db.execute(q)).scalars()}
    return out


def _job_out_fields(job: Job, status: str, message: str | None = None, version_id: int | None = None) -> None:
    job.status = status
    job.message = message
    if version_id is not None:
        job.version_id = version_id
    job.updated_at = utcnow()


# ── search + add (runs as a task so play can return Pending) ─────────────────
@dataclass(slots=True)
class _Outcome:
    version_id: int | None = None
    source: SourceInfo | None = None
    detail: str = ""
    candidates: list[SourceInfo] = field(default_factory=list)
    timings: dict = field(default_factory=dict)


async def _search_and_add(
    item: ItemId,
    device: DeviceProfile,
    purpose: str,
    source_id: str | None,
    exclude: set[str],
) -> _Outcome:
    """Own DB session. Library re-check under a per-item lock (so concurrent plays don't double-add),
    then search → cached → add → Versions. If the library has a playable version below the display's
    resolution, only a strictly better cached release is added; otherwise the library version is returned."""
    out = _Outcome()
    t_all = time.monotonic()
    lock = _item_locks.setdefault(str(item), asyncio.Lock())
    async with lock, sessionmaker()() as db:
        title, episode = await _ensure_item(db, item)
        meta = await item_meta(db, title, episode)
        await db.commit()
        lib = None
        if not source_id:
            lib = await _best_library(db, title, episode, device, purpose, meta.runtime_min, exclude)
            if lib and lib[2].rank > 0 and not dev.wants_upgrade(lib[2].attrs, device, purpose):
                out.version_id, out.source = lib[0].id, lib[1]
                return out

        def library_fallback(detail: str) -> _Outcome:
            if lib:
                out.version_id, out.source = lib[0].id, lib[1]
            out.detail = detail
            return out

        if not meta.imdb_id:
            return library_fallback("No IMDb id for this title, so it can't be searched.")
        t0 = time.monotonic()
        cands = await srch.search(item, meta)
        out.timings["search_s"] = round(time.monotonic() - t0, 3)
        out.timings["candidates"] = len(cands)
        if source_id:
            chosen = next((c for c in cands if c.source_id == source_id), None)
            if chosen is None:
                out.detail = "That source is no longer available."
                return out
            if not chosen.checked:
                await srch.check_cached([chosen], meta)  # TorboxError: the caller reports it
            if not (chosen.cached and chosen.file):
                out.detail = "That source isn't cached on TorBox; request it instead."
                out.candidates = [chosen.source_info()]
                return out
        else:
            try:
                chosen = await srch.pick_cached(cands, meta, device, purpose, exclude, timings=out.timings)
            except TorboxError as e:
                if not lib:
                    raise
                log.warning("cache check failed: %s", e.code)
                return library_fallback(f"TorBox cache check failed: {e.code}")
        if lib and (
            chosen is None
            or dev.RES_TIER.get(chosen.attrs.resolution, 1) <= dev.RES_TIER.get(lib[2].attrs.resolution, 1)
            or dev.sort_key(chosen.orderable(), device, purpose, meta.runtime_min)
            <= dev.sort_key(lib[2], device, purpose, meta.runtime_min)
        ):
            return library_fallback("no higher-resolution cached release than the library's")
        if chosen is None:
            srch.evaluate(cands, device, purpose)
            order = srch.ordered(cands, device, purpose, meta.runtime_min)
            playable = [c for c in order if c.playable and c.source_id not in exclude]
            out.candidates = [c.source_info() for c in playable[:10]]
            out.detail = (
                f"No cached release this device can play ({len(cands)} found, {len(playable)} playable)."
                if cands
                else "No releases found."
            )
            return out
        log.info(
            "chose %s for %s: %s [%s] rank=%s size=%s",
            chosen.source_id[:13],
            item,
            chosen.raw.raw_title,
            dev.label(chosen.attrs),
            chosen.rank,
            chosen.size,
        )
        t0 = time.monotonic()
        try:
            row, live = await ensure_in_account(db, chosen.raw.infohash, chosen.raw.raw_title, timings=out.timings)
            v = await versions_from_torrent(db, title, meta, row, live, chosen.raw.raw_title, chosen.rank, chosen.file)
        except (TorboxError, AcquireError) as e:
            await db.rollback()
            return library_fallback(f"TorBox add failed: {getattr(e, 'code', str(e))}")
        if v is None:
            await db.rollback()
            return library_fallback("Added torrent doesn't contain the expected file.")
        await db.commit()
        out.timings["store_s"] = round(time.monotonic() - t0, 3)
        out.version_id = v.id
        out.source, _ = version_source(v, device, purpose)
        out.source.label = dev.label(version_attrs(v))
    out.timings["total_s"] = round(time.monotonic() - t_all, 3)
    log.info("acquire %s timings %s", item, out.timings)
    return out


async def _finish_job(task: asyncio.Task, job_id: str) -> None:
    try:
        res: _Outcome = await task
        status, msg, vid = ("ready", None, res.version_id) if res.version_id else ("failed", res.detail, None)
    except TorboxError as e:
        log.warning("play job failed: %s", e.code)
        status, msg, vid = "failed", "TorBox unavailable. Try again shortly.", None
    except Exception as e:  # noqa: BLE001
        log.exception("play job failed")
        status, msg, vid = "failed", f"error: {type(e).__name__}", None
    async with sessionmaker()() as db:
        job = await db.get(Job, job_id)
        if job:
            _job_out_fields(job, status, msg, vid)
            await db.commit()


async def resolve_for_play(
    db: AsyncSession,
    user_id: int,
    item: ItemId,
    device: DeviceProfile,
    purpose: str,
    source_id: str | None = None,
    exclude_source_ids: list[str] | None = None,
    budget_seconds: float = 15.0,
) -> Ready | Pending | NoSource:
    """Pick (or acquire) the best direct-playable version of a movie/episode for this device.
    Order: library versions playable on device → fresh search (cached only) → add to TorBox → Ready.
    If the search/add exceeds `budget_seconds`, continue in the background and return Pending(job).
    `source_id` forces a specific source (from list_sources). Commits."""
    title, episode = await _ensure_item(db, item)
    if why := not_aired(episode):
        await db.commit()
        return NoSource(why)
    meta = await item_meta(db, title, episode)
    await db.commit()
    exclude = set(exclude_source_ids or [])
    exclude |= await _excluded_hashes(db, exclude)

    if (vid := _version_id(source_id)) is not None:
        v = await db.get(Version, vid)
        if v is None or v.title_id != title.id or v.episode_id != (episode.id if episode else None):
            return NoSource("Unknown source for this item.")
        if v.status != "ok":
            return NoSource("That version is no longer available.")
        info, _ = version_source(v, device, purpose)
        return Ready(v, info)
    lib = None
    if not source_id:
        lib = await _best_library(db, title, episode, device, purpose, meta.runtime_min, exclude)
        if lib and lib[2].rank > 0 and not dev.wants_upgrade(lib[2].attrs, device, purpose):
            return Ready(lib[0], lib[1])

    task = spawn(_search_and_add(item, device, purpose, source_id, exclude))
    try:
        wait = min(budget_seconds, UPGRADE_BUDGET_SECONDS) if lib else budget_seconds
        res = await asyncio.wait_for(asyncio.shield(task), wait)
    except TimeoutError:
        if lib:  # slow upgrade search: play what we have; the task may still add the better one for next time
            return Ready(lib[0], lib[1])
        job = Job(
            id=str(uuid.uuid4()),
            user_id=user_id,
            item_id=str(item),
            kind="play",
            status="searching",
            message="Finding a release…",
            device=device.model_dump(by_alias=False),
            purpose=purpose,
        )
        db.add(job)
        await db.commit()
        spawn(_finish_job(task, job.id))
        return Pending(job)
    except TorboxError as e:
        log.warning("cache check failed: %s", e.code)
        raise ProblemError(502, "upstream_error", "TorBox unavailable", "Try again shortly.") from None
    if res.version_id is None:
        return NoSource(res.detail or "No source.", res.candidates)
    await db.commit()  # end any read snapshot so the task's writes are visible
    v = await db.get(Version, res.version_id)
    assert v is not None
    return Ready(v, res.source or version_source(v, device, purpose)[0])


async def list_sources(db: AsyncSession, item: ItemId, device: DeviceProfile, purpose: str) -> list[SourceInfo]:
    """Library versions + fresh search results, ranked for the device, playable first. None for unaired episodes."""
    title, episode = await _ensure_item(db, item)
    if not_aired(episode):
        await db.commit()
        return []
    meta = await item_meta(db, title, episode)
    await db.commit()
    rows: list[tuple[SourceInfo, dev.Orderable]] = []
    lib_hashes: set[str] = set()
    for v in await _library(db, title, episode):
        rows.append(version_source(v, device, purpose))
        t = await db.get(Torrent, v.torrent_id)
        if t:
            lib_hashes.add(t.infohash)
    if meta.imdb_id:
        cands = [c for c in await srch.search(item, meta) if c.raw.infohash not in lib_hashes]
        srch.evaluate(cands, device, purpose)
        order = srch.ordered(cands, device, purpose, meta.runtime_min)
        top = order[: 2 * srch.CACHE_CHECK_BATCH]
        try:
            for i in range(0, len(top), srch.CACHE_CHECK_BATCH):
                await srch.check_cached(top[i : i + srch.CACHE_CHECK_BATCH], meta)
        except TorboxError as e:
            log.warning("cache check failed: %s", e.code)
        srch.evaluate(cands, device, purpose)
        for c in top:
            if c.dead:
                continue
            rows.append((c.source_info(), c.orderable()))
    rows.sort(key=lambda r: dev.sort_key(r[1], device, purpose, meta.runtime_min), reverse=True)
    lib = [r for r in rows if r[0].in_library]
    others = [r for r in rows if not r[0].in_library][: max(0, SOURCES_MAX - len(lib))]
    keep = {id(r) for r in lib + others}
    return [r[0] for r in rows if id(r) in keep]


# ── requests (uncached allowed) ───────────────────────────────────────────────
async def _set_job(job_id: str, **kw) -> None:
    async with sessionmaker()() as db:
        job = await db.get(Job, job_id)
        if job is None:
            return
        for k, v in kw.items():
            setattr(job, k, v)
        job.updated_at = utcnow()
        await db.commit()


def _finished(t) -> bool:
    state = (t.download_state or "").lower()
    return t.cached or t.progress >= 1.0 or state in FINISHED_STATES or state.startswith("uploading")


async def wait_and_store(job_id: str, item: ItemId, torrent_id: int, release_name: str, rank: int | None) -> None:
    """Poll a downloading torrent into the Job until finished, then create Versions."""
    started = time.monotonic()
    while True:
        async with sessionmaker()() as db:
            row = await db.get(Torrent, torrent_id)
            if row is None or row.torbox_id is None:
                await _set_job(job_id, status="failed", message="Torrent disappeared")
                return
            try:
                t = await get_torbox().get_torrent(row.torbox_id)
            except TorboxError as e:
                log.warning("request poll failed: %s", e.code)
                t = None
            if t is not None and t.hash == row.infohash:
                row.state, row.last_checked_at = t.download_state, utcnow()
                await db.commit()
                if _finished(t):
                    live = t if t.files else await get_torbox().get_torrent(t.id)
                    title, episode = await _ensure_item(db, item)
                    meta = await item_meta(db, title, episode)
                    row.files = files_json(live)
                    v = await versions_from_torrent(db, title, meta, row, live, release_name, rank)
                    await db.commit()
                    if v is None:
                        await _set_job(job_id, status="failed", message="Download finished but the file wasn't found")
                    else:
                        await _set_job(job_id, status="ready", progress=1.0, version_id=v.id, message=None)
                    return
                await _set_job(
                    job_id,
                    status="downloading",
                    progress=min(max(t.progress, 0.0), 0.999),
                    message=t.download_state or None,
                )
            elif t is None:
                await _set_job(job_id, status="failed", message="Torrent was removed from TorBox")
                return
        if time.monotonic() - started > REQUEST_MAX_SECONDS:
            await _set_job(job_id, status="failed", message="Timed out waiting for the download")
            return
        await asyncio.sleep(REQUEST_POLL_SECONDS)


async def run_request(job_id: str, item: ItemId, device: DeviceProfile | None = None) -> None:
    """Background body of a request/follow job."""
    device = device or dev.TV_BEST_PROFILE
    try:
        await _set_job(job_id, status="searching", message="Searching…")
        res = await _search_and_add(item, device, "local", None, set())
        if res.version_id:
            await _set_job(job_id, status="ready", progress=1.0, version_id=res.version_id, message=None)
            return
        async with sessionmaker()() as db:
            title, episode = await _ensure_item(db, item)
            meta = await item_meta(db, title, episode)
            await db.commit()
            cands = srch.cached_candidates(item) or []
            srch.evaluate(cands, device, "local")
            order = [
                c
                for c in srch.ordered(cands, device, "local", meta.runtime_min)
                if c.playable and not c.dead and (c.raw.seeders is None or c.raw.seeders > 0)
            ]
            if not order:
                await _set_job(job_id, status="failed", message=res.detail or "No playable release found")
                return
            # Prefer well-seeded releases among the top few for the device.
            pool = order[:8]
            best = max(pool, key=lambda c: (min(c.raw.seeders or 0, 20) >= 5, -pool.index(c)))
            row, live = await ensure_in_account(db, best.raw.infohash, best.raw.raw_title)
            await db.commit()
            job = await db.get(Job, job_id)
            if job:
                job.torrent_id = row.id
                await db.commit()
            torrent_id, name, rank = row.id, best.raw.raw_title, best.rank
        await _set_job(job_id, status="downloading", progress=0.0, message=f"Downloading {name}")
        await wait_and_store(job_id, item, torrent_id, name, rank)
    except Exception as e:  # noqa: BLE001
        log.exception("request job %s failed", job_id)
        await _set_job(job_id, status="failed", message=f"error: {type(e).__name__}")


async def create_request(db: AsyncSession, user_id: int, item: ItemId) -> Job:
    """Background download of the best playable release even if uncached (default device = 'tv best'). Commits."""
    _title, episode = await _ensure_item(db, item)
    if why := not_aired(episode):
        await db.commit()
        raise ProblemError(400, "validation", "Not aired yet", why)
    # One download per item: reuse an active request/follow job for the same item (any user's).
    active = (
        await db.execute(
            select(Job)
            .where(Job.item_id == str(item), Job.kind.in_(("request", "follow")))
            .where(Job.status.in_(("queued", "searching", "downloading")))
            .order_by(Job.created_at.desc())
            .limit(1)
        )
    ).scalar_one_or_none()
    if active is not None:
        return active
    job = Job(
        id=str(uuid.uuid4()),
        user_id=user_id,
        item_id=str(item),
        kind="request",
        status="queued",
        device=dev.TV_BEST_PROFILE.model_dump(by_alias=False),
        purpose="local",
    )
    db.add(job)
    await db.commit()
    spawn(run_request(job.id, item))
    return job


# ── self-heal ─────────────────────────────────────────────────────────────────
async def _mark_missing(db: AsyncSession, torrent: Torrent, reason: str) -> None:
    torrent.state = "missing"
    torrent.last_checked_at = utcnow()
    for v in (await db.execute(select(Version).where(Version.torrent_id == torrent.id))).scalars():
        v.status, v.status_reason = "missing", reason


async def ensure_torrent_live(db: AsyncSession, torrent: Torrent) -> int | None:
    """Make sure the torrent exists in the TorBox account and return its current torbox_id.
    If gone (deleted or expired): re-add by infohash when cached, update torbox_id + file ids, return it.
    Returns None if it can't be healed (then mark its versions status='missing'). Commits."""
    tb = get_torbox()
    if torrent.torbox_id:
        t = await tb.get_torrent(torrent.torbox_id)
        if t is not None and (not t.hash or t.hash == torrent.infohash):
            if t.files and not torrent.files:
                torrent.files = files_json(t)
            torrent.state, torrent.last_checked_at = t.download_state or torrent.state, utcnow()
            await db.commit()
            return t.id
    cached = await tb.check_cached([torrent.infohash])
    if torrent.infohash not in cached:
        await _mark_missing(db, torrent, "torrent gone from TorBox and not cached")
        await db.commit()
        return None
    try:
        row, live = await ensure_in_account(db, torrent.infohash, torrent.name or torrent.infohash)
    except (TorboxError, AcquireError) as e:
        log.warning("re-add of %s failed: %s", torrent.infohash[:12], getattr(e, "code", e))
        await db.rollback()
        return None
    # re-map file ids by name
    refs = refs_of(live)
    for v in (await db.execute(select(Version).where(Version.torrent_id == row.id))).scalars():
        m = match_file(refs, FileRef(v.file_name, v.file_name, v.size or 0))
        if m and m.id is not None:
            v.file_id = m.id
            if v.status == "missing":
                v.status, v.status_reason = "ok", None
    await db.commit()
    return live.id


async def file_id_for(db: AsyncSession, version: Version) -> int:
    """Current TorBox file id for a version (file ids can change after a re-add; match by name)."""
    torrent = await db.get(Torrent, version.torrent_id)
    if torrent is None or not torrent.files:
        return version.file_id
    refs = refs_of(torrent)
    for f in refs:
        if f.id == version.file_id and (f.short_name == version.file_name or f.name.endswith("/" + version.file_name)):
            return version.file_id
    m = match_file(refs, FileRef(version.file_name, version.file_name, version.size or 0))
    if m is None or m.id is None:
        return version.file_id
    if m.id != version.file_id:
        version.file_id = m.id
        await db.commit()
    return m.id


__all__ = [
    "Ready",
    "Pending",
    "NoSource",
    "resolve_for_play",
    "list_sources",
    "create_request",
    "ensure_torrent_live",
    "file_id_for",
    "get_torrent_row",
]
