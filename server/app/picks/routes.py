"""What do you feel like watching? (docs/api.md §Moods)"""

from fastapi import APIRouter, Depends, Path
from sqlalchemy.ext.asyncio import AsyncSession

from app.db import get_db
from app.deps import ProblemError, current_user
from app.models import User
from app.picks import service
from app.schemas import ApiModel, Card

router = APIRouter(prefix="/v1/moods", tags=["moods"])


class MoodOut(ApiModel):
    id: str
    name: str


class MoodsOut(ApiModel):
    moods: list[MoodOut]


class MoodItemsOut(MoodOut):
    items: list[Card]


@router.get("", response_model=MoodsOut)
async def moods(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    return MoodsOut(moods=[MoodOut(id=m, name=service.MOODS[m]) for m in await service.moods(db)])


@router.get("/{mood}", response_model=MoodItemsOut)
async def mood(mood: str = Path(max_length=40), user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    cards = await service.mood_cards(db, user.id, mood)
    await db.commit()
    if cards is None:
        raise ProblemError(404, "not_found", "Not found", "There's nothing prepared for this.")
    return MoodItemsOut(id=mood, name=service.MOODS[mood], items=cards)
