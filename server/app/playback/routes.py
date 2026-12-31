"""docs/api.md §Playback + App & misc."""

import logging
import time
import uuid
from datetime import UTC, datetime
from typing import Literal

from fastapi import APIRouter, Depends, Query, Response
from fastapi.responses import FileResponse, JSONResponse
from pydantic import Field
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app import ratelimit
from app.acquisition import service as acquisition
from app.auth import service as auth_service
from app.auth.service import iso
from app.catalog import recs
from app.catalog import service as catalog
from app.clients.tmdb import image_url
from app.config import get_settings
from app.db import get_db, sessionmaker
from app.deps import Caller, ProblemError, current_caller, current_user
from app.ids import ItemId, parse_item_id
from app.install_page import missing_app_page
from app.models import Dismissal, Job, Progress, Title, User, Version, utcnow
from app.playback import finish, history, links, tokens
from app.playback import service as pb
from app.schemas import ApiModel, Card, DeviceProfile, JobOut, SourceInfo

router = APIRouter()
log = logging.getLogger("ftbtv.playback")


# ── bodies ──────────────────────────────────────────────────────────────────
# Far above normal use: a device reports every 10 s while playing, so 300 is five of them at once.
PROGRESS_PER_10_MIN = 300
REQUESTS_PER_HOUR = 60
DOWNLOAD_TOKEN_HOURS = 72  # a large download can outlive the 12 h stream link (resumes re-hit /s/)


class PlayIn(ApiModel):
    item_id: str
    device: DeviceProfile = Field(default_factory=DeviceProfile)
    purpose: Literal["local", "cast", "download"] = "local"
    source_id: str | None = None
    exclude_source_ids: list[str] = Field(default_factory=list)


class PlaybackOut(ApiModel):
    status: Literal["ready"] = "ready"
    play_session_id: str
    stream_url: str
    expires_at: str
    mime_type: str
    source: SourceInfo
    resume_position_ms: int
    duration_ms: int | None = None
    item: Card
    show_logo: str | None = None
    next: Card | None = None
    credits_ms: int | None = None  # length of the end credits (from the end of the file), when known


class SourcesIn(ApiModel):
    device: DeviceProfile = Field(default_factory=DeviceProfile)
    purpose: Literal["local", "cast", "download"] = "local"


class SourcesOut(ApiModel):
    sources: list[SourceInfo]


class RequestIn(ApiModel):
    item_id: str


class ProgressIn(ApiModel):
    item_id: str
    play_session_id: str | None = None
    position_ms: int = Field(ge=0, le=finish.MAX_MS)
    duration_ms: int = Field(default=0, ge=0, le=finish.MAX_MS)
    event: Literal["start", "tick", "pause", "stop", "end"] = "tick"


def _item(raw: str, kinds: tuple[str, ...] = ("movie", "show", "season", "episode")) -> ItemId:
    try:
        item = parse_item_id(raw)
    except ValueError:
        raise ProblemError(400, "validation", "Invalid item id", f"{raw[:40]!r} is not a valid item id") from None
    if item.kind not in kinds:
        raise ProblemError(400, "validation", "Unsupported item kind", f"Expected one of: {', '.join(kinds)}")
    return item


def job_out(j: Job) -> JobOut:
    return JobOut(
        job_id=j.id,
        item_id=j.item_id,
        kind=j.kind,
        status=j.status,
        message=j.message,
        progress=j.progress,
        created_at=iso(j.created_at),
        updated_at=iso(j.updated_at or j.created_at),
    )


async def _season_next_up(db: AsyncSession, user_id: int, season: ItemId) -> ItemId | None:
    """In-progress episode of the season, else first unwatched aired, else its first aired episode."""
    eps = await pb.aired_episodes(db, season)
    if not eps:
        return None
    rows = await db.execute(
        select(Progress).where(Progress.user_id == user_id, Progress.item_id.in_([str(e) for e in eps]))
    )
    prog = {p.item_id: p for p in rows.scalars()}
    for e in eps:
        p = prog.get(str(e))
        if p and not p.watched and pb.resume_position(p) > 0:
            return e
    for e in eps:
        p = prog.get(str(e))
        if not (p and p.watched):
            return e
    return eps[0]


