"""Live, read-only OpenSubtitles check (login + one search, no downloads). Skipped without credentials."""

import os

import pytest

pytestmark = [
    pytest.mark.live,
    pytest.mark.skipif(
        not all(
            os.environ.get(k) for k in ("OPENSUBTITLES_API_KEY", "OPENSUBTITLES_USERNAME", "OPENSUBTITLES_PASSWORD")
        ),
        reason="OpenSubtitles credentials not set",
    ),
]


async def test_search_matrix():
    from app.clients.opensubtitles import OpenSubtitlesClient
    from app.subtitles.service import rank

    c = OpenSubtitlesClient()
    raw = await c.search(tmdb_id=603, languages="en", order_by="download_count")
    await c.aclose()
    out = rank(raw, ["The.Matrix.1999.1080p.BluRay.x264"])
    assert out and out[0][0].language == "en"
