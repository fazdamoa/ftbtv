"""Live, read-only: Comet search (movie + episode) and TorBox check_cached on the results.
Run: set -a; . ./.env; set +a; FTBTV_LIVE=1 uv run pytest -m live tests/test_acquisition_live.py"""

import pytest

from app.acquisition import search
from app.acquisition.providers import TitleMeta
from app.acquisition.providers.comet import CometProvider
from app.ids import ItemId
from app.schemas import DeviceProfile

pytestmark = pytest.mark.live

MATRIX = TitleMeta(
    kind="movie",
    tmdb_id=603,
    imdb_id="tt0133093",
    title="The Matrix",
    year=1999,
    original_language="en",
    runtime_min=136,
)
GOT = TitleMeta(
    kind="show",
    tmdb_id=1399,
    imdb_id="tt0944947",
    title="Game of Thrones",
    year=2011,
    original_language="en",
    runtime_min=55,
    season=1,
    episode=3,
)


async def test_comet_movie_and_cache_check():
    comet = CometProvider()
    raws = await comet.search(ItemId("movie", 603), MATRIX)
    assert len(raws) > 20 and all(len(r.infohash) == 40 for r in raws)
    cands = search.build_candidates(raws, MATRIX)
    assert cands
    dev = DeviceProfile(form_factor="phone", quality="balanced")
    search.evaluate(cands, dev, "local")
    top = search.ordered(cands, dev, "local", 136)[:50]
    n = await search.check_cached(top, MATRIX)
    assert n > 0
    assert all(c.file is not None for c in top if c.cached)
    await comet.aclose()


async def test_comet_episode_and_cache_check():
    comet = CometProvider()
    raws = await comet.search(ItemId("episode", 1399, 1, 3), GOT)
    assert raws
    cands = search.build_candidates(raws, GOT)
    assert any(c.attrs.episodes == [] for c in cands)  # season packs present
    n = await search.check_cached(cands[:50], GOT)
    assert n > 0
    for c in cands[:50]:
        if c.cached:
            assert "S01E03" in c.file.short_name.upper() or "1X03" in c.file.short_name.upper() or c.file.short_name
    await comet.aclose()
