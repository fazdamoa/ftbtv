"""Ratings: MDBList mapping, no-key behaviour, cache/refresh/stale-on-error, daily cap, timeout fallback."""

import asyncio
from datetime import timedelta

import httpx
import pytest
import respx
from sqlalchemy import select

from app.catalog import ratings
from app.db import sessionmaker
from app.models import Title, utcnow
from tests.test_catalog_support import H, load

TMDB = "https://api.themoviedb.org/3"
MDB = "https://api.mdblist.com"

MDB_603 = {
    "title": "The Matrix",
    "year": 1999,
    "type": "movie",
    "ids": {"imdb": "tt0133093", "tmdb": 603},
    "ratings": [
        {"source": "imdb", "value": 8.7, "score": 87, "votes": 2100000},
        {"source": "metacritic", "value": 73, "score": 73, "votes": 35},
        {"source": "metacriticuser", "value": 8.9, "score": 89},
        {"source": "trakt", "value": 85, "score": 85},
        {"source": "tomatoes", "value": 83, "score": 83, "votes": 150},
        {"source": "popcorn", "value": 85, "score": 85, "votes": 250000},
        {"source": "letterboxd", "value": 4.2, "score": 84},
    ],
}


@pytest.fixture(autouse=True)
def _reset(monkeypatch):
    import app.clients.mdblist as mdb_mod

    mdb_mod._client = None
    ratings.reset_state()
    yield
    mdb_mod._client = None
    ratings.reset_state()


@pytest.fixture
def with_key(monkeypatch):
    from app import config

    monkeypatch.setenv("MDBLIST_API_KEY", "test-mdblist-key")
    config.get_settings.cache_clear()


@pytest.fixture
def mock():
    with respx.mock(assert_all_called=False) as m:
        m.get(f"{TMDB}/movie/603").respond(json=load("movie_603"))
        m.get(f"{TMDB}/movie/603/reviews").respond(json={"page": 1, "total_pages": 1, "results": []})
        m.mdb = m.get(f"{MDB}/tmdb/movie/603").respond(json=MDB_603)
        yield m


async def make_title(*, release="1999-03-31", extra=None, rating=8.3, tmdb_id=603, kind="movie") -> int:
    async with sessionmaker()() as db:
        t = Title(kind=kind, tmdb_id=tmdb_id, title="X", release_date=release, rating=rating, extra=extra)
        db.add(t)
        await db.commit()
        return t.id


async def get_title(tid: int) -> Title:
    async with sessionmaker()() as db:
        return await db.get(Title, tid)


def entry(data: dict, age: timedelta) -> dict:
    data = {"criticCount": None, **data}
    return {"ratings": {"data": data, "fetchedAt": (utcnow() - age).isoformat(timespec="seconds")}}


# ── mapping ──────────────────────────────────────────────────────────────────
def test_mapping_and_states():
    d = ratings.map_mdblist(MDB_603)
    assert d == {
        "tomatometer": 83,
        "audienceScore": 85,
        "imdb": 8.7,
        "metacritic": 73,
        "criticCount": 150,
        "audienceCount": 250000,
    }
    r = ratings.build(d, 8.268)
    assert r.tomatometer_state == "fresh" and r.audience_state == "upright" and r.tmdb == 8.3
    assert (r.critic_count, r.audience_count) == (150, 250000)
    dumped = r.model_dump()
    assert {
        "tomatometer",
        "tomatometerState",
        "audienceScore",
        "audienceState",
        "imdb",
        "metacritic",
        "tmdb",
        "criticCount",
        "audienceCount",
    } == set(dumped)

    low = ratings.build({"tomatometer": 59, "audienceScore": 30, "imdb": None, "metacritic": None}, None)
    assert (low.tomatometer_state, low.audience_state) == ("rotten", "spilled")
    edge = ratings.build({"tomatometer": 60, "audienceScore": 60}, None)
    assert (edge.tomatometer_state, edge.audience_state) == ("fresh", "upright")


def test_mapping_quirks():
    # older API name for RT audience, 0/null meaning "unknown", imdb only as score
    body = {
        "ratings": [
            {"source": "tomatoes", "value": None, "score": None},
            {"source": "tomatoesaudience", "value": 41},
            {"source": "imdb", "value": None, "score": 72},
            {"source": "metacritic", "value": 0, "score": 0},
        ]
    }
    none = dict.fromkeys(("tomatometer", "audienceScore", "imdb", "metacritic", "criticCount", "audienceCount"))
    assert ratings.map_mdblist(body) == {**none, "audienceScore": 41, "imdb": 7.2}
    assert ratings.map_mdblist(None) == none
    assert ratings.build(None, None) is None
    assert ratings.build(None, 7.0).model_dump() == {
        "tomatometer": None,
        "tomatometerState": None,
        "audienceScore": None,
        "audienceState": None,
        "imdb": None,
        "metacritic": None,
        "tmdb": 7.0,
        "criticCount": None,
        "audienceCount": None,
    }


