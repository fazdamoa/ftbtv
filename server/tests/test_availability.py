"""Hiding titles with no good release from Home/Browse rows."""

from datetime import timedelta
from types import SimpleNamespace

import pytest

from app.acquisition import availability as av
from app.acquisition.models import TitleAvailability
from app.db import sessionmaker
from app.deps import ProblemError
from app.models import utcnow
from app.schemas import Card


@pytest.fixture(autouse=True)
def _reset():
    av.reset_state()
    yield
    av.reset_state()


async def _put(item_id, available, due_in=timedelta(hours=1)):
    async with sessionmaker()() as db:
        db.add(TitleAvailability(item_id=item_id, available=available, next_check_at=utcnow() + due_in))
        await db.commit()


async def test_filter_hides_only_known_unavailable_and_queues_unknown():
    await _put("m1", False)
    await _put("m2", True)
    await _put("m3", False)
    await _put("s4", False, due_in=timedelta(hours=-1))  # due: re-check
    cards = [
        Card(id="m1", kind="movie", title="fake-only"),
        Card(id="m2", kind="movie", title="good"),
        Card(id="m3", kind="movie", title="in library", in_library=True),
        Card(id="s4", kind="show", title="due"),
        Card(id="m5", kind="movie", title="never checked"),
    ]
    async with sessionmaker()() as db:
        out = await av.filter_cards(db, cards)
    assert [c.id for c in out] == ["m2", "m5"]  # a library flag doesn't override a "no good release" verdict
    assert list(av._queue) == ["s4", "m5"]  # in row order
    assert set(av._seen) == {"m1", "m2", "m3", "s4", "m5"}


async def test_check_stores_result_and_retry_times(monkeypatch):
    results = iter([(False, "no good release"), ProblemError(502, "upstream_error", "x"), (True, "3 cached")])

    async def evaluate(db, item):
        r = next(results)
        if isinstance(r, Exception):
            raise r
        return r

    monkeypatch.setattr(av, "evaluate", evaluate)
    assert await av.check("m10") is False
    async with sessionmaker()() as db:
        row = await db.get(TitleAvailability, "m10")
        assert row.available is False and row.detail == "no good release"
        assert timedelta(hours=5) < row.next_check_at - utcnow() <= av.UNAVAILABLE_TTL
    assert await av.check("m10") is None  # TMDB/provider error: keep the last verdict, retry in an hour
    async with sessionmaker()() as db:
        row = await db.get(TitleAvailability, "m10")
        assert row.available is False and row.next_check_at - utcnow() <= av.ERROR_TTL
    assert await av.check("m10") is True  # a good release appeared: back in the rows
    async with sessionmaker()() as db:
        assert (await db.get(TitleAvailability, "m10")).available is True


async def test_refresh_requeues_due_titles_seen_recently():
    await _put("m20", False, due_in=timedelta(hours=-1))
    await _put("m21", False, due_in=timedelta(hours=-1))
    async with sessionmaker()() as db:
        old = await db.get(TitleAvailability, "m21")
        old.last_seen_at = utcnow() - timedelta(days=30)  # dropped out of every row long ago
        await db.commit()
    av._seen["m20"] = utcnow()
    await av._refresh_once()
    assert list(av._queue) == ["m20"]


async def test_evaluate_needs_a_cached_positive_non_dead_release(monkeypatch):
    from app.acquisition import search as srch
    from app.acquisition import service
    from app.catalog import service as catalog

    title = SimpleNamespace(kind="movie", extra={}, id=1)

    async def ensure_title(db, item):
        return title

    async def ensure_item(db, item):
        return title, None

    async def no_library(db, t, e):
        return []

    cands = [
        SimpleNamespace(rank=300, cached=True, dead=True),  # fake (too small / program inside)
        SimpleNamespace(rank=-500, cached=True, dead=False),  # cached but negative rank
        SimpleNamespace(rank=1500, cached=False, dead=False),
    ]

    async def search(item, meta):
        return cands

    async def check_cached(top, meta):
        return 0

    monkeypatch.setattr(catalog, "ensure_title", ensure_title)
    monkeypatch.setattr(service, "_ensure_item", ensure_item)
    monkeypatch.setattr(service, "_library", no_library)
    monkeypatch.setattr(service, "title_meta", lambda t, e: SimpleNamespace(imdb_id="tt1"))
    monkeypatch.setattr(srch, "search", search)
    monkeypatch.setattr(srch, "check_cached", check_cached)
    from app.ids import parse_item_id

    async with sessionmaker()() as db:
        assert (await av.evaluate(db, parse_item_id("m1")))[0] is False
        cands[2].cached = True
        assert (await av.evaluate(db, parse_item_id("m1"))) == (True, "1 cached")


async def test_old_titles_are_never_judged():
    await _put("m30", False)
    old = Card(id="m30", kind="movie", title="classic", year=1999)
    async with sessionmaker()() as db:
        assert [c.id for c in await av.filter_cards(db, [old])] == ["m30"]
    assert not av._queue and not av._seen
