"""MDBList lists on Home: finding and adding them, and their titles as cards.

What a list holds is stored once for everybody (`list_contents`), for 12 hours; an old copy is used while a new one is
fetched, and when MDBList doesn't answer. Cards need artwork, so titles we don't have yet are fetched from TMDB and
kept like any other title. Home never waits for any of this: it shows what's stored and the rest
happens in the background.
"""

import asyncio
import logging
import math
import re
import time
from collections.abc import Coroutine
from datetime import timedelta

from sqlalchemy import delete, func, select
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.catalog import service as svc
from app.clients.mdblist import MdblistError, get_mdblist
from app.db import sessionmaker
from app.deps import ProblemError
from app.ids import movie_id, parse_item_id, show_id
from app.lists.models import ListContents, UserList
from app.models import Title, utcnow
from app.schemas import ApiModel, Card

log = logging.getLogger("ftbtv.lists")

MAX_LISTS = 10  # per account
MAX_ITEMS = 500  # titles kept per list
MAX_RESULTS = 30
PAGE_SIZE = 40
ROW_LIMIT = 20
FRESH = timedelta(hours=12)
RETRY_AFTER = 1800.0  # after a failed fetch
ADD_WAIT = 8.0  # adding a list waits this long for the first posters
TMDB_AT_ONCE = 6
SEARCH_TTL, TOP_TTL = 3600.0, 12 * 3600.0
SEARCH_KEPT = 200

_clock = time.monotonic
_searches: dict[str, tuple[float, list["ListInfo"]]] = {}
_running: dict[str, asyncio.Task] = {}
_not_before: dict[str, float] = {}  # "list:<id>" / "m603" → when to try again


class ListInfo(ApiModel):
    id: int
    name: str
    owner: str | None = None
    items: int = 0
    media_type: str | None = None
    url: str | None = None
    added: bool = False


def reset_state() -> None:
    _searches.clear()
    _running.clear()
    _not_before.clear()


async def drain() -> None:
    """Tests: wait for the background work."""
    while _running:
        await asyncio.gather(*list(_running.values()), return_exceptions=True)


# ── what people type or paste ────────────────────────────────────────────────
_NAME = r"[A-Za-z0-9][A-Za-z0-9_.-]*"
_LINK = re.compile(rf"(?:https?://)?(?:www\.)?mdblist\.com/lists/({_NAME})/({_NAME})/?(?:[?#].*)?", re.IGNORECASE)
_ID = re.compile(r"[1-9][0-9]{0,9}")


def parse_ref(text: str) -> str:
    """A list's id or web address → what the API wants ("2194" or "user/slug"). The address itself is never opened."""
    text = text.strip()
    if _ID.fullmatch(text):
        return text
    if m := _LINK.fullmatch(text):
        return f"{m[1]}/{m[2]}"
    raise ProblemError(
        400, "validation", "Not an MDBList list", "Paste the list's address, like mdblist.com/lists/someone/a-list."
    )


def _clean(v, limit: int) -> str | None:
    return " ".join(str(v).split())[:limit].strip() or None if v else None


def _count(v) -> int:
    return v if isinstance(v, int) and 0 <= v < 10_000_000 else 0


def to_info(raw: dict) -> ListInfo | None:
    """None for lists that can't be shown: private ones (the server's key can read its owner's) and broken answers."""
    list_id = raw.get("id")
    if not isinstance(list_id, int) or not 0 < list_id < 10**10 or raw.get("private"):
        return None
    owner, slug = _clean(raw.get("user_name"), 64), _clean(raw.get("slug"), 160)
    linkable = owner and slug and re.fullmatch(_NAME, owner) and re.fullmatch(_NAME, slug)
    return ListInfo(
        id=list_id,
        name=_clean(raw.get("name"), 120) or f"List {list_id}",
        owner=owner,
        items=_count(raw.get("items")),
        media_type=raw.get("mediatype") if raw.get("mediatype") in ("movie", "show") else None,
        url=f"https://mdblist.com/lists/{owner}/{slug}" if linkable else None,
    )


