"""Home's "Recommended for you": TMDB recommendations of what this user watches, weighted by recency and plays.

Seeds: ftbtv progress (episodes count for their show) plus imported history (`taste_seeds`, e.g. Plex via
`python -m app.cli import-taste`). With no history at all, the library stands in. Each seed's
stored TMDB recommendations (titles.extra.similar, up to 20, best first) add `weight × position factor` to a
candidate; already-watched titles and the seeds themselves are left out; the availability filter applies.
Kids titles (TMDB genre Family or Kids) are kept apart: `kids=False` uses grown-up seeds and candidates only,
`kids=True` (Home's "Recommended for the kids") only kids ones. Results are cached per user and kind for CACHE_TTL.
"""

import asyncio
import logging
import math
import time
from datetime import datetime

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition import availability
from app.catalog import service as svc
from app.catalog import tmdb_map
from app.ids import parse_item_id
from app.models import Dismissal, Progress, TasteSeed, Title, utcnow
from app.schemas import Card

log = logging.getLogger("ftbtv.recs")

MAX_SEEDS = 40
ROW_SIZE = 20
HALF_LIFE_DAYS = 120.0
CACHE_TTL = 3600.0
KIDS_GENRES = {10751, 10762}  # Family (movies), Kids (TV)
ANIME_LANGUAGES = {"ja", "zh", "ko"}
_cache: dict[tuple[int, bool], tuple[float, list[Card]]] = {}
_warming: set[str] = set()


def reset_state() -> None:
    global _curator
    _cache.clear()
    _warming.clear()
    _curator = None


def invalidate(user_id: int | None = None) -> None:
    global _curator
    _curator = None
    if user_id is None:
        _cache.clear()
    else:
        for k in [k for k in _cache if k[0] == user_id]:
            _cache.pop(k, None)


def is_kids(genre_ids) -> bool:
    return bool(set(genre_ids or []) & KIDS_GENRES)


def weight(plays: int, last_at: datetime, now: datetime) -> float:
    age = max(0.0, (now - last_at).total_seconds() / 86400)
    return (1.0 + math.log(max(plays, 1))) * 0.5 ** (age / HALF_LIFE_DAYS)


def _title_key(item_id: str) -> str | None:
    """m603 → m603; s1396:1:3 → s1396 (an episode counts for its show)."""
    try:
        i = parse_item_id(item_id)
    except ValueError:
        return None
    return f"m{i.tmdb_id}" if i.kind == "movie" else f"s{i.tmdb_id}"


async def seeds_for(db: AsyncSession, user_id: int) -> tuple[dict[str, float], set[str]]:
    """(seed weights, watched title keys)."""
    now = utcnow()
    plays: dict[str, int] = {}
    last: dict[str, datetime] = {}
    watched: set[str] = set()

    def add(key: str, n: int, at: datetime) -> None:
        plays[key] = plays.get(key, 0) + n
        last[key] = max(last.get(key, at), at)

    q = select(Progress.item_id, Progress.updated_at, Progress.watched, Progress.position_ms).where(
        Progress.user_id == user_id
    )
    for item_id, at, done, pos in (await db.execute(q)).all():
        if (k := _title_key(item_id)) and (done or pos > 5 * 60_000):
            add(k, 1, at)
            watched.add(k)
    for s in (await db.execute(select(TasteSeed).where(TasteSeed.user_id == user_id))).scalars():
        add(s.item_id, s.plays, s.last_at)
        watched.add(s.item_id)
    if not plays:  # no history: go by what's in the library
        q = select(Title.kind, Title.tmdb_id, Title.library_added_at).where(Title.library_added_at.is_not(None))
        for kind, tmdb, at in (await db.execute(q.order_by(Title.library_added_at.desc()).limit(MAX_SEEDS))).all():
            add(f"{'m' if kind == 'movie' else 's'}{tmdb}", 1, at)
    # Something you stopped watching isn't a taste signal (still "watched", so it isn't recommended back to you).
    gone = dict(
        (await db.execute(select(Dismissal.item_id, Dismissal.dismissed_at).where(Dismissal.user_id == user_id))).all()
    )
    for k in [k for k in plays if k in gone and last[k] <= gone[k]]:
        plays.pop(k)
    weights = {k: weight(plays[k], last[k], now) for k in plays}
    top = dict(sorted(weights.items(), key=lambda kv: kv[1], reverse=True)[:MAX_SEEDS])
    return top, watched


