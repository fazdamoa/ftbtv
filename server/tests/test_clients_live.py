"""Read-only live checks of the shared clients. Run: FTBTV_LIVE=1 uv run pytest -m live"""

import pytest

pytestmark = pytest.mark.live


async def test_torbox_read_only():
    from app.clients.torbox import get_torbox

    tb = get_torbox()
    ready = [t for t in await tb.list_torrents() if any(f.short_name.endswith(".mkv") for f in t.files)]
    if not ready:
        pytest.skip("no finished torrent with an .mkv file in this TorBox account")
    t = await tb.get_torrent(ready[0].id)
    assert t and t.hash == ready[0].hash
    cached = await tb.check_cached([t.hash, "0" * 40])
    assert t.hash in cached and "0" * 40 not in cached
    link = await tb.request_link(t.id, next(f.id for f in t.files if f.short_name.endswith(".mkv")))
    assert link.startswith("https://")


async def test_tmdb():
    from app.clients.tmdb import get_tmdb

    m = await get_tmdb().get("/movie/603")
    assert m["title"] == "The Matrix"
    f = await get_tmdb().find_by_external("tt0944947", "imdb_id")
    assert f["tv_results"][0]["id"] == 1399
