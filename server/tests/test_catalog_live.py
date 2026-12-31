"""Read-only live checks against real TMDB. Run: set -a; . ./.env; set +a; FTBTV_LIVE=1 uv run pytest -m live"""

import pytest

from tests.test_catalog_support import H

pytestmark = pytest.mark.live


async def test_live_movie(client, user):
    m = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert m["title"] == "The Matrix" and m["year"] == 1999 and m["kind"] == "movie"
    assert m["images"]["logo"] and m["images"]["backdrop"] and m["trailerYoutubeKey"]
    assert m["contentRating"] and m["cast"] and m["similar"]


async def test_live_show_season_episode(client, user):
    s = (await client.get("/v1/items/s1399", headers=H(user))).json()
    assert s["title"] == "Game of Thrones" and s["seasons"][-1]["number"] == 0 and s["seasons"][0]["number"] == 1
    assert s["nextUp"]["id"] == "s1399:1:1" and s["images"]["logo"]
    season = (await client.get("/v1/items/s1399/seasons/1", headers=H(user))).json()
    assert len(season["episodes"]) == 10 and season["episodes"][0]["title"] == "Winter Is Coming"
    e = (await client.get("/v1/items/s1399:1:1", headers=H(user))).json()
    assert e["kind"] == "episode" and e["title"] == "Winter Is Coming" and e["nextUp"]["id"] == "s1399:1:2"
    from app.catalog import service as svc
    from app.db import sessionmaker

    async with sessionmaker()() as db:
        t = await svc.get_title(db, "show", 1399)
        assert t.imdb_id == "tt0944947" and t.tvdb_id == 121361


async def test_live_home_and_search(client, user):
    h = (await client.get("/v1/home", headers=H(user))).json()
    assert h["rows"] and h["hero"]
    s = (await client.get("/v1/search?q=dune", headers=H(user))).json()
    assert any(c["id"] == "m438631" for c in s["items"])