async def seen_titles(db: AsyncSession, user_id: int) -> set[str]:
    """Title keys (m603 / s1396) this user has watched or got well into, here or elsewhere (Plex): left out of
    Home's discovery rows. A show counts once any episode does (it then lives in Next up)."""
    seen: set[str] = set()
    q = select(Progress.item_id, Progress.watched, Progress.position_ms).where(Progress.user_id == user_id)
    for item_id, done, pos in (await db.execute(q)).all():
        if (done or pos > 5 * 60_000) and (k := _title_key(item_id)):
            seen.add(k)
    seen.update((await db.execute(select(TasteSeed.item_id).where(TasteSeed.user_id == user_id))).scalars())
    return seen


PER_SEED_MAX = 3  # one heavily-watched show (e.g. a kids' anime) mustn't fill the whole row


def _show_language_ok(m: dict, langs: list[str]) -> bool:
    return m.get("kind") == "movie" or not langs or not m.get("lang") or m["lang"] in langs


def score(
    seed_lists: dict[str, tuple[float, list[dict]]], exclude: set[str], tv_languages: list[str] | None = None
) -> list[tuple[str, float, dict]]:
    """seed → (weight, its TMDB recommendations as min-results) ⇒ [(key, score, min-result)] best first, diversified:
    at most PER_SEED_MAX picks per seed (credited to the seed contributing most), movies and shows alternating while
    both remain. Shows outside `tv_languages` are skipped like in the TV rows."""
    scores: dict[str, float] = {}
    best_seed: dict[str, tuple[float, str]] = {}
    info: dict[str, dict] = {}
    for seed, (w, recs) in seed_lists.items():
        for idx, m in enumerate(recs[:20]):
            key = f"{'m' if m.get('kind') == 'movie' else 's'}{m.get('tmdb')}"
            if key in exclude or not m.get("tmdb") or not _show_language_ok(m, tv_languages or []):
                continue
            if m.get("kind") == "movie" and (m.get("lang") in ANIME_LANGUAGES and 16 in (m.get("genres") or [])):
                continue  # no anime films here, as in the other grown-up movie lists (views.movie_keep)
            part = w * (1.0 - idx / 40)
            scores[key] = scores.get(key, 0.0) + part
            if part > best_seed.get(key, (0.0, ""))[0]:
                best_seed[key] = (part, seed)
            info.setdefault(key, m)
    ranked = sorted(scores, key=lambda k: scores[k], reverse=True)
    per_seed: dict[str, int] = {}
    capped = []
    for k in ranked:
        seed = best_seed[k][1]
        if per_seed.get(seed, 0) >= PER_SEED_MAX:
            continue
        per_seed[seed] = per_seed.get(seed, 0) + 1
        capped.append(k)
    movies = [k for k in capped if k[0] == "m"]
    shows = [k for k in capped if k[0] == "s"]
    out: list[str] = []
    turn = capped[0][0] if capped else "m"  # the best pick goes first, then kinds alternate
    while movies or shows:
        lst = (movies if turn == "m" else shows) or (shows if turn == "m" else movies)
        out.append(lst.pop(0))
        turn = "s" if out[-1][0] == "m" else "m"
    return [(k, scores[k], info[k]) for k in out]


async def _warm(keys: list[str]) -> None:
    """Fetch TMDB details (incl. recommendations) for seeds not stored yet, for next time."""
    from app.db import sessionmaker

    for k in keys:
        try:
            async with sessionmaker()() as db:
                await svc.ensure_title(db, parse_item_id(k))
                await db.commit()
        except Exception as e:  # noqa: BLE001
            log.info("recs warm %s failed: %s", k, type(e).__name__)
        finally:
            _warming.discard(k)


