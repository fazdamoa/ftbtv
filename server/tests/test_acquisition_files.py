"""File choice inside torrents + Comet provider parsing (respx)."""

import base64
import json

import httpx
import respx

from app.acquisition.files import FileRef, episode_map, match_file, pick_movie_file, to_refs
from app.acquisition.providers import TitleMeta
from app.acquisition.providers.comet import CometProvider, encoded_config, parse_stream
from app.ids import ItemId

KC = "The.Matrix.1999.UNCUT.UHD.2160p.REMUX.Hybrid.HDR10.DV.P7.DTS-HD.TrueHD.7.1.ATMOS.H265-KC"
MOVIE_FILES = [
    {"id": 1, "name": f"{KC}/folder.jpg", "size": 460055, "short_name": "folder.jpg"},
    {"id": 10, "name": f"{KC}/Sample/Sample.mkv", "size": 454837907, "short_name": "Sample.mkv"},
    {
        "id": 3,
        "name": f"{KC}/the.matrix.1999.uncut.4k-kc.mkv",
        "size": 60517035316,
        "short_name": "the.matrix.1999.uncut.4k-kc.mkv",
    },
    {"id": 4, "name": f"{KC}/Extras/Making.Of.mkv", "size": 70517035316, "short_name": "Making.Of.mkv"},
    {"id": 5, "name": f"{KC}/the.matrix.1999.trailer.mkv", "size": 100, "short_name": "the.matrix.1999.trailer.mkv"},
]

PSA = "Game.of.Thrones.SEASON.01-07.COMPLETE.1080p.10bit.BluRay.6CH.x265.HEVC-PSA"
S1 = f"{PSA}/Game.of.Thrones.SEASON.01.S01.COMPLETE.1080p.10bit.BluRay.6CH.x265.HEVC-PSA"
PACK_FILES = [
    {
        "id": 37,
        "name": f"{S1}/Game.of.Thrones.S01E01.Winter.Is.Coming.1080p.mkv",
        "size": 1157964472,
        "short_name": "Game.of.Thrones.S01E01.Winter.Is.Coming.1080p.mkv",
    },
    {
        "id": 45,
        "name": f"{S1}/Game.of.Thrones.S01E03.Lord.Snow.1080p.mkv",
        "size": 973999488,
        "short_name": "Game.of.Thrones.S01E03.Lord.Snow.1080p.mkv",
    },
    {
        "id": 50,
        "name": f"{PSA}/S02/Game.of.Thrones.S02E01.The.North.Remembers.mkv",
        "size": 900000000,
        "short_name": "Game.of.Thrones.S02E01.The.North.Remembers.mkv",
    },
    {
        "id": 51,
        "name": f"{PSA}/EXTRAS/Season 01/Anatomy of An Episode S01E03.mkv",
        "size": 477352628,
        "short_name": "Anatomy of An Episode S01E03.mkv",
    },
    {
        "id": 52,
        "name": f"{PSA}/Sample/Game.of.Thrones.S01E01.sample.mkv",
        "size": 1000,
        "short_name": "Game.of.Thrones.S01E01.sample.mkv",
    },
    {"id": 53, "name": f"{PSA}/Game.of.Thrones.S01.nfo", "size": 1000, "short_name": "Game.of.Thrones.S01.nfo"},
]


def test_movie_largest_video_excluding_sample_and_extras():
    f = pick_movie_file(to_refs(MOVIE_FILES))
    assert f.id == 3


def test_season_pack_map():
    m = episode_map(to_refs(PACK_FILES))
    assert m[(1, 1)].id == 37 and m[(1, 3)].id == 45 and m[(2, 1)].id == 50
    assert set(m) == {(1, 1), (1, 3), (2, 1)}  # extras/sample/nfo ignored


def test_season_from_folder_or_default():
    files = to_refs(
        [
            {"id": 1, "name": "Show/Season 2/E05 - Name.mkv", "size": 10, "short_name": "E05 - Name.mkv"},
            {"id": 2, "name": "Show/Episode 6.mkv", "size": 10, "short_name": "Episode 6.mkv"},
        ]
    )
    m = episode_map(files, default_season=3)
    assert m[(2, 5)].id == 1
    assert m[(3, 6)].id == 2


