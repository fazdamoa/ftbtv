"""Live, read-only ratings checks (skipped without credentials). Run: FTBTV_LIVE=1 uv run pytest -m live"""

import os

import pytest

pytestmark = pytest.mark.live


@pytest.mark.skipif(not os.environ.get("MDBLIST_API_KEY"), reason="MDBLIST_API_KEY not set")
async def test_mdblist_matrix():
    from app.catalog.ratings import build, map_mdblist
    from app.clients.mdblist import MdblistClient

    c = MdblistClient()
    data = map_mdblist(await c.get_title("movie", 603))
    await c.aclose()
    r = build(data, 8.2)
    assert r.imdb and 7 < r.imdb <= 10 and r.tomatometer and r.tomatometer_state == "fresh"


async def test_tmdb_reviews():
    from app.catalog.reviews import pick
    from app.clients.tmdb import get_tmdb

    body = await get_tmdb().get("/movie/603/reviews", use_cache=False, language="en-US", page=1)
    out = pick(body.get("results") or [])
    assert out and all(len(r.content) <= 2000 for r in out)