async def recommended(db: AsyncSession, user_id: int, *, kids: bool = False) -> list[Card]:
    hit = _cache.get((user_id, kids))
    if hit and hit[0] > time.monotonic():
        return hit[1]
    seeds, watched = await seeds_for(db, user_id)
    if not seeds:
        return []
    pairs = {(("movie" if k[0] == "m" else "show"), int(k[1:])) for k in seeds}
    rows = (await db.execute(select(Title).where(Title.tmdb_id.in_({t for _, t in pairs})))).scalars()
    stored = {f"{'m' if t.kind == 'movie' else 's'}{t.tmdb_id}": t for t in rows if (t.kind, t.tmdb_id) in pairs}
    missing = [k for k in seeds if k not in stored and k not in _warming]
    if missing:
        _warming.update(missing)
        asyncio.get_running_loop().create_task(_warm(missing))
    lists = {
        k: (w, [m for m in (stored[k].extra or {}).get("similar") or [] if is_kids(m.get("genres")) == kids])
        for k, w in seeds.items()
        if k in stored and is_kids([g.get("id") for g in stored[k].genres or []]) == kids
    }
    from app.catalog.views import _tv_languages

    ranked = score(lists, set(seeds) | watched, _tv_languages())
    cards = [tmdb_map.card_from_min(m) for _, _, m in ranked[: ROW_SIZE * 3]]
    await svc.enrich_cards(db, user_id, cards)
    cards = [c for c in cards if not (c.progress and c.progress.watched)]
    cards = (await availability.filter_cards(db, cards))[:ROW_SIZE]
    _cache[(user_id, kids)] = (time.monotonic() + (CACHE_TTL if not missing else 120.0), cards)
    return cards


# ── curator row: what CURATOR_USERNAME has watched, shown to everyone ────────
CURATOR_ROW_SIZE = 20
CURATOR_MIN_MS = 20 * 60_000  # partly watched counts once it's past 20 minutes
CURATOR_TTL = 600.0
_curator: tuple[float, list[str]] | None = None


async def curator_ids(db: AsyncSession) -> list[str]:
    """Title ids (m…/s…) the curator watched, newest first: imported history + ftbtv progress, shows once,
    kids/family titles and anime left out (kids have their own rows; anime is kept out of the grown-up
    lists)."""
    global _curator
    if _curator and _curator[0] > time.monotonic():
        return _curator[1]
    from app.auth import service as auth
    from app.config import get_settings

    user = await auth.find_user(db, get_settings().curator_username)
    if user is None:
        return []
    last: dict[str, datetime] = {}

    def add(key: str | None, at: datetime) -> None:
        if key:
            last[key] = max(last.get(key, at), at)

    q = select(Progress.item_id, Progress.updated_at, Progress.watched, Progress.position_ms).where(
        Progress.user_id == user.id
    )
    for item_id, at, done, pos in (await db.execute(q)).all():
        if done or pos >= CURATOR_MIN_MS:
            add(_title_key(item_id), at)
    for seed in (await db.execute(select(TasteSeed).where(TasteSeed.user_id == user.id))).scalars():
        add(seed.item_id, seed.last_at)
    ordered = sorted(last, key=lambda k: last[k], reverse=True)
    pairs = {("movie" if k[0] == "m" else "show", int(k[1:])) for k in ordered}
    kids = {
        f"{'m' if t.kind == 'movie' else 's'}{t.tmdb_id}"
        for t in (await db.execute(select(Title).where(Title.tmdb_id.in_({i for _, i in pairs})))).scalars()
        if (t.kind, t.tmdb_id) in pairs
        and (
            is_kids([g.get("id") for g in t.genres or []])
            or (16 in [g.get("id") for g in t.genres or []] and t.original_language in ANIME_LANGUAGES)
        )
    }
    ids = [k for k in ordered if k not in kids][: CURATOR_ROW_SIZE * 2]
    _curator = (time.monotonic() + CURATOR_TTL, ids)
    return ids


async def curator_picks(db: AsyncSession, viewer_id: int, seen: set[str] | None = None) -> list[Card]:
    """The curator's picks for someone else, minus what they've already seen. Empty for the curator (it's their own
    history)."""
    from app.auth import service as auth
    from app.config import get_settings

    name = get_settings().curator_username
    curator = await auth.find_user(db, name) if name else None  # no name = the row is off
    if curator is None or curator.id == viewer_id:
        return []
    ids = [i for i in await curator_ids(db) if i not in (seen or set())]
    if not ids:
        return []
    cards = await svc.cards_map(db, viewer_id, ids)
    picks = [cards[i] for i in ids if i in cards]
    return (await availability.filter_cards(db, picks))[:CURATOR_ROW_SIZE]


__all__ = [
    "curator_ids",
    "curator_picks",
    "invalidate",
    "recommended",
    "reset_state",
    "score",
    "seeds_for",
    "seen_titles",
    "weight",
]
