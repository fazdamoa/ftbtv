"""docs/api.md §Subtitles."""

from fastapi import APIRouter, Depends
from fastapi.responses import Response
from pydantic import Field
from sqlalchemy.ext.asyncio import AsyncSession

from app.db import get_db
from app.deps import ProblemError, current_user
from app.ids import parse_item_id
from app.models import User
from app.schemas import ApiModel, SubtitleFile, SubtitleResult
from app.subtitles import service, tokens

router = APIRouter()


class StatusOut(ApiModel):
    enabled: bool
    downloads_remaining: int | None = None


class SearchIn(ApiModel):
    item_id: str
    play_session_id: str | None = None
    languages: list[str] = Field(default_factory=list)


class SearchOut(ApiModel):
    results: list[SubtitleResult]


class FetchIn(ApiModel):
    subtitle_id: str
    item_id: str | None = None


def _item(raw: str):
    try:
        return parse_item_id(raw)
    except ValueError:
        raise ProblemError(400, "validation", "Invalid itemId", raw[:80]) from None


@router.get("/v1/subtitles/status", response_model=StatusOut)
async def status(_user: User = Depends(current_user)):
    s = await service.status()
    return StatusOut(enabled=s["enabled"], downloads_remaining=s["downloadsRemaining"])


@router.post("/v1/subtitles/search", response_model=SearchOut)
async def search(body: SearchIn, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    service.require_enabled()
    results = await service.search(db, user.id, _item(body.item_id), body.play_session_id, body.languages)
    await db.commit()  # cached moviehash
    return SearchOut(results=results)


@router.post("/v1/subtitles/fetch", response_model=SubtitleFile)
async def fetch(body: FetchIn, user: User = Depends(current_user)):
    service.require_enabled()
    if body.item_id:
        _item(body.item_id)
    return await service.fetch(user.id, body.subtitle_id)


@router.api_route("/sub/{token}", methods=["GET", "HEAD"], include_in_schema=False)
async def serve(token: str, db: AsyncSession = Depends(get_db)):
    try:
        claims = tokens.verify(token)
    except tokens.SubTokenError as e:
        if e.expired:
            raise ProblemError(410, "expired_token", "Subtitle link expired", "Fetch the subtitle again.") from None
        raise ProblemError(401, "unauthorized", "Invalid subtitle token") from None
    user = await db.get(User, claims.user_id)
    if user is None or user.disabled:
        raise ProblemError(401, "unauthorized", "Invalid subtitle token")
    path = service.file_path(claims.file_id)
    if not path.is_file():
        raise ProblemError(404, "not_found", "Subtitle not found", "Fetch the subtitle again.")
    return Response(
        content=path.read_bytes(),
        media_type="application/x-subrip; charset=utf-8",
        headers={"Cache-Control": "private, max-age=86400"},
    )
