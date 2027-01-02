"""Picks: rows on Home chosen outside ftbtv. Import checks, Home, the reason on the detail page, export, and the CLI."""

import importlib.util
import json
from datetime import timedelta
from pathlib import Path

import httpx
import pytest
import respx

from app import cli
from app.catalog import recs
from app.db import sessionmaker
from app.models import Dismissal, Progress, WatchlistEntry, utcnow
from app.picks import service as picks
from app.picks.models import Picks
from app.schemas import Ratings
from tests.test_catalog_support import BASE, H, fake_show, install_real


@pytest.fixture
def tmdb():
    with respx.mock(base_url=BASE, assert_all_called=False) as mock:
        install_real(mock)
        mock.get("/search/movie").mock(side_effect=_search_movie)
        mock.get("/search/tv").respond(json={"results": []})
        fake_show(mock, 9001, {1: ["2015-01-01"]}, name="Nosferatu: The Series")
        yield mock


def _search_movie(request: httpx.Request) -> httpx.Response:
    found = [
        {"id": 5, "title": "The Matrix", "release_date": "2000-01-01"},
        {"id": 603, "title": "The Matrix", "release_date": "1999-03-30"},
        {"id": 6, "title": "The Matrix Resurrections", "release_date": "1999-12-16"},
    ]
    return httpx.Response(200, json={"results": found if "atrix" in request.url.params["query"] else []})


MATRIX = {"kind": "movie", "title": "the  matrix!", "year": 1999, "reason": "Because of\nMetropolis."}


def rows(*items, **kw) -> dict:
    return {"rows": [{"id": "for-you", "title": "Picked for you", "items": list(items)}], **kw}


async def give(user, data: dict) -> dict:
    async with sessionmaker()() as db:
        return await picks.import_picks(db, user.id, picks.PicksIn.model_validate(data))


async def add(*objects) -> None:
    async with sessionmaker()() as db:
        db.add_all(objects)
        await db.commit()


async def home(client, user) -> dict[str, dict]:
    return {r["id"]: r for r in (await client.get("/v1/home", headers=H(user))).json()["rows"]}


async def test_picks_are_on_home_for_that_account_only(client, user, admin, tmdb):
    result = await give(user, rows(MATRIX, {"itemId": "s9001"}))
    assert [k["itemId"] for k in result["kept"]] == ["m603", "s9001"] and not result["dropped"]
    row = (await home(client, user))["picks:for-you"]
    assert row["title"] == "Picked for you" and row["style"] == "poster"
    assert [c["id"] for c in row["items"]] == ["m603", "s9001"] and row["items"][0]["images"]["poster"]
    assert "picks:for-you" not in await home(client, admin)

    d = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert d["pickReason"] == "Because of Metropolis."
    assert (await client.get("/v1/items/m603", headers=H(admin))).json()["pickReason"] is None


async def test_what_cant_be_used_is_dropped_with_a_reason(user, tmdb):
    await add(
        Progress(user_id=user.id, item_id="s9001:1:1", watched=True),
        WatchlistEntry(user_id=user.id, item_id="s1399"),
    )
    tmdb.get("/movie/404").respond(404, json={})
    result = await give(
        user,
        rows(
            {"kind": "movie", "title": "Made Up", "year": 2001},
            {"kind": "movie", "title": "The Matrix", "year": 2020},
            {"itemId": "s9001"},
            {"itemId": "s1399"},
            {"itemId": "s1399:1:2"},
            {"itemId": "m404"},
            {"title": "No kind or year"},
            MATRIX,
            {"itemId": "m603"},
        ),
    )
    assert [k["itemId"] for k in result["kept"]] == ["m603"]
    assert [d["why"] for d in result["dropped"]] == [
        "not found on TMDB",
        "not found on TMDB",
        "watched",
        "on the watchlist",
        "not found on TMDB",
        "not found on TMDB",
        "not found on TMDB",
        "already picked",
    ]