# ── detail endpoint ──────────────────────────────────────────────────────────
async def test_no_key_tmdb_only(client, user, mock):
    body = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert body["ratings"]["tmdb"] == 8.3
    assert body["ratings"]["tomatometer"] is None and body["ratings"]["imdb"] is None
    assert not mock.mdb.called


async def test_with_key_fetches_and_caches(client, user, mock, with_key):
    body = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert body["ratings"] == {
        "tomatometer": 83,
        "tomatometerState": "fresh",
        "audienceScore": 85,
        "audienceState": "upright",
        "imdb": 8.7,
        "metacritic": 73,
        "tmdb": 8.3,
        "criticCount": 150,
        "audienceCount": 250000,
    }
    assert mock.mdb.call_count == 1
    assert "apikey=test-mdblist-key" in str(mock.mdb.calls[0].request.url)
    async with sessionmaker()() as db:
        t = (await db.execute(select(Title).where(Title.tmdb_id == 603))).scalar_one()
        assert t.extra["ratings"]["data"]["tomatometer"] == 83 and t.extra["ratings"]["fetchedAt"]
        assert t.extra.get("cast")  # catalog's extra untouched
    again = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert again["ratings"]["imdb"] == 8.7 and mock.mdb.call_count == 1


async def test_catalog_refresh_keeps_ratings(with_key, mock):
    """A catalog metadata refresh (upsert of Title.extra) must not drop the ratings cache."""
    from app.catalog import service as svc

    tid = await make_title(extra=entry({"tomatometer": 10}, timedelta(hours=1)))
    async with sessionmaker()() as db:
        existing = await db.get(Title, tid)
        await svc._upsert_title(db, "movie", 603, load("movie_603"), existing)
        await db.commit()
    t = await get_title(tid)
    assert t.extra["ratings"]["data"] == {"criticCount": None, "tomatometer": 10} and t.extra.get("cast")


def test_freshness_windows():
    old = Title(kind="movie", tmdb_id=1, title="x", release_date="1999-03-31")
    recent_day = (utcnow() - timedelta(days=10)).date().isoformat()
    recent = Title(kind="movie", tmdb_id=2, title="y", release_date=recent_day)
    e = lambda age: entry({}, age)["ratings"]  # noqa: E731
    assert ratings._fresh(old, e(timedelta(days=6)))
    assert not ratings._fresh(old, e(timedelta(days=8)))
    assert ratings._fresh(recent, e(timedelta(hours=20)))
    assert not ratings._fresh(recent, e(timedelta(hours=25)))
    assert not ratings._fresh(old, None)


async def test_refetches_entries_stored_before_counts(with_key, mock):
    old = {"ratings": {"data": {"tomatometer": 10}, "fetchedAt": utcnow().isoformat(timespec="seconds")}}
    out, new = await ratings.lookup(await get_title(await make_title(extra=old)))
    assert out.critic_count == 150 and new["data"]["audienceCount"] == 250000


async def test_refresh_when_stale(with_key, mock):
    tid = await make_title(extra=entry({"tomatometer": 10}, timedelta(days=8)))
    t = await get_title(tid)
    out, new = await ratings.lookup(t)
    assert out.tomatometer == 83 and new["data"]["tomatometer"] == 83 and mock.mdb.call_count == 1

    fresh_tid = await make_title(tmdb_id=604, extra=entry({"tomatometer": 10}, timedelta(days=2)))
    out, new = await ratings.lookup(await get_title(fresh_tid))
    assert out.tomatometer == 10 and new is None and mock.mdb.call_count == 1


async def test_stale_on_error_and_backoff(with_key, mock):
    mock.mdb.mock(return_value=httpx.Response(500, text="boom"))
    tid = await make_title(extra=entry({"tomatometer": 42, "imdb": 6.1}, timedelta(days=30)))
    out, new = await ratings.lookup(await get_title(tid))
    assert out.tomatometer == 42 and out.tomatometer_state == "rotten" and out.imdb == 6.1 and new is None
    out, _ = await ratings.lookup(await get_title(tid))  # backing off: no second call
    assert out.tomatometer == 42 and mock.mdb.call_count == 1


