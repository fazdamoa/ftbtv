"""Keyless subtitle source: Stremio's public OpenSubtitles add-on (used when OpenSubtitles credentials aren't set)."""

import httpx
import pytest
import respx
from sqlalchemy import select

from app.db import sessionmaker
from app.models import Title, utcnow
from app.subtitles import service, tokens
from tests.test_catalog_support import H

ADDON = "https://opensubtitles-v3.strem.io"
FILE = "https://subs5.strem.io/en/download/subencoding-stremio-utf8/src-api/file"


@pytest.fixture(autouse=True)
def _reset(monkeypatch):
    import app.clients.opensubtitles as os_mod
    import app.clients.stremio_subs as st_mod
    from app import config

    monkeypatch.setenv("STREMIO_SUBTITLES_URL", ADDON)
    config.get_settings.cache_clear()
    monkeypatch.setattr(st_mod, "MIN_INTERVAL", 0.0)
    os_mod._client = st_mod._client = None
    service.reset_state()
    yield
    os_mod._client = st_mod._client = None
    service.reset_state()


async def _titles():
    async with sessionmaker()() as db:
        now = utcnow()
        db.add_all(
            [
                Title(kind="movie", tmdb_id=603, imdb_id="tt0133093", title="The Matrix", metadata_updated_at=now),
                Title(kind="show", tmdb_id=1396, imdb_id="tt0903747", title="Breaking Bad", metadata_updated_at=now),
                Title(kind="movie", tmdb_id=9, imdb_id=None, title="No IMDb", metadata_updated_at=now),
            ]
        )
        await db.commit()


def s(n, lang, release=None, file_name=None, senc=None, url=None):
    return {
        "id": str(n),
        "url": url or f"{FILE}/{n}" + (f"?senc={senc}" if senc else ""),
        "lang": lang,
        "movieReleaseName": release,
        "subtitleFileName": file_name or (f"{release}.srt" if release else None),
        "m": "i",
    }


@pytest.fixture
async def addon():
    await _titles()
    with respx.mock(assert_all_called=False) as m:
        m.movie = m.get(f"{ADDON}/subtitles/movie/tt0133093.json").respond(
            json={
                "subtitles": [
                    s(1001, "eng", "Matrix.DVDRip.XviD"),
                    s(1002, "eng", "The.Matrix.1999.1080p.BluRay.x264-GRP", senc="cp1252"),
                    s(1003, "spa", "The.Matrix.1999.1080p.BluRay.x264-GRP"),
                    s(1004, "pob", "Matrix.BR"),
                    s(1005, "eng", "Matrix", file_name="The.Matrix.SDH.srt"),
                    s(1006, "eng", "Evil", url="https://evil.example/file/1006"),
                    s(1007, "xxx", "Unknown language"),
                ]
            }
        )
        m.episode = m.get(f"{ADDON}/subtitles/series/tt0903747:1:2.json").respond(
            json={"subtitles": [s(2001, "eng", "Breaking.Bad.S01E02.720p")]}
        )
        m.file = m.get(url__regex=rf"^{FILE}/\d+.*").respond(content=b"1\r\n00:00:01,000 --> 00:00:02,000\r\nHi\r\n")
        yield m


async def test_status_enabled_without_credentials(client, user):
    r = await client.get("/v1/subtitles/status", headers=H(user))
    assert r.json() == {"enabled": True, "downloadsRemaining": None}


async def test_disabled_when_url_empty(client, user, monkeypatch):
    from app import config

    monkeypatch.setenv("STREMIO_SUBTITLES_URL", "")
    config.get_settings.cache_clear()
    assert (await client.get("/v1/subtitles/status", headers=H(user))).json()["enabled"] is False
    r = await client.post("/v1/subtitles/search", json={"itemId": "m603"}, headers=H(user))
    assert r.status_code == 503


async def test_movie_search_filters_and_ranks(client, user, addon, monkeypatch):
    from app.playback import service as pb

    monkeypatch.setattr(pb, "version_for_play_session", lambda *a: None)
    r = await client.post("/v1/subtitles/search", json={"itemId": "m603", "languages": ["en"]}, headers=H(user))
    assert r.status_code == 200
    res = r.json()["results"]
    ids = [x["subtitleId"] for x in res]
    # English only, foreign-host URL dropped, add-on order kept when nothing to match against
    assert ids == ["st1001.en.-", "st1002_cp1252.en.-", "st1005.en.h"]
    assert res[2]["label"] == "English (SDH)" and res[2]["hearingImpaired"] is True
    assert all(x["hashMatch"] is False and x["downloads"] == 0 for x in res)