# ── play ────────────────────────────────────────────────────────────────────
@router.post("/v1/play", response_model=PlaybackOut)
async def play(body: PlayIn, caller: Caller = Depends(current_caller), db: AsyncSession = Depends(get_db)):
    user = caller.user
    item = _item(body.item_id)
    if item.kind == "show":
        resolved = await catalog.next_up(db, user.id, item)
    elif item.kind == "season":
        resolved = await _season_next_up(db, user.id, item)
    else:
        resolved = item
    if resolved is None:
        raise ProblemError(404, "no_source", "Nothing to play", "No episode of this show has aired yet.")
    item = resolved

    result = await acquisition.resolve_for_play(
        db, user.id, item, body.device, body.purpose, body.source_id, body.exclude_source_ids or None
    )
    if isinstance(result, acquisition.Pending):
        out = {"status": "pending", "job": job_out(result.job).model_dump(by_alias=True), "pollAfterMs": 2000}
        return JSONResponse(out, status_code=202)
    if isinstance(result, acquisition.NoSource):
        raise ProblemError(404, "no_source", "No playable source", result.detail)

    version: Version = result.version
    play_session_id = str(uuid.uuid4())
    ttl = DOWNLOAD_TOKEN_HOURS * 3600 if body.purpose == "download" else None
    token, exp = tokens.sign(version.id, user.id, caller.session_id, expires_at=int(time.time()) + ttl if ttl else None)
    pb.remember_play_session(play_session_id, user.id, str(item), version.id)

    progress = await db.get(Progress, (user.id, str(item)))
    resume_ms = pb.resume_position(progress)
    await history.record_play(
        db,
        play_session_id,
        user.id,
        caller.session_id,
        str(item),
        version.id,
        result.source.label,
        body.purpose,
        0 if body.purpose == "download" else resume_ms,
        version.duration_ms,
    )
    card = await catalog.card_for(db, user.id, str(item))
    title = await db.get(Title, version.title_id)
    nxt = None
    if item.kind == "episode":
        nxt_id = await catalog.next_episode(db, item)
        if nxt_id is not None:
            nxt = await catalog.card_for(db, user.id, str(nxt_id))
    credits_ms = await finish.credits_for(db, str(item))
    await db.commit()  # persist anything catalog touched

    return PlaybackOut(
        play_session_id=play_session_id,
        stream_url=f"{get_settings().public_base_url.rstrip('/')}/s/{token}",
        expires_at=datetime.fromtimestamp(exp, UTC).strftime("%Y-%m-%dT%H:%M:%SZ"),
        mime_type=pb.mime_for(version.container, version.file_name),
        source=result.source,
        resume_position_ms=resume_ms,
        duration_ms=version.duration_ms,
        item=card,
        show_logo=image_url(title.logo_path, "logo") if title else None,
        next=nxt,
        credits_ms=credits_ms,
    )


# ── prepare (warm up the next episode) ──────────────────────────────────────
PREPARE_BUDGET_SECONDS = 60.0
_preparing: set[tuple[int, str]] = set()


@router.post("/v1/prepare", status_code=202)
async def prepare(body: PlayIn, user: User = Depends(current_user)):
    """Get an item ready to play without starting a play: pick/add its source (cached releases only, as /v1/play
    does) and mint its CDN link, so a later /v1/play and /s/ answer at once. Fire and forget; no play history."""
    item = _item(body.item_id, ("movie", "episode"))
    key = (user.id, str(item))
    if key not in _preparing:
        _preparing.add(key)
        acquisition.spawn(_prepare(key, item, body.device, body.purpose))
    return Response(status_code=202)


