"""Requests to an agent that runs outside ftbtv. ftbtv can't reach the agent and doesn't try: the agent asks for work
(`ftbtv agent-next`, which waits until there is some) and reports back (`ftbtv agent-done`).

An app offers an action only while an agent is listening for it, so there's never a button that does nothing. A request
carries no text from the person, only one of ACTIONS and MOODS: nothing typed in an app reaches the agent."""

import asyncio
import time
from datetime import timedelta
from typing import Literal, get_args

from sqlalchemy import func, select, update
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from app import ratelimit
from app.agent.models import AgentListener, AgentRequest
from app.db import sessionmaker
from app.deps import ProblemError
from app.models import utcnow

# A new one: add it here, in docs/api.md and in the agent's script
Action = Literal["refresh-picks", "mood-picks"]
ACTIONS: tuple[str, ...] = get_args(Action)
ACTIVE = ("queued", "running")

# "What do you feel like watching?": id → what the button says and the agent is told, in the order apps show them
MOODS = {
    "action": "Action",
    "comedy": "Comedy",
    "thriller": "Thriller",
    "horror": "Horror",
    "sci-fi": "Science fiction",
    "drama": "Drama",
    "crime": "Crime",
    "romance": "Romance",
    "documentary": "Documentary",
    "family": "Family night",
    "feel-good": "Feel-good",
}

ASKS_PER_DAY = {"refresh-picks": 5, "mood-picks": 10}  # per account: each one may cost the owner something
LISTENING = timedelta(minutes=3)  # an agent counts as listening this long after it last asked for work
HEARTBEAT = 30.0
POLL = 2.0
MAX_WAIT = 600
QUEUED_MAX = timedelta(minutes=30)
RUNNING_MAX = timedelta(minutes=45)  # longer than Claude and the import may take together


async def _expire(db: AsyncSession, user_id: int) -> None:
    """Gives up on requests nobody finished, so the button comes back. Commits if there were any."""
    found = 0
    for status, age, why in (
        ("queued", QUEUED_MAX, "Nothing picked this up. Try again later."),
        ("running", RUNNING_MAX, "This took too long. Try again later."),
    ):
        q = update(AgentRequest).where(AgentRequest.user_id == user_id, AgentRequest.status == status)
        q = q.where(AgentRequest.updated_at < utcnow() - age)
        found += (await db.execute(q.values(status="failed", message=why, updated_at=utcnow()))).rowcount
    if found:
        await db.commit()


async def _active(db: AsyncSession, user_id: int, action: str) -> AgentRequest | None:
    q = select(AgentRequest).where(AgentRequest.user_id == user_id, AgentRequest.action == action)
    return (await db.execute(q.where(AgentRequest.status.in_(ACTIVE)))).scalar_one_or_none()


async def _listening(db: AsyncSession, user_id: int) -> set[str]:
    """Actions an agent takes requests for. One that's at work isn't asking for more, but it will."""
    q = select(AgentRequest.id).where(AgentRequest.user_id == user_id, AgentRequest.status == "running").limit(1)
    busy = (await db.execute(q)).scalar_one_or_none() is not None
    q = select(AgentListener.action).where(AgentListener.user_id == user_id)
    since = utcnow() - LISTENING - (RUNNING_MAX if busy else timedelta())
    return set((await db.execute(q.where(AgentListener.seen_at > since))).scalars())


# ── for the apps ─────────────────────────────────────────────────────────────
async def state(db: AsyncSession, user_id: int) -> tuple[list[str], list[AgentRequest]]:
    """(actions this account can use now, its latest request for each action)."""
    await _expire(db, user_id)
    latest = select(func.max(AgentRequest.id)).where(AgentRequest.user_id == user_id).group_by(AgentRequest.action)
    requests = list((await db.execute(select(AgentRequest).where(AgentRequest.id.in_(latest)))).scalars())
    usable = await _listening(db, user_id)
    return [a for a in ACTIONS if a in usable], requests


