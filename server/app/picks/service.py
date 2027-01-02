"""Rows on Home chosen outside ftbtv. An agent reads what somebody has watched (`ftbtv export-viewing`), chooses titles
however it likes, and hands them back (`ftbtv import-picks`):

  {"minRating": 65,                                    optional, %
   "rows": [{"id": "for-you", "title": "Picked for you", "limit": 12,
             "items": [{"kind": "movie", "title": "Arrival", "year": 2016, "reason": "Because you liked Dune."},
                       {"itemId": "s1396", "reason": "…"}]}]}

Nothing in the file is trusted: each title must exist on TMDB, and what's watched, on the watchlist, rated too low or
listed twice is dropped. An import replaces all of that account's picks. Picks disappear from Home once watched, and
altogether after MAX_AGE, so an agent that stopped running doesn't leave Christmas films up until spring."""

import re
import unicodedata
from datetime import timedelta
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition import availability
from app.catalog import ratings, recs
from app.catalog import service as catalog
from app.clients.tmdb import get_tmdb
from app.deps import ProblemError
from app.ids import ItemId, parse_item_id
from app.models import Dismissal, Progress, TasteSeed, Title, WatchlistEntry, utcnow
from app.picks.models import Picks
from app.schemas import Card, Ratings

MAX_AGE = timedelta(days=30)
MAX_ROWS = 5
MAX_ITEMS = 40  # per row in the file; at most ROW_MAX are kept
ROW_MAX = 20
STARTED_MS = 5 * 60_000  # the same five minutes as recs.seen_titles
RATINGS_TIMEOUT = 15.0  # nobody is waiting for an import
SEARCH_TTL = timedelta(days=1)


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


async def import_picks(db: AsyncSession, user_id: int, data: PicksIn, *, add: bool = False) -> dict:
    """Checks and stores picks, and returns {"kept": [...], "dropped": [...]} for the agent's own records. Commits after
    each title, so the running server never waits for the database while this waits for the internet. If nothing
    passes, the picks from last time stay; a file without items clears them. With `add`, rows with other ids stay too,
    below the new ones and for as long as they would have."""
    seen = await recs.seen_titles(db, user_id)
    q = select(WatchlistEntry.item_id).where(WatchlistEntry.user_id == user_id)
    watchlist = set((await db.execute(q)).scalars())
    replaced = {r.id for r in data.rows}
    used = {i["itemId"] for r in await current(db, user_id) if add and r["id"] not in replaced for i in r["items"]}
    kept: list[dict] = []
    dropped: list[dict] = []
    rows: list[dict] = []
    for row in data.rows:
        items: list[dict] = []
        for p in row.items:
            if len(items) >= row.limit:
                break  # the rest are spares
            label = {"row": row.id, "itemId": p.item_id, "title": p.title, "year": p.year}

            def drop(why: str, label: dict = label) -> None:
                dropped.append({**label, "why": why})

            try:
                item = await resolve(p)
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
    if rows or not any(r.items for r in data.rows):
        stored = await db.get(Picks, user_id, populate_existing=True)
        others = [r for r in await current(db, user_id) if r["id"] not in replaced] if add else []
        rows = (rows + others)[:MAX_ROWS]
        if stored is None:
            db.add(Picks(user_id=user_id, rows=rows, updated_at=utcnow()))
        else:
            stored.rows, stored.updated_at = rows, stored.updated_at if others else utcnow()
        await db.commit()
    return {"kept": kept, "dropped": dropped}


# ── showing ──────────────────────────────────────────────────────────────────
async def current(db: AsyncSession, user_id: int) -> list[dict]:
    p = await db.get(Picks, user_id)
    return p.rows if p is not None and utcnow() - p.updated_at < MAX_AGE else []


async def home_rows(db: AsyncSession, user_id: int, seen: set[str]) -> list[tuple[str, str, list[Card]]]:
    """[(row id, title, cards)] without what's been watched since, or has no good release yet."""
    rows = await current(db, user_id)
    ids = [i["itemId"] for r in rows for i in r["items"] if i["itemId"] not in seen]
    if not ids:
        return []
    cards = await catalog.cards_map(db, user_id, ids)
    return [
        (
            r["id"],
            r["title"],
            await availability.filter_cards(db, [cards[i["itemId"]] for i in r["items"] if i["itemId"] in cards]),
        )
        for r in rows
    ]


async def reason_for(db: AsyncSession, user_id: int, item_id: str) -> str | None:
    return next((i["reason"] for r in await current(db, user_id) for i in r["items"] if i["itemId"] == item_id), None)


# ── what an agent gets to read ───────────────────────────────────────────────
def _key(item_id: str) -> str | None:
    try:
        i = parse_item_id(item_id)
    except ValueError:
        return None
    return f"m{i.tmdb_id}" if i.kind == "movie" else f"s{i.tmdb_id}"


async def export_viewing(db: AsyncSession, user_id: int) -> dict:
    """{"watched", "watchlist", "picks"}: one entry per film or show, newest first. A show counts once; no episode
    counts, because agents read those as enthusiasm. `stopped`: taken off Continue watching since. Commits."""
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
        titles[f"{'m' if t.kind == 'movie' else 's'}{t.tmdb_id}"] = t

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
    }