async def _prepare(key: tuple[int, str], item: ItemId, device: DeviceProfile, purpose: str) -> None:
    try:
        async with sessionmaker()() as db:
            result = await acquisition.resolve_for_play(
                db, key[0], item, device, purpose, budget_seconds=PREPARE_BUDGET_SECONDS
            )
            if isinstance(result, acquisition.Ready):
                await links.cdn_url_for(db, result.version)
                await db.commit()
    except Exception as e:  # noqa: BLE001  (best effort: the real /v1/play will try again)
        log.info("prepare %s failed: %s", key[1], type(e).__name__)
    finally:
        _preparing.discard(key)


# ── stream redirect ─────────────────────────────────────────────────────────
@router.api_route("/s/{token}", methods=["GET", "HEAD"], include_in_schema=False)
async def stream(token: str, db: AsyncSession = Depends(get_db)):
    try:
        claims = tokens.verify(token)
    except tokens.StreamTokenError as e:
        if e.expired:
            raise ProblemError(410, "expired_token", "Stream link expired", "Call /v1/play again.") from None
        raise ProblemError(401, "unauthorized", "Invalid stream token") from None
    user = await db.get(User, claims.user_id)
    if user is None or user.disabled:
        raise ProblemError(401, "unauthorized", "Account disabled")
    if claims.session_id is not None and not await auth_service.session_is_live(db, claims.session_id, user.id):
        raise ProblemError(401, "unauthorized", "Session revoked")
    version = await db.get(Version, claims.version_id)
    if version is None:
        raise ProblemError(404, "source_gone", "Source gone", "This version no longer exists.")
    url = await links.cdn_url_for(db, version)
    return Response(status_code=302, headers={"Location": url, "Cache-Control": "no-store"})


# ── sources / requests / jobs ───────────────────────────────────────────────
@router.post("/v1/items/{item_id}/sources", response_model=SourcesOut)
async def sources(
    item_id: str, body: SourcesIn | None = None, _u: User = Depends(current_user), db: AsyncSession = Depends(get_db)
):
    item = _item(item_id, ("movie", "episode"))
    body = body or SourcesIn()
    found = await acquisition.list_sources(db, item, body.device, body.purpose)
    await db.commit()
    return SourcesOut(sources=found)