async def test_an_import_replaces_and_a_useless_one_doesnt(client, user, tmdb):
    await give(user, rows(MATRIX))
    await give(user, rows({"kind": "movie", "title": "Made Up", "year": 2001}))
    assert "picks:for-you" in await home(client, user)
    await give(
        user, {"rows": [{"id": "family", "title": "Family", "limit": 1, "items": [{"itemId": "s9001"}, MATRIX]}]}
    )
    found = await home(client, user)
    assert "picks:for-you" not in found and [c["id"] for c in found["picks:family"]["items"]] == ["s9001"]
    await give(user, {"rows": []})
    assert not [i for i in await home(client, user) if i.startswith("picks:")]


async def test_a_row_can_be_added(client, user, tmdb):
    async def add_row(*items):
        data = {"rows": [{"id": "mood", "title": "In the mood for: Horror", "items": list(items)}]}
        async with sessionmaker()() as db:
            return await picks.import_picks(db, user.id, picks.PicksIn.model_validate(data), add=True)

    await give(user, rows(MATRIX))
    week_ago = utcnow() - timedelta(days=7)
    async with sessionmaker()() as db:
        (await db.get(Picks, user.id)).updated_at = week_ago
        await db.commit()
    result = await add_row(MATRIX, {"itemId": "s9001"})
    assert [d["why"] for d in result["dropped"]] == ["already picked"]
    assert [i for i in await home(client, user) if i.startswith("picks:")] == ["picks:mood", "picks:for-you"]
    assert [k["itemId"] for k in (await add_row({"itemId": "s9001"}))["kept"]] == ["s9001"]  # its own old row is free
    async with sessionmaker()() as db:
        stored = await db.get(Picks, user.id)
        assert stored.updated_at == week_ago and len(stored.rows) == 2  # the others don't stay longer for it
        stored.updated_at = utcnow() - picks.MAX_AGE - timedelta(hours=1)
        await db.commit()
    await add_row({"itemId": "s9001"})
    assert [i for i in await home(client, user) if i.startswith("picks:")] == ["picks:mood"]  # not the expired ones


async def test_watched_picks_leave_and_old_ones_expire(client, user, tmdb):
    await give(user, rows(MATRIX, {"itemId": "s9001"}))
    await add(Progress(user_id=user.id, item_id="m603", watched=True))
    assert [c["id"] for c in (await home(client, user))["picks:for-you"]["items"]] == ["s9001"]
    async with sessionmaker()() as db:
        (await db.get(Picks, user.id)).updated_at = utcnow() - picks.MAX_AGE - timedelta(hours=1)
        await db.commit()
    assert "picks:for-you" not in await home(client, user)


async def test_a_pick_isnt_recommended_twice(client, user, tmdb):
    await add(Progress(user_id=user.id, item_id="m603", watched=True))
    await home(client, user)  # the first visit fetches The Matrix's recommendations
    async with sessionmaker()() as db:
        from app.catalog import service as catalog
        from app.ids import parse_item_id

        await catalog.ensure_title(db, parse_item_id("m603"))
        await db.commit()
    recs.invalidate()
    first = next(c for c in (await home(client, user))["recommended"]["items"] if c["kind"] == "movie")
    tmdb.get(f"/movie/{first['id'][1:]}").respond(
        json={"id": int(first["id"][1:]), "title": first["title"], "release_date": "2003-01-01", "genres": []}
    )
    await give(user, rows({"itemId": first["id"]}))
    found = await home(client, user)
    assert [c["id"] for c in found["picks:for-you"]["items"]] == [first["id"]]
    assert first["id"] not in {c["id"] for c in found["recommended"]["items"]}


def test_ratings():
    assert picks.rating_ok(Ratings(tomatometer=90, audience_score=64), 65) == (False, "RT critics 90%, RT audience 64%")
    assert picks.rating_ok(Ratings(audience_score=65, imdb=1.0), 65)[0]
    assert picks.rating_ok(Ratings(imdb=6.5, tmdb=1.0), 65)[0]
    assert not picks.rating_ok(Ratings(tmdb=6.4), 65)[0]
    assert picks.rating_ok(None, 0) == (False, "no rating")