def test_multi_episode_file():
    files = to_refs(
        [
            {"id": 0, "name": "x/Show.S01E03E04.1080p.mkv", "size": 10, "short_name": "Show.S01E03E04.1080p.mkv"},
        ]
    )
    m = episode_map(files)
    assert m[(1, 3)].id == 0 and m[(1, 4)].id == 0


def test_match_file_after_readd():
    old = FileRef("pack/a/Show.S01E03.mkv", "Show.S01E03.mkv", 123, 7)
    new = to_refs(
        [
            {"id": 2, "name": "pack/a/Show.S01E02.mkv", "size": 99, "short_name": "Show.S01E02.mkv"},
            {"id": 9, "name": "pack/a/Show.S01E03.mkv", "size": 123, "short_name": "Show.S01E03.mkv"},
        ]
    )
    assert match_file(new, old).id == 9
    assert match_file(new, "Show.S01E02.mkv").id == 2
    assert match_file(new, "nope.mkv") is None


# ── Comet ─────────────────────────────────────────────────────────────────────
STREAM = {
    "name": "[TORRENT🧲] Comet 2160p",
    "description": "📄 The Matrix 1999 UHD BluRay 2160p TrueHD Atmos 7 1 DV HEVC REMUX-FraMeSToR\n📹 hevc • DV | 🔊 "
    "Atmos • TrueHD • 7.1\n⭐ BluRay REMUX | 🏷️ FraMeSToR\n👤 50 💾 52.9 GB 🔎 Torrentio|1337x",
    "behaviorHints": {
        "filename": "The Matrix 1999 UHD BluRay 2160p TrueHD Atmos 7 1 DV HEVC REMUX-FraMeSToR",
        "videoSize": 56811679907,
    },
    "infoHash": "ABCDEF0123" * 4,
    "fileIdx": 0,
}


def test_comet_config_is_raw_torrents_without_debrid():
    cfg = json.loads(base64.b64decode(encoded_config()))
    assert cfg["enableTorrent"] is True and cfg["debridServices"] == []
    assert cfg["languages"]["required"] == []


def test_parse_stream():
    r = parse_stream(STREAM)
    assert r.infohash == "abcdef0123" * 4
    assert r.raw_title.startswith("The Matrix 1999 UHD")
    assert r.seeders == 50 and r.size == 56811679907 and r.file_idx == 0
    assert parse_stream({"description": "x"}) is None
    url_only = {"url": "http://c/playback/" + "a" * 40 + "/0", "description": "📄 Movie 2020 1080p"}
    assert parse_stream(url_only).infohash == "a" * 40


@respx.mock
async def test_comet_search_urls():
    movie = respx.get(url__regex=r"http://comet\.test/[^/]+/stream/movie/tt0133093\.json").mock(
        return_value=httpx.Response(200, json={"streams": [STREAM, {"name": "junk"}]})
    )
    ep = respx.get(url__regex=r"http://comet\.test/[^/]+/stream/series/tt0944947:1:3\.json").mock(
        return_value=httpx.Response(200, json={"streams": []})
    )
    c = CometProvider(base="http://comet.test", rps=0)
    meta = TitleMeta(kind="movie", tmdb_id=603, imdb_id="tt0133093", title="The Matrix")
    res = await c.search(ItemId("movie", 603), meta)
    assert movie.called and len(res) == 1 and res[0].provider == "comet"
    meta_ep = TitleMeta(kind="show", tmdb_id=1399, imdb_id="tt0944947", title="GoT", season=1, episode=3)
    assert await c.search(ItemId("episode", 1399, 1, 3), meta_ep) == []
    assert ep.called
    # no imdb ⇒ no request; errors ⇒ []
    assert await c.search(ItemId("movie", 1), TitleMeta(kind="movie", tmdb_id=1, imdb_id=None, title="x")) == []
    respx.get(url__regex=r".*/tt9\.json").mock(return_value=httpx.Response(500))
    assert await c.search(ItemId("movie", 9), TitleMeta(kind="movie", tmdb_id=9, imdb_id="tt9", title="x")) == []
    await c.aclose()
