"""Titles, episodes and cards: the catalog interface the other modules use.

All functions take an AsyncSession and do NOT commit unless stated; the caller owns the transaction.

Implementation notes (for callers):
- TMDB detail/season bodies are fetched with the shared client's DB cache *disabled* (our `titles`/`episodes`
  tables are the cache) and de-duplicated in memory for a few minutes. This matters: a TMDB cache write opens its
  own DB session, which would block on the caller's session if the caller already holds SQLite's write lock.
- Network fetches happen before writes wherever possible, so the write lock is held briefly.
- Upserts use SQLite `INSERT … ON CONFLICT`, so concurrent requests touching the same title don't collide.
"""

import asyncio
import json
import logging
import time
from collections.abc import Iterable
from datetime import datetime, timedelta

import httpx
from sqlalchemy import select
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.catalog import tmdb_map
from app.catalog.tmdb_map import aired
from app.clients.tmdb import TmdbError, get_tmdb, image_url, tmdb_problem
from app.config import get_settings
from app.deps import ProblemError
from app.ids import ItemId, episode_id, movie_id, parse_item_id, show_id
from app.models import Episode, Progress, Season, Title, Version, WatchlistEntry, utcnow
from app.schemas import Card, Images, ProgressOut

log = logging.getLogger("ftbtv.catalog")

TITLE_TTL = timedelta(days=7)
ONGOING_TTL = timedelta(hours=12)
MOVIE_APPEND = "credits,videos,images,external_ids,release_dates,recommendations"
TV_APPEND = "credits,videos,images,external_ids,content_ratings,recommendations"

# ── TMDB fetches (in-memory single-flight + short memo; DB tables are the real cache) ───────────────────────
_MEMO_TTL = 300.0
_MEMO_MAX = 512
_memo: dict[str, tuple[float, dict]] = {}
_inflight: dict[str, asyncio.Future] = {}
_memo_owner: object | None = None


def clear_memo() -> None:
    global _memo_owner
    _memo.clear()
    _inflight.clear()
    _memo_owner = None


