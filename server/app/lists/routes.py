"""Lists from MDBList (docs/api.md §Lists)."""

from typing import Annotated

from fastapi import APIRouter, Depends, Path, Query, Response
from pydantic import Field
from sqlalchemy.ext.asyncio import AsyncSession

from app import ratelimit
from app.clients.mdblist import get_mdblist
from app.db import get_db
from app.deps import current_user
from app.lists import service
from app.lists.service import MAX_ITEMS, MAX_LISTS, PAGE_SIZE, ListInfo
from app.models import User
from app.schemas import ApiModel, Card, Paged

router = APIRouter(prefix="/v1/lists", tags=["lists"])

SEARCHES_PER_10_MIN = 40
ADDS_PER_HOUR = 30
ListId = Annotated[int, Path(ge=1, lt=10**10)]


class ListsOut(ApiModel):
    available: bool
    max: int = MAX_LISTS
    lists: list[ListInfo] = Field(default_factory=list)


class FoundOut(ApiModel):
    items: list[ListInfo]


class AddIn(ApiModel):
    list: str = Field(min_length=1, max_length=400)


class OrderIn(ApiModel):
    ids: list[int] = Field(max_length=100)


@router.get("", response_model=ListsOut)
async def mine(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    lists = [service.info_of(r) for r in await service.user_lists(db, user.id)]
    return ListsOut(available=get_mdblist().enabled, lists=lists)


@router.get("/search", response_model=FoundOut)
async def search(
    q: str = Query(default="", max_length=100), user: User = Depends(current_user), db: AsyncSession = Depends(get_db)
):
    ratelimit.hit("list-search", str(user.id), limit=SEARCHES_PER_10_MIN, window=600)
    added = {r.list_id for r in await service.user_lists(db, user.id)}
    found = await service.find(q)
    for i in found:
        i.added = i.id in added
    return FoundOut(items=found)


@router.post("", response_model=ListInfo)
async def add(body: AddIn, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    ratelimit.hit("list-add", str(user.id), limit=ADDS_PER_HOUR, window=3600)
    return await service.add(db, user.id, body.list)


@router.put("/order", status_code=204)
async def order(body: OrderIn, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    await service.reorder(db, user.id, body.ids)
    return Response(status_code=204)


@router.delete("/{list_id}", status_code=204)
async def remove(list_id: ListId, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    await service.remove(db, user.id, list_id)
    return Response(status_code=204)


@router.get("/{list_id}/items", response_model=Paged[Card])
async def items(
    list_id: ListId,
    page: int = Query(default=1, ge=1, le=MAX_ITEMS // PAGE_SIZE + 1),
    user: User = Depends(current_user),
    db: AsyncSession = Depends(get_db),
):
    cards, pages = await service.page(db, user.id, list_id, page)
    return Paged[Card](items=cards, page=page, total_pages=pages)