async def test_release_name_match_ranks_first(client, user, addon, monkeypatch):
    from app.models import Torrent, Version
    from app.playback import service as pb

    async with sessionmaker()() as db:
        t = await db.scalar(select(Title).where(Title.tmdb_id == 603))
        tor = Torrent(infohash="a" * 40, added_by="ftbtv", torbox_id=5)
        db.add(tor)
        await db.flush()
        v = Version(
            title_id=t.id,
            torrent_id=tor.id,
            file_id=1,
            file_name="The.Matrix.1999.1080p.BluRay.x264-GRP.mkv",
            release_name="The.Matrix.1999.1080p.BluRay.x264-GRP",
            size=10,
            source="ftbtv",
        )
        db.add(v)
        await db.commit()
        vid = v.id
    monkeypatch.setattr(pb, "version_for_play_session", lambda *a: vid)
    r = await client.post(
        "/v1/subtitles/search",
        json={"itemId": "m603", "playSessionId": "ps", "languages": ["en", "pt"]},
        headers=H(user),
    )
    ids = [x["subtitleId"] for x in r.json()["results"]]
    assert ids[0] == "st1002_cp1252.en.-"
    assert "st1004.pt-br.-" in ids  # "pt" includes Brazilian Portuguese
    assert addon.movie.call_count == 1


async def test_one_addon_call_per_item(client, user, addon):
    for langs in (["en"], ["es"], ["en"]):
        r = await client.post("/v1/subtitles/search", json={"itemId": "m603", "languages": langs}, headers=H(user))
        assert r.status_code == 200
    assert addon.movie.call_count == 1


async def test_episode_search(client, user, addon):
    r = await client.post("/v1/subtitles/search", json={"itemId": "s1396:1:2"}, headers=H(user))
    assert [x["subtitleId"] for x in r.json()["results"]] == ["st2001.en.-"]


async def test_no_imdb_id_is_empty(client, user, addon):
    r = await client.post("/v1/subtitles/search", json={"itemId": "m9"}, headers=H(user))
    assert r.status_code == 200 and r.json()["results"] == []


async def test_addon_errors(client, user, addon):
    addon.movie.side_effect = [httpx.Response(429), httpx.Response(500), httpx.ConnectError("boom")]
    codes = []
    for _ in range(3):
        service.reset_state()
        r = await client.post("/v1/subtitles/search", json={"itemId": "m603"}, headers=H(user))
        codes.append((r.status_code, r.json()["type"]))
    assert codes == [(429, "rate_limited"), (502, "upstream_error"), (502, "upstream_error")]


async def test_fetch_and_serve(client, user, addon):
    r = await client.post("/v1/subtitles/fetch", json={"subtitleId": "st1002_cp1252.en.-"}, headers=H(user))
    assert r.status_code == 200
    body = r.json()
    assert body["label"] == "English" and body["mimeType"] == "application/x-subrip"
    assert str(addon.file.calls[0].request.url) == f"{FILE}/1002?senc=cp1252"
    assert service.file_path(service.STREMIO_NS | 1002).name == "st-1002.srt"
    token = body["url"].rsplit("/", 1)[1]
    assert tokens.verify(token).file_id == service.STREMIO_NS | 1002
    got = await client.get(f"/sub/{token}")
    assert got.status_code == 200 and got.text == "1\n00:00:01,000 --> 00:00:02,000\nHi\n"
    # cached on disk: a second fetch doesn't hit the add-on
    await client.post("/v1/subtitles/fetch", json={"subtitleId": "st1002_cp1252.en.-"}, headers=H(user))
    assert addon.file.call_count == 1


@pytest.mark.parametrize(
    "bad", ["st.en.-", "st0.en.-", "st12_bad/enc.en.-", f"st{1 << 62}.en.-", f"{1 << 62}.en.-", "stx.en.-"]
)
async def test_bad_ids_rejected(client, user, addon, bad):
    r = await client.post("/v1/subtitles/fetch", json={"subtitleId": bad}, headers=H(user))
    assert r.status_code == 400


async def test_opensubtitles_id_without_credentials_is_404(client, user, addon):
    r = await client.post("/v1/subtitles/fetch", json={"subtitleId": "111.en.-"}, headers=H(user))
    assert r.status_code == 404


async def test_opensubtitles_preferred_when_configured(client, user, addon, monkeypatch):
    from app import config

    for k, v in (("API_KEY", "k"), ("USERNAME", "u"), ("PASSWORD", "p")):
        monkeypatch.setenv(f"OPENSUBTITLES_{k}", v)
    config.get_settings.cache_clear()
    assert service.provider() == "opensubtitles"