async def _fetch(path: str, **params) -> dict:
    """GET a TMDB path. Raises ProblemError 404 (not on TMDB) or 502 (TMDB unavailable)."""
    global _memo_owner
    tm = get_tmdb()
    if _memo_owner is not tm:  # new client (tests reset it) → drop everything tied to the old one
        _memo.clear()
        _inflight.clear()
        _memo_owner = tm
    key = path + "?" + json.dumps(params, sort_keys=True)
    hit = _memo.get(key)
    if hit and time.monotonic() - hit[0] < _MEMO_TTL:
        return hit[1]
    fut = _inflight.get(key)
    if fut is None:
        fut = asyncio.ensure_future(tm.get(path, use_cache=False, **params))
        _inflight[key] = fut

        def _done(f: asyncio.Future, k: str = key) -> None:
            _inflight.pop(k, None)
            if not f.cancelled() and f.exception() is None:
                if len(_memo) >= _MEMO_MAX:
                    for old in sorted(_memo, key=lambda x: _memo[x][0])[: _MEMO_MAX // 4]:
                        _memo.pop(old, None)
                _memo[k] = (time.monotonic(), f.result())

        fut.add_done_callback(_done)
    try:
        return await asyncio.shield(fut)
    except TmdbError as e:
        if e.status == 404:
            raise ProblemError(404, "not_found", "Not found", "TMDB has no such title.") from None
        log.warning("TMDB error on %s: %s", path, e.status)
        raise tmdb_problem(e) from None
    except httpx.HTTPError as e:
        log.warning("TMDB request failed on %s: %s", path, type(e).__name__)
        raise tmdb_problem(e) from None


def _tkind(kind: str) -> str:
    return "movie" if kind == "movie" else "tv"


async def fetch_title_body(kind: str, tmdb_id: int) -> dict:
    append = MOVIE_APPEND if kind == "movie" else TV_APPEND
    return await _fetch(
        f"/{_tkind(kind)}/{tmdb_id}",
        append_to_response=append,
        include_image_language=tmdb_map.image_languages(get_settings().tmdb_language),
    )


async def fetch_season_body(show_tmdb: int, season: int) -> dict:
    return await _fetch(f"/tv/{show_tmdb}/season/{season}")


async def prefetch(coros: Iterable) -> None:
    """Run TMDB fetches concurrently to warm the memo (no DB session involved). Errors are ignored here;
    the later sequential ensure_* call re-raises them properly."""
    coros = list(coros)
    if coros:
        await asyncio.gather(*coros, return_exceptions=True)


# ── freshness ────────────────────────────────────────────────────────────────
def _ongoing(t: Title) -> bool:
    return t.kind == "show" and (t.status in tmdb_map.ONGOING_STATUSES or bool((t.extra or {}).get("inProduction")))


def title_fresh(t: Title) -> bool:
    if t.metadata_updated_at is None:
        return False
    cast = (t.extra or {}).get("cast") or []
    if cast and "id" not in cast[0]:  # stored before cast carried TMDB person ids → refetch once
        return False
    return utcnow() - t.metadata_updated_at < (ONGOING_TTL if _ongoing(t) else TITLE_TTL)


def season_fresh(show: Title, season: int) -> bool:
    fetched = ((show.extra or {}).get("seasonsFetched") or {}).get(str(season))
    if not fetched:
        return False
    last = ((show.extra or {}).get("lastEpisode") or {}).get("season") or 0
    ttl = ONGOING_TTL if _ongoing(show) and season >= last else TITLE_TTL
    return utcnow() - datetime.fromisoformat(fetched) < ttl


# ── DB helpers ───────────────────────────────────────────────────────────────
async def get_title(db: AsyncSession, kind: str, tmdb_id: int) -> Title | None:
    res = await db.execute(select(Title).where(Title.kind == kind, Title.tmdb_id == tmdb_id))
    return res.scalar_one_or_none()


async def _reload_title(db: AsyncSession, kind: str, tmdb_id: int) -> Title:
    stmt = select(Title).where(Title.kind == kind, Title.tmdb_id == tmdb_id).execution_options(populate_existing=True)
    return (await db.execute(stmt)).scalar_one()


async def get_seasons(db: AsyncSession, show: Title) -> list[Season]:
    """Season rows ordered 1..n with season 0 (specials) last."""
    rows = (await db.execute(select(Season).where(Season.title_id == show.id))).scalars().all()
    return sorted(rows, key=lambda s: (s.number == 0, s.number))


async def get_season_episodes(db: AsyncSession, show: Title, season: int) -> list[Episode]:
    stmt = (
        select(Episode)
        .where(Episode.title_id == show.id, Episode.season == season)
        .order_by(Episode.number)
        .execution_options(populate_existing=True)
    )
    return list((await db.execute(stmt)).scalars().all())


async def _upsert_title(db: AsyncSession, kind: str, tmdb_id: int, body: dict, existing: Title | None) -> Title:
    fields = tmdb_map.title_fields(kind, body, get_settings().tmdb_region)
    for keep in (
        "seasonsFetched",
        "episodeRatings",
        "ratings",
    ):  # ratings: MDBList (ratings.py)
        if existing is not None and existing.extra and existing.extra.get(keep):
            fields["extra"][keep] = existing.extra[keep]
    fields["metadata_updated_at"] = utcnow()
    stmt = sqlite_insert(Title).values(kind=kind, tmdb_id=tmdb_id, created_at=utcnow(), **fields)
    stmt = stmt.on_conflict_do_update(index_elements=["kind", "tmdb_id"], set_={k: stmt.excluded[k] for k in fields})
    await db.execute(stmt)
    title = await _reload_title(db, kind, tmdb_id)
    if kind == "show":
        rows = [{"title_id": title.id, **tmdb_map.season_fields(s)} for s in body.get("seasons") or []]
        if rows:
            ins = sqlite_insert(Season).values(rows)
            cols = ("name", "overview", "poster_path", "air_date", "episode_count")
            await db.execute(
                ins.on_conflict_do_update(
                    index_elements=["title_id", "number"], set_={c: ins.excluded[c] for c in cols}
                )
            )
    await db.flush()
    return title


async def _upsert_season(db: AsyncSession, show: Title, season: int, body: dict) -> list[Episode]:
    eps = [{"title_id": show.id, **tmdb_map.episode_fields(e)} for e in body.get("episodes") or []]
    srow = {"title_id": show.id, **tmdb_map.season_fields({**body, "season_number": season, "episode_count": len(eps)})}
    ins = sqlite_insert(Season).values(srow)
    cols = ("name", "overview", "poster_path", "air_date", "episode_count")
    await db.execute(
        ins.on_conflict_do_update(index_elements=["title_id", "number"], set_={c: ins.excluded[c] for c in cols})
    )
    if eps:
        ins = sqlite_insert(Episode).values(eps)
        cols = ("tmdb_id", "name", "overview", "still_path", "air_date", "runtime_min")
        await db.execute(
            ins.on_conflict_do_update(
                index_elements=["title_id", "season", "number"], set_={c: ins.excluded[c] for c in cols}
            )
        )
    extra = dict(show.extra or {})
    extra["seasonsFetched"] = {**(extra.get("seasonsFetched") or {}), str(season): utcnow().isoformat()}
    ratings = tmdb_map.ratings_by(body.get("episodes"), "episode_number")
    extra["episodeRatings"] = {**(extra.get("episodeRatings") or {}), str(season): ratings}
    show.extra = extra
    await db.flush()
    return await get_season_episodes(db, show, season)


# ── public interface ─────────────────────────────────────────────────────────
async def ensure_title(db: AsyncSession, item: ItemId) -> Title:
    """Get-or-create the movie/show Title for any item id (episode/season → its show), fetching TMDB
    metadata (incl. external ids imdb/tvdb, images incl. logo) if missing or stale (> 7 days).
    For shows also upserts Season rows. Flushes, doesn't commit. Raises ProblemError 404 if TMDB has no such title."""
    kind = "movie" if item.kind == "movie" else "show"
    t = await get_title(db, kind, item.tmdb_id)
    if t is not None and title_fresh(t):
        return t
    try:
        body = await fetch_title_body(kind, item.tmdb_id)
    except ProblemError as e:
        if t is not None:  # keep serving what we have (TMDB down, or title removed from TMDB)
            log.info("keeping stale %s %s: %s", kind, item.tmdb_id, e.status)
            return t
        raise
    return await _upsert_title(db, kind, item.tmdb_id, body, t)


async def ensure_ratings(db: AsyncSession, show: Title, season: int | None = None) -> None:
    """Season ratings of a show, or episode ratings of one [season]: fetched once for what was stored before these
    were kept. Without TMDB they're just missing."""
    extra = show.extra or {}
    try:
        if season is None and "seasonRatings" not in extra:
            await _upsert_title(db, "show", show.tmdb_id, await fetch_title_body("show", show.tmdb_id), show)
        elif season is not None and str(season) not in (extra.get("episodeRatings") or {}):
            await _ensure_season(db, show, season, force=True)
    except ProblemError as e:
        log.info("no ratings for show %s: %s", show.tmdb_id, e.status)


async def _ensure_season(db: AsyncSession, show: Title, season: int, *, force: bool = False) -> list[Episode]:
    rows = await get_season_episodes(db, show, season)
    if rows and not force and season_fresh(show, season):
        return rows
    try:
        body = await fetch_season_body(show.tmdb_id, season)
    except ProblemError:
        if rows:
            return rows
        raise
    return await _upsert_season(db, show, season, body)


async def ensure_episode(db: AsyncSession, item: ItemId) -> Episode:
    """Get-or-create the Episode row (and its season's episodes) for an episode id. Flushes, doesn't commit.
    Raises ProblemError 404 if the episode doesn't exist on TMDB."""
    if item.kind != "episode":
        raise ProblemError(400, "validation", "Not an episode id", str(item))
    show = await get_title(db, "show", item.tmdb_id)
    if show is None or not title_fresh(show) or not season_fresh(show, item.season):
        # Cold: fetch show + season concurrently before touching the DB.
        await prefetch([fetch_title_body("show", item.tmdb_id), fetch_season_body(item.tmdb_id, item.season)])
    show = await ensure_title(db, item)
    eps = await _ensure_season(db, show, item.season)
    ep = next((e for e in eps if e.number == item.episode), None)
    if ep is None and season_fresh(show, item.season):
        eps = await _ensure_season(db, show, item.season, force=True)  # maybe newer than our copy
        ep = next((e for e in eps if e.number == item.episode), None)
    if ep is None:
        raise ProblemError(404, "not_found", "Episode not found", str(item))
    return ep


async def ensure_season_episodes(db: AsyncSession, show: Title, season: int) -> list[Episode]:
    """Upsert all episodes of one season from TMDB (air dates included). Used by follows.
    Lazy: returns stored rows without a TMDB call while the season is fresh (12 h for the latest season of an
    ongoing show, else 7 days). Ordered by episode number. Raises ProblemError 404 for an unknown season."""
    return await _ensure_season(db, show, season)


async def card_for(db: AsyncSession, user_id: int, item_id: str) -> Card:
    """Build a Card (with this user's progress/inLibrary/onWatchlist) for any movie/show/episode id."""
    item = parse_id(item_id)
    if item.kind == "season":
        raise ProblemError(404, "not_found", "Seasons have no card", item_id)
    if item.kind == "episode":
        ep = await ensure_episode(db, item)
        show = await get_title(db, "show", item.tmdb_id)
        card = episode_card(show, ep)
    else:
        card = title_card(await ensure_title(db, item))
    await enrich_cards(db, user_id, [card])
    return card


async def next_up(db: AsyncSession, user_id: int, show: ItemId) -> ItemId | None:
    """The episode a show's Play button starts: in-progress episode, else first unwatched aired episode after
    the last watched one, else S1E1 (season ≥1). None if nothing has aired."""
    item, _reason = await next_up_state(db, user_id, show)
    return item


async def next_episode(db: AsyncSession, episode: ItemId) -> ItemId | None:
    """The episode after this one (crossing seasons), only if it has aired."""
    ep = await ensure_episode(db, episode)
    show = await get_title(db, "show", episode.tmdb_id)
    nxt = await episode_after(db, show, ep.season, ep.number)
    if nxt is None or not aired(nxt.air_date):
        return None
    return ItemId("episode", episode.tmdb_id, nxt.season, nxt.number)


async def mark_in_library(db: AsyncSession, title: Title) -> None:
    """Set library_added_at if unset. Called by acquisition when the first version is stored."""
    if title.library_added_at is None:
        title.library_added_at = utcnow()
        await db.flush()


# ── next-up internals ────────────────────────────────────────────────────────
def parse_id(raw: str) -> ItemId:
    try:
        return parse_item_id(raw)
    except ValueError:
        raise ProblemError(400, "validation", "Invalid item id", raw) from None


def _show_prefix_range(tmdb_id: int):
    """Index-friendly `item_id LIKE 's{id}:%'` (';' sorts right after ':')."""
    return Progress.item_id >= f"s{tmdb_id}:", Progress.item_id < f"s{tmdb_id};"


async def show_progress(db: AsyncSession, user_id: int, tmdb_id: int) -> list[tuple[ItemId, Progress]]:
    lo, hi = _show_prefix_range(tmdb_id)
    rows = (await db.execute(select(Progress).where(Progress.user_id == user_id, lo, hi))).scalars().all()
    out = []
    for p in rows:
        try:
            i = parse_item_id(p.item_id)
        except ValueError:
            continue
        if i.kind == "episode":
            out.append((i, p))
    return out


async def episode_after(db: AsyncSession, show: Title, season: int, number: int) -> Episode | None:
    """Next episode in order. Regular seasons cross into the next season; specials (season 0) stay in season 0."""
    eps = await _ensure_season(db, show, season)
    later = [e for e in eps if e.number > number]
    if later:
        return later[0]
    if season == 0:
        return None
    for s in await get_seasons(db, show):
        if s.number > season and s.number != 0:
            try:
                eps = await _ensure_season(db, show, s.number)
            except ProblemError:
                continue
            if eps:
                return eps[0]
    return None


async def first_episode(db: AsyncSession, show: Title) -> Episode | None:
    for s in await get_seasons(db, show):
        if s.number >= 1:
            try:
                eps = await _ensure_season(db, show, s.number)
            except ProblemError:
                continue
            if eps:
                return eps[0]
    return None


async def next_up_state(db: AsyncSession, user_id: int, show_item: ItemId) -> tuple[ItemId | None, str]:
    """(episode, reason) with reason one of: in_progress | next | start | none.
    "Last watched" = the furthest watched regular episode (highest season/episode), not the most recent one,
    so rewatching an early episode doesn't move Next Up backwards. Specials are ignored."""
    if show_item.kind == "movie":
        return None, "none"
    show = await ensure_title(db, show_item)
    prog = await show_progress(db, user_id, show.tmdb_id)
    in_prog = sorted(
        ((i, p) for i, p in prog if not p.watched and p.position_ms > 0), key=lambda x: x[1].updated_at, reverse=True
    )
    if in_prog:
        return in_prog[0][0], "in_progress"
    watched = [(i.season, i.episode) for i, p in prog if p.watched and i.season >= 1]
    if watched:
        s, e = max(watched)
        try:
            nxt = await episode_after(db, show, s, e)
        except ProblemError:
            nxt = None
        if nxt is not None and aired(nxt.air_date):
            return ItemId("episode", show.tmdb_id, nxt.season, nxt.number), "next"
    first = await first_episode(db, show)
    if first is not None and aired(first.air_date):
        return ItemId("episode", show.tmdb_id, first.season, first.number), "start"
    return None, "none"


# ── cards ────────────────────────────────────────────────────────────────────
def iso(dt: datetime | None) -> str | None:
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ") if dt else None


def progress_out(p: Progress | None) -> ProgressOut | None:
    if p is None:
        return None
    if p.watched:
        pct = 100.0
    elif p.duration_ms and p.duration_ms > 0:
        pct = round(min(100.0, max(0.0, p.position_ms * 100.0 / p.duration_ms)), 1)
    else:
        pct = 0.0
    return ProgressOut(
        position_ms=p.position_ms or 0,
        duration_ms=p.duration_ms or 0,
        watched=bool(p.watched),
        percent=pct,
        updated_at=iso(p.updated_at),
    )


def title_images(t: Title) -> Images:
    return Images(
        poster=image_url(t.poster_path, "poster"),
        backdrop=image_url(t.backdrop_path, "backdrop"),
        logo=image_url(t.logo_path, "logo"),
    )


def title_card(t: Title) -> Card:
    return Card(
        id=movie_id(t.tmdb_id) if t.kind == "movie" else show_id(t.tmdb_id),
        kind=t.kind,
        title=t.title,
        subtitle=str(t.year) if t.year else None,
        year=t.year,
        overview=t.overview,
        rating=t.rating,
        images=title_images(t),
    )


def episode_label(ep: Episode, show: Title | None) -> str:
    s = f"S{ep.season} · E{ep.number}"
    return f"{s} · {show.title}" if show else s


def episode_card(show: Title, ep: Episode) -> Card:
    imgs = title_images(show)
    imgs.still = image_url(ep.still_path, "still")
    return Card(
        id=episode_id(show.tmdb_id, ep.season, ep.number),
        kind="episode",
        title=ep.name or f"Episode {ep.number}",
        subtitle=episode_label(ep, show),
        year=tmdb_map.year_of(ep.air_date),
        overview=ep.overview,
        rating=None,
        images=imgs,
        air_date=ep.air_date,
    )


async def library_flags(db: AsyncSession, ids: Iterable[str]) -> set[str]:
    """Which of these ids are in the library: movie = has an ok Version; show = any episode has one;
    episode = that episode has one. Two queries regardless of N."""
    parsed = []
    for raw in set(ids):
        try:
            parsed.append(parse_item_id(raw))
        except ValueError:
            continue
    tmdbs = {i.tmdb_id for i in parsed if i.kind in ("movie", "show")}
    ep_shows = {i.tmdb_id for i in parsed if i.kind == "episode"}
    out: set[str] = set()
    if tmdbs:
        stmt = (
            select(Title.kind, Title.tmdb_id)
            .join(Version, Version.title_id == Title.id)
            .where(Title.tmdb_id.in_(tmdbs), Version.status == "ok")
            .distinct()
        )
        for kind, tmdb in (await db.execute(stmt)).all():
            out.add(movie_id(tmdb) if kind == "movie" else show_id(tmdb))
    if ep_shows:
        stmt = (
            select(Title.tmdb_id, Episode.season, Episode.number)
            .join(Episode, Episode.title_id == Title.id)
            .join(Version, Version.episode_id == Episode.id)
            .where(Title.kind == "show", Title.tmdb_id.in_(ep_shows), Version.status == "ok")
            .distinct()
        )
        for tmdb, s, e in (await db.execute(stmt)).all():
            out.add(episode_id(tmdb, s, e))
    return out


async def progress_map(db: AsyncSession, user_id: int, ids: Iterable[str]) -> dict[str, Progress]:
    ids = list(set(ids))
    if not ids:
        return {}
    rows = (await db.execute(select(Progress).where(Progress.user_id == user_id, Progress.item_id.in_(ids)))).scalars()
    return {p.item_id: p for p in rows}


async def enrich_cards(db: AsyncSession, user_id: int, cards: Iterable[Card]) -> None:
    """Fill progress / inLibrary / onWatchlist for many cards in three queries (in place)."""
    cards = [c for c in cards if c is not None]
    if not cards:
        return
    ids = {c.id for c in cards}
    prog = await progress_map(db, user_id, [i for i in ids if not i.startswith("s") or ":" in i])
    wl_rows = await db.execute(
        select(WatchlistEntry.item_id).where(WatchlistEntry.user_id == user_id, WatchlistEntry.item_id.in_(ids))
    )
    wl = {r[0] for r in wl_rows}
    lib = await library_flags(db, ids)
    for c in cards:
        c.progress = None if c.kind == "show" else progress_out(prog.get(c.id))
        c.in_library = c.id in lib
        c.on_watchlist = c.id in wl


async def cards_map(db: AsyncSession, user_id: int, ids: Iterable[str], *, enrich: bool = True) -> dict[str, Card]:
    """Cards for many stored-or-not ids. Missing titles/episodes are fetched concurrently, then persisted
    (flush only). Stale-but-present titles are used as-is (detail views refresh them). Items that fail
    (unknown on TMDB, TMDB down) are skipped. Season ids are skipped."""
    parsed: dict[str, ItemId] = {}
    for raw in dict.fromkeys(ids):
        try:
            i = parse_item_id(raw)
        except ValueError:
            continue
        if i.kind != "season":
            parsed[raw] = i
    if not parsed:
        return {}
    tmdbs = {i.tmdb_id for i in parsed.values()}
    titles = {
        (t.kind, t.tmdb_id): t for t in (await db.execute(select(Title).where(Title.tmdb_id.in_(tmdbs)))).scalars()
    }

    def tkey(i: ItemId) -> tuple[str, int]:
        return ("movie" if i.kind == "movie" else "show", i.tmdb_id)

    # episodes we already have
    ep_items = [i for i in parsed.values() if i.kind == "episode"]
    eps: dict[tuple[int, int, int], Episode] = {}
    show_ids = [titles[tkey(i)].id for i in ep_items if tkey(i) in titles]
    if show_ids:
        stmt = select(Episode, Title.tmdb_id).join(Title, Title.id == Episode.title_id)
        stmt = stmt.where(
            Episode.title_id.in_(show_ids),
            Episode.season.in_({i.season for i in ep_items}),
            Episode.number.in_({i.episode for i in ep_items}),
        )
        for ep, tmdb in (await db.execute(stmt)).all():
            eps[(tmdb, ep.season, ep.number)] = ep

    missing_titles = {tkey(i) for i in parsed.values() if tkey(i) not in titles}
    missing_eps = [i for i in ep_items if (i.tmdb_id, i.season, i.episode) not in eps]
    await prefetch(
        [fetch_title_body(k, t) for k, t in missing_titles]
        + [fetch_season_body(t, s) for t, s in {(i.tmdb_id, i.season) for i in missing_eps}]
    )
    for k, t in missing_titles:
        try:
            titles[(k, t)] = await ensure_title(db, ItemId(k, t))
        except ProblemError as e:
            log.info("skipping %s %s: %s", k, t, e.status)
    for i in missing_eps:
        if tkey(i) not in titles:
            continue
        try:
            eps[(i.tmdb_id, i.season, i.episode)] = await ensure_episode(db, i)
        except ProblemError as e:
            log.info("skipping %s: %s", i, e.status)

    out: dict[str, Card] = {}
    for raw, i in parsed.items():
        t = titles.get(tkey(i))
        if t is None:
            continue
        if i.kind == "episode":
            ep = eps.get((i.tmdb_id, i.season, i.episode))
            if ep is not None:
                out[raw] = episode_card(t, ep)
        else:
            out[raw] = title_card(t)
    if enrich:
        await enrich_cards(db, user_id, out.values())
    return out


async def cards_for(db: AsyncSession, user_id: int, ids: list[str]) -> list[Card]:
    """Batch version of card_for, order preserved, unknown items dropped."""
    m = await cards_map(db, user_id, ids)
    return [m[i] for i in dict.fromkeys(ids) if i in m]
