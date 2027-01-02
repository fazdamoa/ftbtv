"""Rows on Home chosen outside ftbtv. An agent reads what somebody has watched (`ftbtv export-viewing`), chooses titles
however it likes, and hands them back (`ftbtv import-picks`):

  {"minRating": 65,                                    optional, %
   "rows": [{"id": "for-you", "title": "Picked for you", "limit": 12,
             "items": [{"kind": "movie", "title": "Arrival", "year": 2016, "reason": "Because you liked Dune."},
                       {"itemId": "s1396", "reason": "…"}]}]}

Nothing in the file is trusted: each title must exist on TMDB, and what's watched, on the watchlist, rated too low or
listed twice is dropped. An import replaces all of that account's picks, or with `--everyone` the ones shown to every
account that has none of its own. Picks disappear from Home once watched, and
altogether after MAX_AGE, so an agent that stopped running doesn't leave Christmas films up until spring.

"What do you feel like watching?" is a second set, always for everyone: one row for each of MOODS, prepared ahead
(`import-picks --moods`, with the mood as the row's id), so choosing one shows it at once."""

import asyncio
import re
import unicodedata
from collections.abc import Callable, Coroutine
from datetime import timedelta
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator
from pydantic.alias_generators import to_camel
from sqlalchemy import delete, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition import availability
from app.catalog import ratings, recs
from app.catalog import service as catalog
from app.clients.tmdb import get_tmdb
from app.deps import ProblemError
from app.ids import ItemId, parse_item_id
from app.models import Dismissal, Progress, TasteSeed, Title, WatchlistEntry, utcnow
from app.picks.models import NextPicks, Picks, SharedPicks
from app.schemas import Card, Ratings

MAX_AGE = timedelta(days=30)
NEXT_MAX_AGE = timedelta(days=7)  # a set made for another season or an older taste isn't "new picks"
MAX_ROWS = 5
MAX_ITEMS = 40  # per row in the file; at most ROW_MAX are kept
ROW_MAX = 20
STARTED_MS = 5 * 60_000  # the same five minutes as recs.seen_titles
RATINGS_TIMEOUT = 15.0  # nobody is waiting for an import
SEARCH_TTL = timedelta(days=1)
TMDB_AT_ONCE, RATINGS_AT_ONCE = 8, 2

# id → what the button says and the agent is told, in the order apps show them
MOODS = {
    "action": "Action",
    "comedy": "Comedy",
    "thriller": "Thriller",
    "horror": "Horror",
    "sci-fi": "Science fiction",
    "drama": "Drama",
    "crime": "Crime",
    "romance": "Romance",
    "documentary": "Documentary",
    "family": "Family night",
    "feel-good": "Feel-good",
}