@router.post("/v1/requests", response_model=JobOut)
async def create_request(body: RequestIn, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    ratelimit.hit("requests", str(user.id), limit=REQUESTS_PER_HOUR, window=3600)
    item = _item(body.item_id, ("movie", "episode"))
    return job_out(await acquisition.create_request(db, user.id, item))


@router.get("/v1/requests", response_model=list[JobOut])
async def list_requests(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    q = select(Job).where(Job.user_id == user.id).order_by(Job.created_at.desc(), Job.id).limit(50)
    return [job_out(j) for j in (await db.execute(q)).scalars()]


@router.get("/v1/jobs/{job_id}", response_model=JobOut)
async def get_job(job_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    j = await db.get(Job, job_id)
    # request/follow jobs are shared (one download per item, see create_request); play jobs are private
    shared = j is not None and j.kind in ("request", "follow")
    if j is None or (j.user_id != user.id and not user.is_admin and not shared):
        raise ProblemError(404, "not_found", "No such job")
    return job_out(j)


# ── progress / watched ──────────────────────────────────────────────────────
@router.post("/v1/progress", status_code=204)
async def progress(body: ProgressIn, caller: Caller = Depends(current_caller), db: AsyncSession = Depends(get_db)):
    user = caller.user
    ratelimit.hit("progress", str(user.id), limit=PROGRESS_PER_10_MIN, window=600)
    item = _item(body.item_id, ("movie", "episode"))
    version_id = pb.version_for_play_session(body.play_session_id, user.id, str(item))
    before = await db.get(Progress, (user.id, str(item)))
    previous_ms = 0 if before is None or before.watched else int(before.position_ms or 0)
    credits_ms = await finish.credits_for(db, str(item))
    await history.record_progress(
        db,
        user.id,
        caller.session_id,
        str(item),
        body.play_session_id,
        body.position_ms,
        body.duration_ms,
        body.event,
        previous_ms,
        credits_ms,
    )
    await pb.record_progress(db, user.id, item, body.position_ms, body.duration_ms, body.event, version_id, credits_ms)
    await db.commit()
    return Response(status_code=204)


@router.put("/v1/watched/{item_id}", status_code=204)
async def mark_watched(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    await pb.set_watched(db, user.id, _item(item_id), True)
    await db.commit()
    return Response(status_code=204)


@router.delete("/v1/watched/{item_id}", status_code=204)
async def mark_unwatched(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    await pb.set_watched(db, user.id, _item(item_id), False)
    await db.commit()
    return Response(status_code=204)


@router.put("/v1/dismissed/{item_id}", status_code=204)
async def dismiss(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    """Take a movie or show (an episode id means its show) off Continue watching and Next up until it's watched
    again."""
    key = title_key(_item(item_id))
    row = await db.get(Dismissal, (user.id, key))
    if row is None:
        db.add(Dismissal(user_id=user.id, item_id=key, dismissed_at=utcnow()))
    else:
        row.dismissed_at = utcnow()
    await db.commit()
    recs.invalidate(user.id)
    return Response(status_code=204)


@router.delete("/v1/dismissed/{item_id}", status_code=204)
async def undismiss(item_id: str, user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    row = await db.get(Dismissal, (user.id, title_key(_item(item_id))))
    if row is not None:
        await db.delete(row)
        await db.commit()
        recs.invalidate(user.id)
    return Response(status_code=204)


def title_key(item: ItemId) -> str:
    return f"m{item.tmdb_id}" if item.kind == "movie" else f"s{item.tmdb_id}"


# ── app update ──────────────────────────────────────────────────────────────
@router.api_route("/install", methods=["GET", "HEAD"], include_in_schema=False)
async def install():
    """Public, stable link for invites: 302 to the newest APK (the files under /downloads are public anyway). People
    type this into a TV, so without a build it's a page that says so (404)."""
    latest = await pb.latest_apk(0)
    if latest is None:
        return missing_app_page("android")
    return Response(status_code=302, headers={"Location": latest["url"], "Cache-Control": "no-store"})


@router.api_route("/install/windows", methods=["GET", "HEAD"], include_in_schema=False)
async def install_windows():
    """302 to the newest Windows installer (`ftbtv-windows-<code>-<name>.exe` in APK_DIR)."""
    latest = await pb.latest_build("windows", 0)
    if latest is None:
        return missing_app_page("windows")
    return Response(status_code=302, headers={"Location": latest["url"], "Cache-Control": "no-store"})


# Registered before the /downloads static mount (main.py), so this wins for /downloads/windows/*. The mount would
# serve the .exe with the host's guessed type (x-msdos-program on Debian) and inline; this forces a download.
@router.api_route("/downloads/windows/{file_name}", methods=["GET", "HEAD"], include_in_schema=False)
async def windows_installer(file_name: str):
    path = pb.windows_installer_path(file_name)
    if path is None:
        raise ProblemError(404, "not_found", "No such installer")
    return FileResponse(path, media_type="application/vnd.microsoft.portable-executable", filename=path.name)


@router.get("/v1/app/update")
async def app_update(
    version_code: int = Query(default=0, ge=0, le=2**31 - 1, alias="versionCode"),
    platform: pb.Platform = Query(default="android"),
    _u: User = Depends(current_user),
):
    # Unknown platform → 400 `validation` (this API's 422): a typo must never hand a Windows client an APK.
    return {"latest": await pb.latest_build(platform, version_code)}