def _problem(e: MdblistError) -> ProblemError:
    if e.code == "DISABLED":
        return ProblemError(
            503,
            "lists_unavailable",
            "Lists aren't set up",
            "Lists need an MDBList key on this server (MDBLIST_API_KEY).",
        )
    if e.code in ("DAILY_CAP", "RATE_LIMITED"):
        return ProblemError(
            503,
            "lists_unavailable",
            "Lists are paused",
            "This server has used up today's MDBList requests. Try tomorrow.",
        )
    log.warning("MDBList failed: %s", e.code)
    return ProblemError(502, "upstream_error", "MDBList isn't answering", "MDBList isn't answering. Try again shortly.")


# ── finding lists ────────────────────────────────────────────────────────────
async def find(query: str) -> list[ListInfo]:
    """Public lists whose name matches; the most popular ones for an empty query."""
    key = " ".join(query.lower().split())
    hit = _searches.get(key)
    if hit and hit[0] > _clock():
        return [i.model_copy() for i in hit[1]]
    try:
        raw = await (get_mdblist().search_lists(key) if key else get_mdblist().top_lists())
    except MdblistError as e:
        if hit:
            return [i.model_copy() for i in hit[1]]
        raise _problem(e) from None
    found = [i for r in raw if (i := to_info(r)) and i.items][:MAX_RESULTS]
    if len(_searches) >= SEARCH_KEPT:
        for old in sorted(_searches, key=lambda k: _searches[k][0])[: SEARCH_KEPT // 4]:
            _searches.pop(old)
    _searches[key] = (_clock() + (SEARCH_TTL if key else TOP_TTL), found)
    return [i.model_copy() for i in found]


# ── somebody's lists ─────────────────────────────────────────────────────────
async def user_lists(db: AsyncSession, user_id: int) -> list[UserList]:
    q = select(UserList).where(UserList.user_id == user_id).order_by(UserList.position, UserList.added_at)
    return list((await db.execute(q)).scalars())


def info_of(row: UserList) -> ListInfo:
    url = f"https://mdblist.com/lists/{row.owner}/{row.slug}" if row.owner and row.slug else None
    return ListInfo(
        id=row.list_id, name=row.name, owner=row.owner, items=row.items, media_type=row.media_type, url=url, added=True
    )


async def add(db: AsyncSession, user_id: int, text: str) -> ListInfo:
    """Commits. Adding a list twice gives the one that's there."""
    ref = parse_ref(text)
    mine = await user_lists(db, user_id)
    for row in mine:
        if ref == str(row.list_id) or ref.lower() == f"{row.owner}/{row.slug}".lower():
            return info_of(row)
    if len(mine) >= MAX_LISTS:
        raise ProblemError(409, "validation", "Too many lists", f"You can have {MAX_LISTS} lists. Remove one first.")
    await db.rollback()  # nothing held while MDBList and TMDB are asked
    try:
        raw = await get_mdblist().get_list(ref)
        info = to_info(raw) if raw else None
        if info is None:
            raise ProblemError(404, "not_found", "List not found", "MDBList has no public list there.")
        ids = await _contents(info.id)
    except MdblistError as e:
        raise _problem(e) from None
    if not ids:
        raise ProblemError(404, "not_found", "Nothing in this list", "This list has no movies or shows.")
    slug = info.url.rsplit("/", 1)[1] if info.url else None
    values = {"name": info.name, "owner": info.owner, "slug": slug, "media_type": info.media_type, "items": info.items}
    last = select(func.coalesce(func.max(UserList.position), -1) + 1).where(UserList.user_id == user_id)
    stmt = sqlite_insert(UserList).values(
        user_id=user_id, list_id=info.id, position=last.scalar_subquery(), added_at=utcnow(), **values
    )
    await db.execute(stmt.on_conflict_do_nothing())
    await db.commit()
    warm = _start(f"warm:{info.id}", _warm(ids[:ROW_LIMIT]))
    if warm is not None:
        await asyncio.wait({warm}, timeout=ADD_WAIT)  # then Home has the row at once; else it follows by itself
    info.added = True
    return info


async def remove(db: AsyncSession, user_id: int, list_id: int) -> None:
    await db.execute(delete(UserList).where(UserList.user_id == user_id, UserList.list_id == list_id))
    used = (await db.execute(select(UserList.user_id).where(UserList.list_id == list_id).limit(1))).first()
    if used is None:
        await db.execute(delete(ListContents).where(ListContents.list_id == list_id))
    await db.commit()


async def reorder(db: AsyncSession, user_id: int, ids: list[int]) -> None:
    """Lists that aren't mentioned (added on another device meanwhile) keep their order after the others."""
    rank = {list_id: n for n, list_id in reversed(list(enumerate(ids)))}
    rows = sorted(await user_lists(db, user_id), key=lambda r: rank.get(r.list_id, len(ids)))
    for n, row in enumerate(rows):
        row.position = n
    await db.commit()


# ── contents ─────────────────────────────────────────────────────────────────
def item_ids(raw: list[dict]) -> list[str]:
    """Movies and shows with a TMDB id, in order, no adult titles, no duplicates."""
    out: dict[str, None] = {}
    for r in raw:
        ids = r.get("ids") if isinstance(r.get("ids"), dict) else {}
        tmdb = ids.get("tmdb")
        if r.get("adult") or not isinstance(tmdb, int) or not 0 < tmdb < 10**9:
            continue
        if r.get("mediatype") in ("movie", "show"):
            out[movie_id(tmdb) if r["mediatype"] == "movie" else show_id(tmdb)] = None
    return list(out)[:MAX_ITEMS]


async def _stored(db: AsyncSession, list_id: int) -> ListContents | None:
    return await db.get(ListContents, list_id)


async def _fetch(list_id: int) -> list[str] | None:
    """Ask MDBList and store the answer. None when the list is gone (what we have is kept)."""
    raw = await get_mdblist().list_items(list_id, MAX_ITEMS)
    if raw is None:
        return None
    ids = item_ids(raw)
    async with sessionmaker()() as db:
        stmt = sqlite_insert(ListContents).values(list_id=list_id, items=ids, fetched_at=utcnow())
        new = stmt.excluded
        await db.execute(
            stmt.on_conflict_do_update(
                index_elements=["list_id"], set_={"items": new["items"], "fetched_at": new.fetched_at}
            )
        )
        await db.commit()
    return ids


async def _contents(list_id: int) -> list[str]:
    """What's in a list, asking MDBList if we don't know or it's old. Raises MdblistError only when we have nothing."""
    async with sessionmaker()() as db:
        have = await _stored(db, list_id)
    if have is not None and utcnow() - have.fetched_at < FRESH:
        return have.items
    try:
        ids = await _fetch(list_id)
    except MdblistError:
        if have is None:
            raise
        return have.items
    return ids if ids is not None else (have.items if have else [])


def _start(key: str, work: Coroutine) -> asyncio.Task | None:
    """Run in the background, once per key at a time."""
    if key in _running:
        work.close()
        return _running[key]
    task = asyncio.ensure_future(work)
    _running[key] = task
    task.add_done_callback(lambda _t: _running.pop(key, None))
    return task


def _waiting(key: str) -> bool:
    return _not_before.get(key, 0) > _clock()


def _wait(key: str, seconds: float) -> None:
    if len(_not_before) > 5000:
        for k in [k for k, at in _not_before.items() if at <= _clock()] or list(_not_before)[:2500]:
            _not_before.pop(k)
    _not_before[key] = _clock() + seconds


async def _refresh(list_id: int) -> None:
    try:
        ids = await _fetch(list_id)
        if ids is None:
            _wait(f"list:{list_id}", FRESH.total_seconds())
            return
        await _warm(ids[:ROW_LIMIT])
    except MdblistError as e:
        _wait(f"list:{list_id}", RETRY_AFTER)
        log.info("list %s not refreshed: %s", list_id, e.code)
    except Exception as e:  # noqa: BLE001
        _wait(f"list:{list_id}", RETRY_AFTER)
        log.warning("list %s not refreshed: %s", list_id, type(e).__name__)


async def _warm(ids: list[str]) -> None:
    """Store the titles we don't have yet, a few TMDB requests at a time."""
    try:
        async with sessionmaker()() as db:
            have = await _titles(db, ids)
        missing = [i for i in ids if i not in have and not _waiting(i)]
        if not missing:
            return
        gate = asyncio.Semaphore(TMDB_AT_ONCE)

        async def fetch(raw: str) -> str | None:
            item = parse_item_id(raw)
            async with gate:
                try:
                    await svc.fetch_title_body(item.kind, item.tmdb_id)
                    return raw
                except ProblemError as e:
                    _wait(raw, FRESH.total_seconds() if e.status == 404 else RETRY_AFTER)
                    return None

        ready = [i for i in await asyncio.gather(*map(fetch, missing)) if i]
        async with sessionmaker()() as db:  # the answers are in memory now: one short write
            for raw in ready:
                await svc.ensure_title(db, parse_item_id(raw))
            await db.commit()
    except Exception as e:  # noqa: BLE001
        log.warning("list titles not stored: %s", type(e).__name__)


async def _titles(db: AsyncSession, ids: list[str]) -> dict[str, Title]:
    tmdb = {parse_item_id(i).tmdb_id for i in ids}
    if not tmdb:
        return {}
    wanted, out = set(ids), {}
    for t in (await db.execute(select(Title).where(Title.tmdb_id.in_(tmdb)))).scalars():
        key = movie_id(t.tmdb_id) if t.kind == "movie" else show_id(t.tmdb_id)
        if key in wanted:
            out[key] = t
    return out


# ── cards ────────────────────────────────────────────────────────────────────
async def home_rows(db: AsyncSession, user_id: int) -> list[tuple[int, str, list[Card]]]:
    """(list id, name, cards) for each of the user's lists. Only from what's stored: no request is made here, so a slow
    MDBList can't hold up Home. Watched titles stay in (marked): the user chose the list."""
    mine = await user_lists(db, user_id)
    if not mine or not get_mdblist().enabled:
        return []
    ids = [r.list_id for r in mine]
    stored = {
        c.list_id: c for c in (await db.execute(select(ListContents).where(ListContents.list_id.in_(ids)))).scalars()
    }
    firsts = {i: stored[i].items[: ROW_LIMIT * 2] for i in ids if i in stored}
    titles = await _titles(db, [x for items in firsts.values() for x in items])
    out = []
    for row in mine:
        have = stored.get(row.list_id)
        if (have is None or utcnow() - have.fetched_at >= FRESH) and not _waiting(f"list:{row.list_id}"):
            _start(f"list:{row.list_id}", _refresh(row.list_id))
        elif any(i not in titles and not _waiting(i) for i in firsts.get(row.list_id, [])[:ROW_LIMIT]):
            _start(f"warm:{row.list_id}", _warm(firsts[row.list_id][:ROW_LIMIT]))
        cards = [svc.title_card(titles[i]) for i in firsts.get(row.list_id, []) if i in titles][:ROW_LIMIT]
        if cards:
            out.append((row.list_id, row.name, cards))
    await svc.enrich_cards(db, user_id, [c for _, _, cards in out for c in cards])
    return out


async def page(db: AsyncSession, user_id: int, list_id: int, number: int) -> tuple[list[Card], int]:
    """One page of a list the user has added, and the number of pages."""
    if await db.get(UserList, (user_id, list_id)) is None:
        raise ProblemError(404, "not_found", "List not found", "This list isn't on your Home any more.")
    await db.rollback()
    try:
        ids = await _contents(list_id)
    except MdblistError as e:
        raise _problem(e) from None
    here = ids[(number - 1) * PAGE_SIZE : number * PAGE_SIZE]
    await _warm(here)
    titles = await _titles(db, here)
    cards = [svc.title_card(titles[i]) for i in here if i in titles]
    await svc.enrich_cards(db, user_id, cards)
    return cards, math.ceil(len(ids) / PAGE_SIZE)