async def test_minimum_rating(user, tmdb):
    assert (await give(user, rows(MATRIX, minRating=99)))["dropped"][0]["why"].startswith("TMDB ")
    assert (await give(user, rows(MATRIX, minRating=65)))["kept"][0]["score"].startswith("TMDB ")


async def test_export(user, tmdb):
    now = utcnow()
    await add(
        Progress(user_id=user.id, item_id="s1399:1:1", watched=True, updated_at=now - timedelta(days=2)),
        Progress(user_id=user.id, item_id="s1399:1:2", watched=True, updated_at=now - timedelta(days=1)),
        Progress(user_id=user.id, item_id="m603", position_ms=40 * 60_000, updated_at=now - timedelta(days=5)),
        Progress(user_id=user.id, item_id="m77", position_ms=60_000, updated_at=now),  # a minute doesn't count
        Dismissal(user_id=user.id, item_id="m603", dismissed_at=now),
        WatchlistEntry(user_id=user.id, item_id="s9001"),
    )
    async with sessionmaker()() as db:
        d = await picks.export_viewing(db, user.id)
    assert [(w["itemId"], w["stopped"]) for w in d["watched"]] == [("s1399", False), ("m603", True)]
    assert d["watched"][0]["lastWatched"] == (now - timedelta(days=1)).date().isoformat()
    assert d["watched"][1]["title"] == "The Matrix" and d["watched"][1]["year"] == 1999 and d["watched"][1]["genres"]
    assert [w["itemId"] for w in d["watchlist"]] == ["s9001"] and d["picks"] == []


async def test_cli(user, tmdb, tmp_path, capsys):
    f = tmp_path / "picks.json"
    f.write_text(json.dumps(rows(MATRIX)))
    await cli._import_picks(str(f), user.username)
    assert json.loads(capsys.readouterr().out)["kept"][0]["itemId"] == "m603"
    await cli._export_viewing(user.username)
    assert [p["itemId"] for p in json.loads(capsys.readouterr().out)["picks"]] == ["m603"]
    for bad in ("nonsense", '{"rows": [{"id": "Not OK", "title": "x", "items": []}]}'):
        f.write_text(bad)
        with pytest.raises(SystemExit, match="Not a picks file"):
            await cli._import_picks(str(f), user.username)
    f.write_text(json.dumps(rows({"itemId": "nope"})))
    with pytest.raises(SystemExit, match="previous ones"):
        await cli._import_picks(str(f), user.username)


def test_the_script_writes_what_the_server_reads():
    path = Path(__file__).parents[2] / "extras/agent-picks/agent_picks.py"
    spec = importlib.util.spec_from_file_location("agent_picks", path)
    script = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(script)
    pick = {"kind": "movie", "title": "Nosferatu", "year": 1922, "reason": "x" * 900}
    answer = {"seasonalTitle": "For Halloween", "picks": [{**pick, "row": "seasonal"}, {**pick, "row": "for-you"}]}
    parsed = picks.PicksIn.model_validate(script.picks_file(answer, 65))
    assert [(r.id, r.title) for r in parsed.rows] == [("for-you", "Picked for you"), ("seasonal", "For Halloween")]
    viewing = {
        "watched": [{**pick, "contentRating": None, "genres": [], "lastWatched": "2026-10-01", "stopped": True}],
        "watchlist": [],
    }
    prompt = script.build_prompt(viewing, [], "No clowns.", 65, "")
    assert "Nosferatu (1922; movie, unrated, last watched 2026-10-01; STOPPED WATCHING)" in prompt
    assert "seasonal: only if" in prompt and "{" not in prompt
    mood = script.build_prompt(viewing, [], "No clowns.", 65, "", "Horror")
    assert "and chose: Horror." in mood and "seasonal" not in mood and "{" not in mood
    answer["picks"].append({**pick, "row": "mood"})
    parsed = picks.PicksIn.model_validate(script.picks_file(answer, 65, "Horror"))
    assert [(r.id, r.title) for r in parsed.rows] == [("mood", "In the mood for: Horror")]
