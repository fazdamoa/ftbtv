"""Shared request dependencies and the problem+json error type.

`current_user` is the only way routes get the caller. In tests and local development `DEV_AUTH_BYPASS=true` plus the
header `X-Dev-User: <id>` works too (config.check_startup refuses it on a public server)."""

from dataclasses import dataclass

from fastapi import Depends, Header, Request
from fastapi.responses import JSONResponse
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import get_settings
from app.db import get_db
from app.models import User


class ProblemError(Exception):
    """Raise anywhere in a request to return application/problem+json (docs/api.md §Conventions)."""

    def __init__(self, status: int, type_: str, title: str, detail: str | None = None, headers=None):
        self.status, self.type, self.title, self.detail, self.headers = status, type_, title, detail, headers


async def problem_handler(_request: Request, exc: ProblemError) -> JSONResponse:
    body = {"type": exc.type, "title": exc.title, "status": exc.status}
    if exc.detail:
        body["detail"] = exc.detail
    return JSONResponse(body, status_code=exc.status, media_type="application/problem+json", headers=exc.headers)


@dataclass(slots=True)
class Caller:
    user: User
    session_id: str | None  # None only under dev bypass


async def _user_from_bearer(db: AsyncSession, token: str) -> Caller:
    """Verifies the JWT and that the session isn't revoked nor the user disabled (cached ≤ 30 s)."""
    from app.auth.service import caller_from_access_token  # late import: auth.service imports this module

    return await caller_from_access_token(db, token)


async def current_caller(
    db: AsyncSession = Depends(get_db),
    authorization: str | None = Header(default=None),
    x_dev_user: str | None = Header(default=None),
) -> Caller:
    if x_dev_user and get_settings().dev_auth_bypass:
        user = await db.get(User, int(x_dev_user))
        if user is None:
            raise ProblemError(401, "unauthorized", "Unknown dev user")
        return Caller(user=user, session_id=None)
    if not authorization or not authorization.lower().startswith("bearer "):
        raise ProblemError(401, "unauthorized", "Missing bearer token")
    return await _user_from_bearer(db, authorization.split(" ", 1)[1].strip())


async def current_user(caller: Caller = Depends(current_caller)) -> User:
    return caller.user


async def admin_user(user: User = Depends(current_user)) -> User:
    if not user.is_admin:
        raise ProblemError(403, "forbidden", "Admin only")
    return user