async def ask(db: AsyncSession, user_id: int, action: str, mood: str | None = None) -> AgentRequest:
    """Queues a request, or returns the unfinished one. Commits."""
    if (action == "mood-picks") != (mood is not None) or (mood is not None and mood not in MOODS):
        raise ProblemError(400, "validation", "Invalid request", "mood-picks needs one of the moods, others none.")
    await _expire(db, user_id)
    if found := await _active(db, user_id, action):
        return found
    if action not in await _listening(db, user_id):
        raise ProblemError(409, "agent_offline", "Not available right now", "Nothing is listening for this. Try later.")
    key = f"{user_id}:{action}"
    most = ASKS_PER_DAY[action]
    ratelimit.check("agent-ask", key, limit=most, window=86400, what=f"That's {most} times in a day.")
    request = AgentRequest(user_id=user_id, action=action, mood=mood, status="queued")
    db.add(request)
    try:
        await db.commit()
    except IntegrityError:  # pressed on two devices at once
        await db.rollback()
        if found := await _active(db, user_id, action):
            return found
        raise
    ratelimit.record("agent-ask", key)
    return request


# ── for the agent ────────────────────────────────────────────────────────────
async def _heard(db: AsyncSession, user_id: int, actions: list[str]) -> None:
    for a in actions:
        q = sqlite_insert(AgentListener).values(user_id=user_id, action=a, seen_at=utcnow())
        q = q.on_conflict_do_update(index_elements=["user_id", "action"], set_={"seen_at": q.excluded.seen_at})
        await db.execute(q)
    await db.commit()


async def _claim(db: AsyncSession, user_id: int, actions: list[str]) -> AgentRequest | None:
    """The oldest waiting request, now running. Two agents never get the same one."""
    q = select(AgentRequest).where(AgentRequest.user_id == user_id, AgentRequest.status == "queued")
    q = q.where(AgentRequest.action.in_(actions)).order_by(AgentRequest.id).limit(1)
    found = (await db.execute(q)).scalar_one_or_none()
    if found is None:
        return None
    take = update(AgentRequest).where(AgentRequest.id == found.id, AgentRequest.status == "queued")
    taken = (await db.execute(take.values(status="running", updated_at=utcnow()))).rowcount
    await db.commit()
    return found if taken else None


async def next_request(user_id: int, actions: list[str], wait: float) -> AgentRequest | None:
    """Waits up to `wait` seconds for a request and takes it. Meanwhile the account's apps offer these actions."""
    end = time.monotonic() + min(wait, MAX_WAIT)
    beat = None
    while True:
        async with sessionmaker()() as db:  # a new one each time, so nothing stays locked while waiting
            if beat is None or time.monotonic() - beat >= HEARTBEAT:
                beat = time.monotonic()
                await _expire(db, user_id)
                await _heard(db, user_id, actions)
            if found := await _claim(db, user_id, actions):
                return found
        left = end - time.monotonic()
        if left <= 0:
            return None
        await asyncio.sleep(min(POLL, left))


async def finish(db: AsyncSession, user_id: int, request_id: int, error: str | None) -> bool:
    """Ends a running request; `error` is shown to the person. False when it isn't running (any more). Commits."""
    q = update(AgentRequest).where(AgentRequest.id == request_id, AgentRequest.user_id == user_id)
    q = q.where(AgentRequest.status == "running")
    message = " ".join(error.split())[:300] if error is not None else None
    done = await db.execute(
        q.values(status="done" if error is None else "failed", message=message, updated_at=utcnow())
    )
    if not done.rowcount:
        await db.rollback()
        return False
    # It's free again and about to ask for more: without this the buttons would vanish for a moment
    q = update(AgentListener).where(AgentListener.user_id == user_id)
    q = q.where(AgentListener.seen_at > utcnow() - LISTENING - RUNNING_MAX)
    await db.execute(q.values(seen_at=utcnow()))
    await db.commit()
    return True
