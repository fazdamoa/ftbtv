"""docs/api.md §Auth. The /link and /join HTML pages live in app/auth/link.py and join.py and are included here."""

from typing import Literal

from fastapi import APIRouter, Depends, Path, Request, Response
from pydantic import Field
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app import ratelimit
from app.auth import service
from app.auth.join import router as join_router
from app.auth.link import router as link_router
from app.db import get_db
from app.deps import Caller, ProblemError, admin_user, current_caller, current_user
from app.models import Session, User
from app.schemas import ApiModel, UserOut

router = APIRouter()
router.include_router(link_router)
router.include_router(join_router)

DeviceKind = Literal["phone", "tv", "tablet", "web"]


class RegisterIn(ApiModel):
    invite_code: str = Field(max_length=64)
    username: str = Field(max_length=64)
    password: str = Field(max_length=1024)
    device_name: str = Field(default="Unknown device", max_length=128)
    device_kind: DeviceKind = "phone"


class LoginIn(ApiModel):
    username: str = Field(max_length=64)
    password: str = Field(max_length=1024)
    device_name: str = Field(default="Unknown device", max_length=128)
    device_kind: DeviceKind = "phone"


class RefreshIn(ApiModel):
    refresh_token: str = Field(max_length=256)


class DeviceStartIn(ApiModel):
    device_name: str = Field(default="TV", max_length=128)


class DevicePollIn(ApiModel):
    device_code: str = Field(max_length=256)


class DeviceApproveIn(ApiModel):
    user_code: str = Field(max_length=32)


class PasswordIn(ApiModel):
    current_password: str = Field(max_length=1024)
    new_password: str = Field(max_length=1024)


class SessionOut(ApiModel):
    session_id: str
    device_name: str
    device_kind: str
    created_at: str
    last_seen_at: str
    current: bool


class InviteIn(ApiModel):
    expires_in_days: int = Field(default=7, ge=1, le=365)


class InviteOut(ApiModel):
    code: str
    expires_at: str


class AdminUserOut(UserOut):
    created_at: str
    last_seen_at: str | None = None
    disabled: bool


class AdminUserPatch(ApiModel):
    disabled: bool | None = None
    is_admin: bool | None = None


# ── tokens ──────────────────────────────────────────────────────────────────
@router.post("/v1/auth/register")
async def register(body: RegisterIn, request: Request, db: AsyncSession = Depends(get_db)):
    ratelimit.hit("register", service.client_ip(request), limit=10, window=3600)
    return await service.register(
        db, body.invite_code, body.username, body.password, body.device_name, body.device_kind
    )


@router.post("/v1/auth/login")
async def login(body: LoginIn, request: Request, db: AsyncSession = Depends(get_db)):
    user = await service.authenticate(db, body.username, body.password, service.client_ip(request))
    return await service.create_session(db, user, body.device_name, body.device_kind)


@router.post("/v1/auth/refresh")
async def refresh(body: RefreshIn, db: AsyncSession = Depends(get_db)):
    return await service.refresh(db, body.refresh_token)


@router.post("/v1/auth/logout", status_code=204)
async def logout(caller: Caller = Depends(current_caller), db: AsyncSession = Depends(get_db)):
    if caller.session_id:
        await service.revoke_session(db, caller.session_id)
    return Response(status_code=204)


# ── device flow ─────────────────────────────────────────────────────────────
@router.post("/v1/auth/device/start")
async def device_start(request: Request, body: DeviceStartIn | None = None, db: AsyncSession = Depends(get_db)):
    ratelimit.hit("device-start", service.client_ip(request), limit=20, window=600)
    return await service.device_start(db, (body or DeviceStartIn()).device_name)


@router.post("/v1/auth/device/poll")
async def device_poll(body: DevicePollIn, request: Request, db: AsyncSession = Depends(get_db)):
    ratelimit.hit("device-poll", service.client_ip(request), limit=300, window=600)
    return await service.device_poll(db, body.device_code)


@router.post("/v1/auth/device/approve", status_code=204)
async def device_approve(body: DeviceApproveIn, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    await service.device_approve(db, user, body.user_code)
    return Response(status_code=204)


# ── me ──────────────────────────────────────────────────────────────────────
@router.get("/v1/me", response_model=UserOut)
async def me(user: User = Depends(current_user)):
    return service.user_out(user)


@router.post("/v1/me/password", status_code=204)
async def change_password(
    body: PasswordIn,
    request: Request,
    caller: Caller = Depends(current_caller),
    db: AsyncSession = Depends(get_db),
):
    await service.change_password(
        db, caller.user, caller.session_id, body.current_password, body.new_password, service.client_ip(request)
    )
    return Response(status_code=204)


@router.get("/v1/me/sessions", response_model=list[SessionOut])
async def my_sessions(caller: Caller = Depends(current_caller), db: AsyncSession = Depends(get_db)):
    return [
        SessionOut(
            session_id=s.id,
            device_name=s.device_name,
            device_kind=s.device_kind,
            created_at=service.iso(s.created_at),
            last_seen_at=service.iso(s.last_seen_at),
            current=s.id == caller.session_id,
        )
        for s in await service.live_sessions(db, caller.user.id)
    ]


@router.delete("/v1/me/sessions/{session_id}", status_code=204)
async def revoke_my_session(session_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    sess = await db.get(Session, session_id)
    if sess is None or sess.user_id != user.id or sess.revoked_at is not None:
        raise ProblemError(404, "not_found", "No such session")
    await service.revoke_session(db, session_id)
    return Response(status_code=204)


# ── admin ───────────────────────────────────────────────────────────────────
@router.post("/v1/admin/invites", response_model=InviteOut)
async def admin_invite(
    body: InviteIn | None = None, admin: User = Depends(admin_user), db: AsyncSession = Depends(get_db)
):
    inv = await service.create_invite(db, admin.id, (body or InviteIn()).expires_in_days)
    return InviteOut(code=inv.code, expires_at=service.iso(inv.expires_at))


@router.get("/v1/admin/users", response_model=list[AdminUserOut])
async def admin_users(_admin: User = Depends(admin_user), db: AsyncSession = Depends(get_db)):
    last_seen = dict(
        (await db.execute(select(Session.user_id, func.max(Session.last_seen_at)).group_by(Session.user_id))).all()
    )
    users = (await db.execute(select(User).order_by(User.id))).scalars()
    return [
        AdminUserOut(
            id=u.id,
            username=u.username,
            is_admin=u.is_admin,
            created_at=service.iso(u.created_at),
            last_seen_at=service.iso(last_seen.get(u.id)),
            disabled=u.disabled,
        )
        for u in users
    ]


@router.patch("/v1/admin/users/{user_id}", response_model=UserOut)
async def admin_patch_user(
    body: AdminUserPatch,
    user_id: int = Path(le=2**53),
    admin: User = Depends(admin_user),
    db: AsyncSession = Depends(get_db),
):
    u = await db.get(User, user_id)
    if u is None:
        raise ProblemError(404, "not_found", "No such user")
    if u.id == admin.id and (body.disabled is True or body.is_admin is False):
        raise ProblemError(400, "validation", "Can't lock yourself out", "Ask another admin to do this.")
    if body.disabled is not None:
        u.disabled = body.disabled
    if body.is_admin is not None:
        u.is_admin = body.is_admin
    await db.commit()
    service.forget_user_sessions(u.id)
    return service.user_out(u)
