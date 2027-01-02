"""Asking an agent outside ftbtv for something (docs/api.md §Agent)."""

from fastapi import APIRouter, Depends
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
    status: str
    message: str | None = None


class AgentOut(ApiModel):
    actions: list[str]
    requests: list[RequestOut]


class AskIn(ApiModel):
    action: service.Action


def _out(r: AgentRequest) -> RequestOut:
    return RequestOut(id=r.id, action=r.action, status=r.status, message=r.message)


@router.get("", response_model=AgentOut)
async def state(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    actions, requests = await service.state(db, user.id)
    return AgentOut(actions=actions, requests=[_out(r) for r in requests])


@router.post("/requests", response_model=RequestOut, status_code=202)
async def ask(body: AskIn, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    return _out(await service.ask(db, user.id, body.action))
