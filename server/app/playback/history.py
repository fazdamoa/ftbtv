"""Play history (play_events): a row when /v1/play hands out a stream, updated by /v1/progress.

Watched time is estimated from progress reports (every ~10 s while playing): the position advance between two
reports counts if it's plausible for real playback in the wall-clock time that passed, so seeks don't count.
Progress with no playSessionId comes from playing a downloaded file (often synced later); it continues a recent
'offline' row for the item or starts one, crediting the advance over the previous saved position."""

import uuid
from datetime import timedelta

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import Session, utcnow
from app.playback import finish
from app.playback.models import PlayEvent

MAX_STEP_MS = 10 * 60 * 1000  # a larger jump between two reports is a seek or a gap, not playback
OFFLINE_CONTINUE = timedelta(minutes=30)


async def _device(db: AsyncSession, session_id: str | None) -> tuple[str | None, str | None]:
    s = await db.get(Session, session_id) if session_id else None
    return (s.device_name, s.device_kind) if s else (None, None)


async def record_play(
    db: AsyncSession,
    play_session_id: str,
    user_id: int,
    session_id: str | None,
    item_id: str,
    version_id: int | None,
    quality: str | None,
    purpose: str,
    start_position_ms: int,
    duration_ms: int | None,
) -> PlayEvent:
    """Doesn't commit."""
    name, kind = await _device(db, session_id)
    now = utcnow()
    ev = PlayEvent(
        id=play_session_id,
        user_id=user_id,
        session_id=session_id,
        device_name=name,
        device_kind=kind,
        item_id=item_id,
        version_id=version_id,
        quality=(quality or "")[:160] or None,
        purpose=purpose,
        started_at=now,
        last_at=now,
        start_position_ms=max(0, start_position_ms),
        position_ms=max(0, start_position_ms),
        duration_ms=duration_ms or 0,
        watched_ms=0,
        reports=0,
        completed=False,
    )
    db.add(ev)
    return ev


def _step(ev: PlayEvent, position_ms: int, now) -> int:
    advance = position_ms - (ev.position_ms or 0)
    if advance <= 0:
        return 0
    wall_ms = max(0.0, (now - ev.last_at).total_seconds() * 1000)
    if advance > MAX_STEP_MS or advance > wall_ms * 1.1 + 15_000:
        return 0
    return advance


def _apply(ev: PlayEvent, position_ms: int, duration_ms: int, event: str, now, credits_ms: int | None) -> None:
    ev.watched_ms = (ev.watched_ms or 0) + _step(ev, position_ms, now)
    if duration_ms > 0:
        ev.duration_ms = duration_ms
    ev.position_ms = position_ms
    ev.last_at = now
    ev.reports = (ev.reports or 0) + 1
    if event == "end" or finish.finished(ev.item_id, position_ms, ev.duration_ms or 0, credits_ms):
        ev.completed = True


async def record_progress(
    db: AsyncSession,
    user_id: int,
    session_id: str | None,
    item_id: str,
    play_session_id: str | None,
    position_ms: int,
    duration_ms: int,
    event: str,
    previous_position_ms: int,
    credits_ms: int | None = None,
) -> PlayEvent | None:
    """Doesn't commit. `previous_position_ms`: the saved progress before this report (credits offline viewing)."""
    now = utcnow()
    if play_session_id:
        ev = await db.get(PlayEvent, play_session_id)
        if ev is None or ev.user_id != user_id or ev.item_id != item_id:
            return None  # a stream from before history was kept, or not this user's/item's: nothing to add to
        if ev.purpose != "download":
            _apply(ev, position_ms, duration_ms, event, now, credits_ms)
            return ev
        # the download link itself was played: count it as offline viewing below
    recent = (
        await db.execute(
            select(PlayEvent)
            .where(
                PlayEvent.user_id == user_id,
                PlayEvent.item_id == item_id,
                PlayEvent.purpose == "offline",
                PlayEvent.last_at >= now - OFFLINE_CONTINUE,
            )
            .order_by(PlayEvent.last_at.desc())
            .limit(1)
        )
    ).scalar_one_or_none()
    if recent is not None:
        _apply(recent, position_ms, duration_ms, event, now, credits_ms)
        return recent
    name, kind = await _device(db, session_id)
    start = max(0, min(previous_position_ms, position_ms))
    ev = PlayEvent(
        id=str(uuid.uuid4()),
        user_id=user_id,
        session_id=session_id,
        device_name=name,
        device_kind=kind,
        item_id=item_id,
        purpose="offline",
        started_at=now,
        last_at=now,
        start_position_ms=start,
        position_ms=position_ms,
        duration_ms=duration_ms,
        watched_ms=max(0, position_ms - start),  # synced after the fact: the best estimate available
        reports=1,
        completed=event == "end" or finish.finished(item_id, position_ms, duration_ms, credits_ms),
    )
    db.add(ev)
    return ev
