"""Plex watch state merged into progress (app/playback/external.py, `python -m app.cli import-plex`)."""

from datetime import UTC, datetime, timedelta

from sqlalchemy import select

from app.db import sessionmaker
from app.models import Progress, TasteSeed, utcnow
from app.playback import external


def ts(dt: datetime) -> int:
    return int(dt.replace(tzinfo=UTC).timestamp())


async def _rows(user_id: int) -> dict[str, Progress]:
    async with sessionmaker()() as db:
        q = select(Progress).where(Progress.user_id == user_id)
        return {p.item_id: p for p in (await db.execute(q)).scalars()}


async def _import(user_id: int, records: list[dict]) -> external.ImportResult:
    async with sessionmaker()() as db:
        r = await external.import_watch_state(db, user_id, records)
        await db.commit()
        return r


async def test_import_merges_without_overriding_newer_ftbtv_state(user):
    now = utcnow().replace(microsecond=0)
    week = now - timedelta(days=7)
    async with sessionmaker()() as db:
        db.add_all(
            [
                # watched in ftbtv yesterday: Plex's older partial play doesn't change it
                Progress(
                    user_id=user.id, item_id="s1396:1:2", watched=True, play_count=1, updated_at=now - timedelta(days=1)
                ),
                # partly watched in ftbtv a while ago, finished in Plex since: becomes watched
                Progress(
                    user_id=user.id, item_id="s1396:1:3", position_ms=600_000, updated_at=now - timedelta(days=30)
                ),
                TasteSeed(user_id=user.id, item_id="s1396", source="plex", plays=5, last_at=week),
            ]
        )
        await db.commit()
    records = [
        {"itemId": "s1396:1:1", "watched": True, "plays": 2, "durationMs": 2_800_000, "at": ts(week)},
        {"itemId": "s1396:1:2", "watched": False, "positionMs": 90_000, "at": ts(week)},
        {"itemId": "s1396:1:3", "watched": True, "plays": 1, "at": ts(week)},
        {"itemId": "m603", "watched": False, "positionMs": 1_200_000, "durationMs": 8_160_000, "at": ts(now)},
        {"itemId": "m27205", "watched": False, "positionMs": 0, "at": ts(now)},  # nothing to add
        {"itemId": "s1396", "watched": True, "at": ts(now)},  # not an episode or movie
        {"itemId": "nonsense", "at": ts(now)},
    ]
    r = await _import(user.id, records)
    assert (r.read, r.added, r.updated, r.unchanged, r.skipped) == (7, 2, 1, 2, 2)
    rows = await _rows(user.id)
    e1 = rows["s1396:1:1"]
    assert e1.watched and e1.play_count == 2 and e1.show_tmdb_id == 1396 and e1.updated_at == week
    assert rows["s1396:1:2"].watched and rows["s1396:1:2"].updated_at == now - timedelta(days=1)
    assert rows["s1396:1:3"].watched and rows["s1396:1:3"].position_ms == 0
    assert not rows["m603"].watched and rows["m603"].position_ms == 1_200_000 and rows["m603"].duration_ms == 8_160_000
    assert "m27205" not in rows
    async with sessionmaker()() as db:  # the title-level seeds are replaced by the episode rows
        assert (await db.execute(select(TasteSeed))).scalars().all() == []

    again = await _import(user.id, records)  # the next sync with nothing new changes nothing
    assert (again.added, again.updated) == (0, 0)


async def test_later_ftbtv_partial_keeps_plex_watched(user):
    now = utcnow().replace(microsecond=0)
    await _import(user.id, [{"itemId": "m603", "watched": True, "at": ts(now - timedelta(days=2))}])
    # a newer Plex partial re-watch of something watched: still watched
    await _import(user.id, [{"itemId": "m603", "watched": False, "positionMs": 50_000, "at": ts(now)}])
    p = (await _rows(user.id))["m603"]
    assert p.watched and p.position_ms == 0


def test_finished_rule():
    from app.playback.finish import finished

    mins, movie, ep = 60_000, "m603", "s1396:1:1"
    # 90 % always counts
    assert finished(movie, 108 * mins, 120 * mins)
    # movie, no credits marker: counts with ≤ 10 min left once 75 % in
    assert finished(movie, 92 * mins, 100 * mins)  # 8 min left, 92 %... (also 90 %)
    assert finished(movie, 117 * mins, 127 * mins)  # 10 min left, 92 %
    assert not finished(movie, 111 * mins, 125 * mins)  # 14 min left, 89 %
    assert not finished(movie, 2 * mins, 12 * mins)  # 10 min left of a 12 min short: only 17 % in
    # with Plex's credits marker: long credits count, short ones don't stretch the rule
    assert finished(movie, 125 * mins, 150 * mins, credits_ms=25 * mins)  # 83 %, in the credits
    assert not finished(movie, 125 * mins, 150 * mins)  # same stop without the marker: 25 min left
    assert not finished(movie, 125 * mins, 150 * mins, credits_ms=5 * mins)
    # episodes: ≤ 3 min left
    assert finished(ep, 45 * mins, 47 * mins)
    assert not finished(ep, 18 * mins, 23 * mins)  # 5 min left of a 23 min episode: not credits
    assert not finished(movie, 0, 0)


async def test_credits_markers_and_sweep(user):
    now = utcnow().replace(microsecond=0)
    mins = 60_000
    async with sessionmaker()() as db:
        db.add_all(
            [
                # stopped in a long end-credits roll (85 %), before the marker was known
                Progress(
                    user_id=user.id, item_id="m299534", position_ms=154 * mins, duration_ms=181 * mins, updated_at=now
                ),
                # stopped 2 min before the end of an episode
                Progress(
                    user_id=user.id, item_id="s1396:1:4", position_ms=45 * mins, duration_ms=47 * mins, updated_at=now
                ),
                # genuinely part-way
                Progress(
                    user_id=user.id, item_id="m603", position_ms=100 * mins, duration_ms=136 * mins, updated_at=now
                ),
            ]
        )
        await db.commit()
    records = [
        {"itemId": "m299534", "creditsMs": 27 * mins},
        {"itemId": "m603", "creditsMs": 5 * mins},
        {"itemId": "m27205", "creditsMs": 45 * mins},  # implausible: ignored
        {"itemId": "s1396", "creditsMs": 60_000},  # not a movie/episode: ignored
    ]
    async with sessionmaker()() as db:
        assert await external.import_credits(db, records) == 2
        r = await external.import_watch_state(db, user.id, records)
        assert (r.read, r.skipped) == (0, 0)  # credits records aren't watch state
        assert await external.sweep_finished(db) == 2
        await db.commit()
    rows = await _rows(user.id)
    assert rows["m299534"].watched and rows["s1396:1:4"].watched and rows["s1396:1:4"].updated_at == now
    assert not rows["m603"].watched
    async with sessionmaker()() as db:  # same markers again: nothing changes
        assert await external.import_credits(db, records) == 0
