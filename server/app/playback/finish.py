"""When does a play count as watched? (shared by progress, play history and the Plex import)

- 90 % through (Plex's default too), or
- only the end credits are left: Plex's credits marker for this title when known (plus 30 s of slack), otherwise
  10 min for a movie / 3 min for an episode (most credits are shorter). The credits rule needs 75 % watched
  first, so a short film isn't "watched" a few minutes in.
"""

from sqlalchemy.ext.asyncio import AsyncSession

from app.playback.models import CreditsMark

MAX_MS = 48 * 3600 * 1000  # longest position or duration accepted: well above any film, or a merged season

WATCHED_FRACTION = 0.90
CREDITS_MIN_FRACTION = 0.75
CREDITS_SLACK_MS = 30_000
FALLBACK_CREDITS_MS = {"movie": 10 * 60_000, "episode": 3 * 60_000}


def finished(item_id: str, position_ms: int, duration_ms: int, credits_ms: int | None = None) -> bool:
    if duration_ms <= 0 or position_ms <= 0:
        return False
    if position_ms >= WATCHED_FRACTION * duration_ms:
        return True
    if position_ms < CREDITS_MIN_FRACTION * duration_ms:
        return False
    kind = "movie" if item_id.startswith("m") else "episode"
    allowance = credits_ms + CREDITS_SLACK_MS if credits_ms else FALLBACK_CREDITS_MS[kind]
    return duration_ms - position_ms <= allowance


async def credits_for(db: AsyncSession, item_id: str) -> int | None:
    mark = await db.get(CreditsMark, item_id)
    return mark.credits_ms if mark else None
