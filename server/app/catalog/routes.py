"""Catalog routes (docs/api.md §Catalog)."""

import asyncio
import math
from datetime import timedelta

from fastapi import APIRouter, Depends, Path, Query, Response
from sqlalchemy import delete, func, select
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition import availability
from app.catalog import people, views
from app.catalog import service as svc
from app.catalog.views import GenresOut, HomeOut, MyListOut, SeasonOut
from app.db import get_db
from app.deps import ProblemError, current_user
from app.ids import MAX_NUMBER
from app.models import Dismissal, Follow, Title, User, WatchlistEntry, utcnow
from app.schemas import Card, ItemDetail, Paged, PersonDetail

router = APIRouter(prefix="/v1", tags=["catalog"])

PAGE_SIZE = 40


def _page(page: int, *, tmdb: bool = False) -> int:
    last = views.TMDB_MAX_PAGE if tmdb else 100_000
    if not 1 <= page <= last:
        raise ProblemError(400, "validation", "Invalid page", f"page must be 1..{last}")
    return page


@router.get("/home", response_model=HomeOut)
async def home(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    return await views.build_home(db, user)


@router.get("/mylist", response_model=MyListOut)
async def my_list(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    return await views.build_my_list(db, user)


@router.get("/browse/{kind}", response_model=Paged[Card])
async def browse(
    kind: str,
    sort: str = "popular",
    genre: int | None = Query(default=None, ge=1, le=1_000_000),
    page: int = 1,
    user: User = Depends(current_user),
    db: AsyncSession = Depends(get_db),
):
    if kind not in ("movie", "show"):
        raise ProblemError(404, "not_found", "Unknown kind", kind)
    if sort not in views.BROWSE_SORTS:
        raise ProblemError(400, "validation", "Invalid sort", f"sort must be one of {', '.join(views.BROWSE_SORTS)}")
    path, params, ttl, keep = views.browse_query(kind, sort, genre, _page(page, tmdb=True))
    cards, total = await views.tmdb_cards(path, "movie" if kind == "movie" else "tv", ttl=ttl, keep=keep, **params)
    await svc.enrich_cards(db, user.id, cards)
    cards = await availability.filter_cards(db, cards)  # no good release → left out (pages may be shorter)
    return Paged[Card](items=cards, page=page, total_pages=total)


@router.get("/genres", response_model=GenresOut)
async def genres(user: User = Depends(current_user)):
    from app.clients.tmdb import get_tmdb, tmdb_problem

    try:
        m, t = await asyncio.gather(
            get_tmdb().get("/genre/movie/list", ttl=timedelta(days=7)),
            get_tmdb().get("/genre/tv/list", ttl=timedelta(days=7)),
        )
    except Exception as e:  # noqa: BLE001
        raise tmdb_problem(e) from None
    return GenresOut(movie=m.get("genres") or [], show=t.get("genres") or [])


@router.get("/search", response_model=Paged[Card])
async def search(q: str = "", page: int = 1, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    q = q.strip()
    if not q:
        return Paged[Card](items=[], page=1, total_pages=0)
    cards, total = await views.tmdb_cards(
        "/search/multi", "movie", query=q, page=_page(page, tmdb=True), include_adult="false"
    )
    await svc.enrich_cards(db, user.id, cards)
    return Paged[Card](items=cards, page=page, total_pages=total)


@router.get("/library", response_model=Paged[Card])
async def library(
    kind: str | None = None,
    sort: str = "added",
    page: int = 1,
    user: User = Depends(current_user),
    db: AsyncSession = Depends(get_db),
):
    if kind not in (None, "movie", "show"):
        raise ProblemError(400, "validation", "Invalid kind", "kind must be movie or show")
    orders = {
        "added": (Title.library_added_at.desc(), Title.id.desc()),
        "title": (func.lower(Title.title).asc(), Title.id.asc()),
        "year": (Title.year.is_(None), Title.year.desc(), func.lower(Title.title).asc()),
    }
    if sort not in orders:
        raise ProblemError(400, "validation", "Invalid sort", "sort must be added, title or year")
    _page(page)
    where = [Title.library_added_at.isnot(None)]
    if kind:
        where.append(Title.kind == kind)
    total = (await db.execute(select(func.count()).select_from(Title).where(*where))).scalar_one()
    stmt = select(Title).where(*where).order_by(*orders[sort]).offset((page - 1) * PAGE_SIZE).limit(PAGE_SIZE)
    cards = [svc.title_card(t) for t in (await db.execute(stmt)).scalars()]
    await svc.enrich_cards(db, user.id, cards)
    return Paged[Card](items=cards, page=page, total_pages=math.ceil(total / PAGE_SIZE))


@router.get("/items/{item_id}", response_model=ItemDetail)
async def item(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    out = await views.item_detail(db, user.id, svc.parse_id(item_id))
    await db.commit()
    return out


@router.get("/items/{item_id}/seasons/{number}", response_model=SeasonOut)
async def season(
    item_id: str,
    number: int = Path(ge=0, le=MAX_NUMBER),
    user: User = Depends(current_user),
    db: AsyncSession = Depends(get_db),
):
    out = await views.season_detail(db, user.id, svc.parse_id(item_id), number)
    await db.commit()
    return out


@router.get("/people/{person_id}", response_model=PersonDetail)
async def person(person_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    out = await people.person_detail(person_id)
    await svc.enrich_cards(db, user.id, out.credits)
    await db.commit()
    return out


async def _wanted_again(db: AsyncSession, user_id: int, key: str) -> None:
    """Following a show or putting a title on the watchlist undoes an earlier "stop watching"."""
    await db.execute(delete(Dismissal).where(Dismissal.user_id == user_id, Dismissal.item_id == key))


# ── watchlist ────────────────────────────────────────────────────────────────
@router.get("/watchlist", response_model=Paged[Card])
async def watchlist(page: int = 1, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    _page(page)
    where = WatchlistEntry.user_id == user.id
    total = (await db.execute(select(func.count()).select_from(WatchlistEntry).where(where))).scalar_one()
    stmt = (
        select(WatchlistEntry.item_id)
        .where(where)
        .order_by(WatchlistEntry.added_at.desc())
        .offset((page - 1) * PAGE_SIZE)
        .limit(PAGE_SIZE)
    )
    ids = [r[0] for r in (await db.execute(stmt)).all()]
    cards = await svc.cards_for(db, user.id, ids)
    await db.commit()
    return Paged[Card](items=cards, page=page, total_pages=math.ceil(total / PAGE_SIZE))


@router.put("/watchlist/{item_id}", status_code=204)
async def watchlist_add(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    item = svc.parse_id(item_id)
    if item.kind == "season":
        raise ProblemError(400, "validation", "Seasons can't be added to the watchlist", item_id)
    if item.kind == "episode":
        await svc.ensure_episode(db, item)
    else:
        await svc.ensure_title(db, item)
    stmt = sqlite_insert(WatchlistEntry).values(user_id=user.id, item_id=str(item), added_at=utcnow())
    await db.execute(stmt.on_conflict_do_nothing())
    await _wanted_again(db, user.id, f"{'m' if item.kind == 'movie' else 's'}{item.tmdb_id}")
    await db.commit()
    return Response(status_code=204)


@router.delete("/watchlist/{item_id}", status_code=204)
async def watchlist_remove(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    item = svc.parse_id(item_id)
    await db.execute(
        delete(WatchlistEntry).where(WatchlistEntry.user_id == user.id, WatchlistEntry.item_id == str(item))
    )
    await db.commit()
    return Response(status_code=204)


# ── follows ──────────────────────────────────────────────────────────────────
def _show_item(raw: str):
    item = svc.parse_id(raw)
    if item.kind != "show":
        raise ProblemError(400, "validation", "Only shows can be followed", raw)
    return item


@router.get("/follows", response_model=list[Card])
async def follows(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    stmt = (
        select(Title)
        .join(Follow, Follow.title_id == Title.id)
        .where(Follow.user_id == user.id)
        .order_by(Follow.added_at.desc())
    )
    cards = [svc.title_card(t) for t in (await db.execute(stmt)).scalars()]
    await svc.enrich_cards(db, user.id, cards)
    return cards


@router.put("/follows/{item_id}", status_code=204)
async def follow(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    title = await svc.ensure_title(db, _show_item(item_id))
    stmt = sqlite_insert(Follow).values(user_id=user.id, title_id=title.id, added_at=utcnow())
    await db.execute(stmt.on_conflict_do_nothing())
    await _wanted_again(db, user.id, f"s{title.tmdb_id}")
    await db.commit()
    return Response(status_code=204)


@router.delete("/follows/{item_id}", status_code=204)
async def unfollow(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    item = _show_item(item_id)
    title = await svc.get_title(db, "show", item.tmdb_id)
    if title is not None:
        await db.execute(delete(Follow).where(Follow.user_id == user.id, Follow.title_id == title.id))
        await db.commit()
    return Response(status_code=204)