async def test_network_error_never_leaks_key(with_key, mock, caplog):
    mock.mdb.mock(side_effect=httpx.ConnectError("boom"))
    tid = await make_title()
    with caplog.at_level("DEBUG"):
        out, _ = await ratings.lookup(await get_title(tid))
    assert out.tmdb == 8.3 and out.imdb is None
    assert "test-mdblist-key" not in caplog.text


async def test_not_found_is_cached(with_key, mock):
    mock.mdb.mock(return_value=httpx.Response(404, json={"error": "not found"}))
    tid = await make_title()
    out, new = await ratings.lookup(await get_title(tid))
    assert out.tmdb == 8.3 and new is not None and new["data"]["imdb"] is None


async def test_daily_cap(with_key, mock):
    from app.clients.mdblist import DAILY_CAP, get_mdblist

    get_mdblist().budget_left()  # roll the day
    get_mdblist().calls_today = DAILY_CAP - 1
    t1 = await get_title(await make_title())
    out, _ = await ratings.lookup(t1)
    assert out.imdb == 8.7 and mock.mdb.call_count == 1
    assert get_mdblist().budget_left() == 0
    t2 = await get_title(await make_title(tmdb_id=605))
    out, new = await ratings.lookup(t2)
    assert out.imdb is None and out.tmdb == 8.3 and new is None and mock.mdb.call_count == 1


async def test_429_stops_for_the_day(with_key, mock):
    from app.clients.mdblist import get_mdblist

    mock.mdb.mock(return_value=httpx.Response(429))
    await ratings.lookup(await get_title(await make_title()))
    assert get_mdblist().budget_left() == 0


async def test_busy_is_tried_again(with_key, mock, monkeypatch):
    from app.clients.mdblist import MdblistError, get_mdblist

    monkeypatch.setattr("app.clients.mdblist.BUSY_WAITS", (0, 0))
    mock.mdb.mock(side_effect=[httpx.Response(503), httpx.Response(200, json=MDB_603)])
    out, new = await ratings.lookup(await get_title(await make_title()))
    assert out.tomatometer == 83 and new and mock.mdb.call_count == 2
    mock.mdb.mock(side_effect=None, return_value=httpx.Response(503))
    with pytest.raises(MdblistError):
        await get_mdblist().get_title("movie", 603)
    assert mock.mdb.call_count == 5  # gives up


async def test_timeout_serves_cache_then_persists(with_key, mock):
    async def slow(request):
        await asyncio.sleep(0.3)
        return httpx.Response(200, json=MDB_603)

    mock.mdb.mock(side_effect=slow)
    tid = await make_title(extra={"cast": [1], **entry({"tomatometer": 11}, timedelta(days=9))})
    out, new = await ratings.lookup(await get_title(tid), timeout=0.05)
    assert out.tomatometer == 11 and new is None  # stale served right away
    await ratings.drain()
    t = await get_title(tid)
    assert t.extra["ratings"]["data"]["tomatometer"] == 83 and t.extra["cast"] == [1]
    out, new = await ratings.lookup(t)
    assert out.tomatometer == 83 and mock.mdb.call_count == 1


async def test_single_flight(with_key, mock):
    async def slow(request):
        await asyncio.sleep(0.1)
        return httpx.Response(200, json=MDB_603)

    mock.mdb.mock(side_effect=slow)
    t = await get_title(await make_title())
    a, b = await asyncio.gather(ratings.lookup(t), ratings.lookup(t))
    assert a[0].imdb == b[0].imdb == 8.7 and mock.mdb.call_count == 1


async def test_show_and_episode_use_show_ratings(client, user, with_key):
    from tests.test_catalog_support import BASE, install_real

    with respx.mock(base_url=BASE, assert_all_called=False) as m:
        install_real(m)
        m.get("/tv/1399/reviews").respond(json={"page": 1, "total_pages": 1, "results": []})
        mdb = m.get(f"{MDB}/tmdb/show/1399").respond(json=MDB_603)
        show = (await client.get("/v1/items/s1399", headers=H(user))).json()
        ep = (await client.get("/v1/items/s1399:1:1", headers=H(user))).json()
    assert show["ratings"]["tomatometer"] == 83
    assert ep["ratings"]["tomatometer"] == 83 and ep["reviews"] == []
    assert mdb.call_count == 1


async def test_httpx_request_log_is_redacted(with_key, mock, caplog):
    with caplog.at_level("INFO", logger="httpx"):
        await ratings.lookup(await get_title(await make_title()))
    assert "api.mdblist.com" in caplog.text and "test-mdblist-key" not in caplog.text
