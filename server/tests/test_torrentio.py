"""Torrentio provider: parsing (packs keep their episode file) and searching through the pipeline."""

import httpx

from app.acquisition.providers import TitleMeta
from app.acquisition.providers.torrentio import TorrentioProvider, parse_stream, stream_path
from app.acquisition.search import build_candidates
from app.ids import parse_item_id

H1, H2, H3 = "a" * 40, "b" * 40, "c" * 40
STREAMS = [
    {  # English season pack: the title has no episode number, the file line does
        "name": "Torrentio\n1080p",
        "title": "Peppa Pig (2004) Season 1 S01 (1080p Web X265 HEVC 10bit AAC 2.0 Tigole) [QxR]\n"
        "Peppa Pig S01E04 Polly Parrot (1080p Web x265 10bit Tigole).mkv\n👤 6 💾 84.2 MB ⚙️ 1337x",
        "infoHash": H1,
        "fileIdx": 3,
        "behaviorHints": {
            "bingeGroup": "x",
            "filename": "Peppa Pig S01E04 Polly Parrot (1080p Web x265 10bit Tigole).mkv",
        },
    },
    {  # multi-season pack listing a folder path
        "title": "Peppa Pig Season 1 2 3 4 5\nSeason 1/Peppa.Pig.s01e04.Polly.Parrot.SD.DVD.avi\n"
        "👤 24 💾 29.33 MB ⚙️ ThePirateBay",
        "infoHash": H2.upper(),
        "fileIdx": 17,
    },
    {  # single episode: no file line
        "title": "Peppa.Pig.S01E04.720p.WEB-DL.AAC2.0.H264-BTN\n👤 3 💾 70 MB ⚙️ EZTV",
        "infoHash": H3,
    },
    {"title": "no hash"},
    {  # another title (a Serbian dub): dropped by our own title check
        "title": "Pepa Prase: Complet 15 Dvd Izdanja\nPEPA U KUPOVINI/4. PAPAGAJ POLI.mp4\n👤 0 💾 14.3 MB ⚙️ MagnetDL",
        "infoHash": "d" * 40,
        "fileIdx": 9,
    },
]


def test_parse_stream_keeps_pack_file():
    a, b, c, bad, _other = (parse_stream(s) for s in STREAMS)
    assert bad is None
    assert (a.infohash, a.file_idx, a.seeders, a.provider) == (H1, 3, 6, "torrentio")
    assert a.file_name.startswith("Peppa Pig S01E04") and a.size == int(84.2 * 1024**2)
    assert (b.infohash, b.file_idx, b.file_name) == (H2, 17, "Peppa.Pig.s01e04.Polly.Parrot.SD.DVD.avi")
    assert c.file_name is None and c.raw_title.startswith("Peppa.Pig.S01E04")
    assert stream_path(parse_item_id("s12225:1:4"), "tt0426769") == "/stream/series/tt0426769:1:4.json"
    assert stream_path(parse_item_id("m603"), "tt0133093") == "/stream/movie/tt0133093.json"


async def test_search_finds_season_packs_for_an_episode():
    seen = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request.url.path)
        return httpx.Response(200, json={"streams": STREAMS})

    p = TorrentioProvider(base="https://torrentio.test", rps=0, transport=httpx.MockTransport(handler))
    meta = TitleMeta(
        kind="show",
        tmdb_id=12225,
        imdb_id="tt0426769",
        title="Peppa Pig",
        year=2004,
        original_language="en",
        runtime_min=5,
        season=1,
        episode=4,
    )
    raws = await p.search(parse_item_id("s12225:1:4"), meta)
    assert seen == ["/stream/series/tt0426769:1:4.json"] and len(raws) == 4
    cands = build_candidates(raws, meta)
    assert {c.raw.infohash for c in cands} == {H1, H2, H3}  # the packs survive; "Pepa Prase" doesn't
    assert await p.search(parse_item_id("s12225:1:4"), TitleMeta(kind="show", tmdb_id=1, imdb_id=None, title="x")) == []
    await p.aclose()
