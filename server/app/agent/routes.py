"""Asking an agent outside ftbtv for something (docs/api.md §Agent)."""

from fastapi import APIRouter, Depends
from pydantic import Field
from sqlalchemy.ext.asyncio import AsyncSession

from app.agent import service
from app.agent.models import AgentRequest
from app.db import get_db
from app.deps import current_user
from app.models import User
from app.schemas import ApiModel

router = APIRouter(prefix="/v1/agent", tags=["agent"])


class RequestOut(ApiModel):
    id: int
    action: str
    mood: str | None = None
    status: str
    message: str | None = None


class MoodOut(ApiModel):
    id: str
    name: str


class AgentOut(ApiModel):
    actions: list[str]
    moods: list[MoodOut]
    requests: list[RequestOut]


class AskIn(ApiModel):
    action: service.Action
    mood: str | None = Field(default=None, max_length=40)


def _out(r: AgentRequest) -> RequestOut:
    return RequestOut(id=r.id, action=r.action, mood=r.mood, status=r.status, message=r.message)


@router.get("", response_model=AgentOut)
async def state(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    actions, requests = await service.state(db, user.id)
    moods = [MoodOut(id=i, name=name) for i, name in service.MOODS.items()] if "mood-picks" in actions else []
    return AgentOut(actions=actions, moods=moods, requests=[_out(r) for r in requests])


@router.post("/requests", response_model=RequestOut, status_code=202)
async def ask(body: AskIn, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    return _out(await service.ask(db, user.id, body.action, body.mood))