# ── what an agent hands in ───────────────────────────────────────────────────
class _In(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class PickIn(_In):
    item_id: str | None = None
    kind: Literal["movie", "show"] | None = None
    title: str | None = Field(default=None, max_length=300)
    year: int | None = None
    reason: str | None = Field(default=None, max_length=400)


class RowIn(_In):
    id: str = Field(pattern=r"^[a-z0-9-]{1,40}$")
    title: str = Field(min_length=1, max_length=60)
    limit: int = Field(default=ROW_MAX, ge=1, le=ROW_MAX)
    items: list[PickIn] = Field(max_length=MAX_ITEMS)


class PicksIn(_In):
    min_rating: int | None = Field(default=None, ge=0, le=100)
    rows: list[RowIn] = Field(max_length=MAX_ROWS)


class MoodRowIn(RowIn):
    title: str = ""  # the button's name is used

    @field_validator("id")
    @classmethod
    def _known(cls, v: str) -> str:
        if v not in MOODS:
            raise ValueError(f"not a mood: use one of {', '.join(MOODS)}")
        return v


class MoodsIn(PicksIn):
    rows: list[MoodRowIn] = Field(max_length=len(MOODS))


# ── checking ─────────────────────────────────────────────────────────────────
def _norm(title: str | None) -> str:
    """Letters and digits only, without accents: "WALL·E" and "Wall-E" are the same title."""
    plain = unicodedata.normalize("NFKD", (title or "").casefold().replace("&", "and"))
    return re.sub(r"[\W_]", "", "".join(c for c in plain if not unicodedata.combining(c)))


async def resolve(p: PickIn) -> ItemId | None:
    """The TMDB title meant by a pick: its id, or else the same name within a year of the given one."""
    if p.item_id:
        try:
            i = parse_item_id(p.item_id)
        except ValueError:
            return None
        return i if i.kind in ("movie", "show") else None
    if not (p.kind and p.title and p.year and _norm(p.title)):
        return None
    movie = p.kind == "movie"
    body = await get_tmdb().get(
        f"/search/{'movie' if movie else 'tv'}", ttl=SEARCH_TTL, query=p.title, include_adult="false"
    )
    best: tuple[int, int] | None = None  # (years apart, tmdb id); TMDB's order decides between equals
    for r in body.get("results") or []:
        names = (r.get("title"), r.get("original_title")) if movie else (r.get("name"), r.get("original_name"))
        date = (r.get("release_date") if movie else r.get("first_air_date")) or ""
        if not date[:4].isdigit() or _norm(p.title) not in {_norm(n) for n in names}:
            continue
        apart = abs(int(date[:4]) - p.year)
        if apart <= 1 and (best is None or apart < best[0]):
            best = (apart, r["id"])
    return ItemId(p.kind, best[1]) if best else None


def rating_ok(r: Ratings | None, minimum: int) -> tuple[bool, str]:
    """(good enough, label). Every Rotten Tomatoes score there is must reach the minimum; without one IMDb decides,
    then TMDB. A title nobody has rated doesn't pass."""
    if r is not None:
        rt = [
            (name, v) for name, v in (("RT critics", r.tomatometer), ("RT audience", r.audience_score)) if v is not None
        ]
        if rt:
            return all(v >= minimum for _, v in rt), ", ".join(f"{name} {v}%" for name, v in rt)
        for name, v in (("IMDb", r.imdb), ("TMDB", r.tmdb)):
            if v is not None:
                return v * 10 >= minimum, f"{name} {v:.1f}"
    return False, "no rating"


async def _each(fn: Callable[..., Coroutine], things: list, at_once: int) -> list:
    """fn(thing) for all of them, some at a time. Exceptions are returned in place of results."""
    gate = asyncio.Semaphore(at_once)

    async def one(thing):
        async with gate:
            return await fn(thing)

    return await asyncio.gather(*(one(t) for t in things), return_exceptions=True)


async def _warm(db: AsyncSession, user_id: int, found: list[ItemId], rated: bool) -> None:
    """Fetches what the checks need, many at a time; one by one that takes minutes. Failures show up in the checks."""
    ids = list(dict.fromkeys(str(i) for i in found))
    for n in range(0, len(ids), 20):
        await catalog.cards_map(db, user_id, ids[n : n + 20], enrich=False)
        await db.commit()
    if not rated:
        return
    wanted = set(ids)
    q = select(Title).where(Title.tmdb_id.in_({i.tmdb_id for i in found}))
    titles = [t for t in (await db.execute(q)).scalars() if _title_key(t) in wanted]
    await db.commit()
    results = await _each(lambda t: ratings.lookup(t, timeout=RATINGS_TIMEOUT), titles, RATINGS_AT_ONCE)
    for t, r in zip(titles, results, strict=True):
        if not isinstance(r, BaseException):
            ratings.apply(t, r[1])
    await db.commit()


async def _check(db: AsyncSession, user_id: int, data: PicksIn, *, repeats: bool = False) -> tuple[list, list, list]:
    """(rows to store, kept, dropped). `repeats`: a title may be in several rows. Commits after each title, so the
    running server never waits for the database while this waits for the internet."""
    seen = await recs.seen_titles(db, user_id)
    q = select(WatchlistEntry.item_id).where(WatchlistEntry.user_id == user_id)
    watchlist = set((await db.execute(q)).scalars())
    await db.commit()
    picked = [p for row in data.rows for p in row.items]
    resolved = await _each(resolve, picked, TMDB_AT_ONCE)
    meant = {id(p): r for p, r in zip(picked, resolved, strict=True)}
    useful = [i for i in resolved if isinstance(i, ItemId) and str(i) not in seen and str(i) not in watchlist]
    await _warm(db, user_id, useful, data.min_rating is not None)
    used: set[str] = set()
    kept: list[dict] = []
    dropped: list[dict] = []
    rows: list[dict] = []
    for row in data.rows:
        items: list[dict] = []
        if repeats:
            used = set()
        for p in row.items:
            if len(items) >= row.limit:
                break  # the rest are spares
            label = {"row": row.id, "itemId": p.item_id, "title": p.title, "year": p.year}

            def drop(why: str, label: dict = label) -> None:
                dropped.append({**label, "why": why})

            try:
                item = meant[id(p)]
                if isinstance(item, BaseException):
                    raise item
                if item is None:
                    drop("not found on TMDB")
                    continue
                key = label["itemId"] = str(item)
                if key in seen or key in watchlist or key in used:
                    drop("watched" if key in seen else "on the watchlist" if key in watchlist else "already picked")
                    continue
                t = await catalog.ensure_title(db, item)
                await db.commit()
            except ProblemError as e:
                await db.rollback()
                drop("not found on TMDB" if e.status == 404 else e.title)
                continue
            except Exception as e:  # noqa: BLE001  (one failed search mustn't lose the other picks)
                await db.rollback()
                drop(type(e).__name__)
                continue
            label |= {"title": t.title, "year": t.year}
            if data.min_rating is not None:
                found, entry = await ratings.lookup(t, timeout=RATINGS_TIMEOUT)
                ratings.apply(t, entry)
                await db.commit()
                good, score = rating_ok(found, data.min_rating)
                if not good:
                    drop(score)
                    continue
                label["score"] = score
            used.add(key)
            reason = " ".join((p.reason or "").split()) or None
            items.append({"itemId": key, "reason": reason})
            kept.append({**label, "reason": reason})
        if items:
            rows.append({"id": row.id, "title": row.title, "items": items})
    return rows, kept, dropped


async def import_picks(
    db: AsyncSession, user_id: int, data: PicksIn, *, everyone: bool = False, later: bool = False
) -> dict:
    """Checks and stores picks, and returns {"kept": [...], "dropped": [...]} for the agent's own records. If nothing
    passes, the picks from last time stay; a file without items clears them. With `everyone` they're shown to all
    accounts, chosen and checked against what this one has watched. With `later` they wait until somebody asks for new
    picks (`use_next`)."""
    rows, kept, dropped = await _check(db, user_id, data)
    if rows or not any(r.items for r in data.rows):
        if later:
            await db.merge(NextPicks(user_id=user_id, rows=rows, everyone=everyone, updated_at=utcnow()))
        else:
            await _show(db, user_id, rows, everyone)
        await db.commit()
    return {"kept": kept, "dropped": dropped}


async def _show(db: AsyncSession, user_id: int, rows: list[dict], everyone: bool) -> None:
    if everyone:
        await db.merge(SharedPicks(section="home", rows=rows, updated_at=utcnow()))
        await db.execute(delete(Picks).where(Picks.user_id == user_id))  # its own would hide the shared ones
    else:
        await db.merge(Picks(user_id=user_id, rows=rows, updated_at=utcnow()))


async def has_next(db: AsyncSession, user_id: int) -> bool:
    q = select(NextPicks.rows).where(NextPicks.user_id == user_id, NextPicks.updated_at > utcnow() - NEXT_MAX_AGE)
    return bool((await db.execute(q)).scalar_one_or_none())


async def use_next(db: AsyncSession, user_id: int) -> bool:
    """Shows the set that was ready. False when there is none. Doesn't commit."""
    if not await has_next(db, user_id):
        return False
    ready = await db.get(NextPicks, user_id, populate_existing=True)
    await _show(db, user_id, ready.rows, ready.everyone)
    await db.delete(ready)
    await db.flush()
    return True


async def import_moods(db: AsyncSession, user_id: int, data: MoodsIn) -> dict:
    """The same for the moods. A mood without a usable title keeps what it had."""
    rows, kept, dropped = await _check(db, user_id, data, repeats=True)
    if rows:
        before = {r["id"]: r for r in await _shared(db, "moods")}
        now = before | {r["id"]: r for r in rows}
        await db.merge(SharedPicks(section="moods", rows=[now[m] for m in MOODS if m in now], updated_at=utcnow()))
        await db.commit()
    return {"kept": kept, "dropped": dropped}


# ── showing ──────────────────────────────────────────────────────────────────
async def _shared(db: AsyncSession, section: str) -> list[dict]:
    p = await db.get(SharedPicks, section)
    return p.rows if p is not None and utcnow() - p.updated_at < MAX_AGE else []


async def current(db: AsyncSession, user_id: int) -> list[dict]:
    """This account's own picks, or else everyone's."""
    p = await db.get(Picks, user_id)
    own = p.rows if p is not None and utcnow() - p.updated_at < MAX_AGE else []
    return own or await _shared(db, "home")


async def _cards(db: AsyncSession, user_id: int, rows: list[dict], seen: set[str]) -> list[tuple[dict, list[Card]]]:
    """Each row with its cards, without what this account has watched or what has no good release yet."""
    ids = [i["itemId"] for r in rows for i in r["items"] if i["itemId"] not in seen]
    if not ids:
        return []
    cards = await catalog.cards_map(db, user_id, ids)
    return [
        (r, await availability.filter_cards(db, [cards[i["itemId"]] for i in r["items"] if i["itemId"] in cards]))
        for r in rows
    ]


async def home_rows(db: AsyncSession, user_id: int, seen: set[str]) -> list[tuple[str, str, list[Card]]]:
    """[(row id, title, cards)]"""
    found = await _cards(db, user_id, await current(db, user_id), seen)
    return [(r["id"], r["title"], cards) for r, cards in found]


async def moods(db: AsyncSession) -> list[str]:
    """The moods that have titles."""
    return [r["id"] for r in await _shared(db, "moods") if r["id"] in MOODS]


async def mood_cards(db: AsyncSession, user_id: int, mood: str) -> list[Card] | None:
    """None when there's nothing prepared for it."""
    rows = [r for r in await _shared(db, "moods") if r["id"] == mood]
    if not rows:
        return None
    found = await _cards(db, user_id, rows, await recs.seen_titles(db, user_id))
    return found[0][1] if found else []


async def reason_for(db: AsyncSession, user_id: int, item_id: str) -> str | None:
    rows = [*await current(db, user_id), *await _shared(db, "moods")]
    return next((i["reason"] for r in rows for i in r["items"] if i["itemId"] == item_id), None)


# ── what an agent gets to read ───────────────────────────────────────────────
def _key(item_id: str) -> str | None:
    try:
        i = parse_item_id(item_id)
    except ValueError:
        return None
    return f"m{i.tmdb_id}" if i.kind == "movie" else f"s{i.tmdb_id}"


def _title_key(t: Title) -> str:
    return f"{'m' if t.kind == 'movie' else 's'}{t.tmdb_id}"


async def export_viewing(db: AsyncSession, user_id: int) -> dict:
    """{"watched", "watchlist", "picks", "moods": {id: name}}: one entry per film or show, newest first. A show counts
    once; no episode counts, because agents read those as enthusiasm. `stopped`: taken off Continue watching since.
    Commits."""
    last: dict[str, object] = {}

    def add(key: str | None, at) -> None:
        if key:
            last[key] = max(last.get(key, at), at)

    q = select(Progress.item_id, Progress.updated_at, Progress.watched, Progress.position_ms)
    for item_id, at, done, pos in (await db.execute(q.where(Progress.user_id == user_id))).all():
        if done or pos > STARTED_MS:
            add(_key(item_id), at)
    for s in (await db.execute(select(TasteSeed).where(TasteSeed.user_id == user_id))).scalars():
        add(s.item_id, s.last_at)
    q = select(Dismissal.item_id, Dismissal.dismissed_at).where(Dismissal.user_id == user_id)
    gone = dict((await db.execute(q)).all())
    q = select(WatchlistEntry.item_id).where(WatchlistEntry.user_id == user_id)
    added = (await db.execute(q.order_by(WatchlistEntry.added_at.desc()))).scalars()
    listed = list(dict.fromkeys(k for raw in added if (k := _key(raw))))
    picked = [i["itemId"] for r in await current(db, user_id) for i in r["items"]]

    # Fetches what isn't stored yet: watch state from Plex arrives without titles
    await catalog.cards_map(db, user_id, [*last, *listed, *picked], enrich=False)
    await db.commit()
    wanted = {*last, *listed, *picked}
    titles: dict[str, Title] = {}
    for t in (await db.execute(select(Title).where(Title.tmdb_id.in_({int(k[1:]) for k in wanted})))).scalars():
        titles[_title_key(t)] = t

    def entry(key: str) -> dict:
        t = titles[key]
        return {
            "itemId": key,
            "kind": t.kind,
            "title": t.title,
            "year": t.year,
            "contentRating": t.content_rating,
            "genres": [g["name"] for g in t.genres or []],
        }

    return {
        "watched": [
            {**entry(k), "lastWatched": last[k].date().isoformat(), "stopped": k in gone and last[k] <= gone[k]}
            for k in sorted(last, key=lambda k: last[k], reverse=True)
            if k in titles
        ],
        "watchlist": [entry(k) for k in listed if k in titles],
        "picks": [entry(k) for k in picked if k in titles],
        "moods": MOODS,
    }
