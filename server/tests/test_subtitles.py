"""Subtitles: OpenSubtitles client (login cache/re-login), moviehash, ranking, encoding, fetch cache, /sub tokens."""

import os
import struct
import time

import httpx
import pytest
import respx
from sqlalchemy import select

from app.db import sessionmaker
from app.models import Title, Torrent, Version
from app.subtitles import convert, moviehash, service, tokens
from app.subtitles.models import SubtitleHash
from tests.test_catalog_support import H

OS = "https://api.opensubtitles.com/api/v1"
VIP = "https://vip-api.opensubtitles.com/api/v1"
CDN = "https://store-01.tb-cdn.example/dld/abc"


@pytest.fixture(autouse=True)
def _reset(monkeypatch):
    import app.clients.opensubtitles as os_mod

    monkeypatch.setattr(os_mod, "MIN_INTERVAL", 0.0)
    os_mod._client = None
    service.reset_state()
    yield
    os_mod._client = None
    service.reset_state()


@pytest.fixture
def creds(monkeypatch):
    from app import config

    monkeypatch.setenv("OPENSUBTITLES_API_KEY", "test-os-key")
    monkeypatch.setenv("OPENSUBTITLES_USERNAME", "osuser")
    monkeypatch.setenv("OPENSUBTITLES_PASSWORD", "os-secret-pw")
    config.get_settings.cache_clear()


def sub(file_id, release, downloads=10, lang="en", **attrs) -> dict:
    return {
        "id": str(file_id * 10),
        "type": "subtitle",
        "attributes": {
            "subtitle_id": str(file_id * 10),
            "language": lang,
            "download_count": downloads,
            "hearing_impaired": attrs.get("hi", False),
            "foreign_parts_only": attrs.get("forced", False),
            "machine_translated": attrs.get("mt", False),
            "ai_translated": attrs.get("ai", False),
            "moviehash_match": attrs.get("hash", False),
            "release": release,
            "upload_date": "2020-01-01T00:00:00Z",
            "files": attrs.get("files", [{"file_id": file_id, "cd_number": 1, "file_name": f"{release}.srt"}]),
        },
    }


@pytest.fixture
def api(creds):
    with respx.mock(assert_all_called=False) as m:
        m.login = m.post(f"{OS}/login").respond(
            json={
                "user": {"level": "Sub leecher", "allowed_downloads": 20},
                "base_url": "vip-api.opensubtitles.com",
                "token": "jwt-token-123",
                "status": 200,
            }  # fmt: skip
        )
        m.search = m.get(f"{VIP}/subtitles").respond(
            json={
                "total_count": 2,
                "data": [sub(111, "The.Matrix.1999.1080p.BluRay.x264-GRP", 500), sub(222, "Matrix DVDRip", 900)],
            }
        )
        m.download = m.post(f"{VIP}/download").respond(
            json={
                "link": "https://dl.opensubtitles.example/file/111.srt",
                "file_name": "The.Matrix.srt",
                "requests": 1,
                "remaining": 19,
                "message": "ok",
            }  # fmt: skip
        )
        m.file = m.get("https://dl.opensubtitles.example/file/111.srt").respond(
            content="1\r\n00:00:01,000 --> 00:00:02,500\r\nCafé déjà vu\r\n\r\n".encode("cp1252")
        )
        yield m


# ── disabled ─────────────────────────────────────────────────────────────────
async def test_disabled_returns_503(client, user):
    st = await client.get("/v1/subtitles/status", headers=H(user))
    assert st.status_code == 200 and st.json() == {"enabled": False, "downloadsRemaining": None}
    for path, body in (
        ("/v1/subtitles/search", {"itemId": "m603", "languages": ["en"]}),
        ("/v1/subtitles/fetch", {"subtitleId": "111.en.-", "itemId": "m603"}),
    ):
        r = await client.post(path, json=body, headers=H(user))
        assert r.status_code == 503 and r.json()["type"] == "subtitles_unavailable"
        assert r.headers["content-type"].startswith("application/problem+json")


async def test_partial_credentials_still_disabled(client, user, monkeypatch):
    from app import config

    monkeypatch.setenv("OPENSUBTITLES_API_KEY", "k")
    monkeypatch.setenv("OPENSUBTITLES_USERNAME", "u")
    config.get_settings.cache_clear()
    r = await client.post("/v1/subtitles/search", json={"itemId": "m603"}, headers=H(user))
    assert r.status_code == 503


async def test_requires_auth(client):
    assert (await client.get("/v1/subtitles/status")).status_code == 401


# ── client: login caching, base_url, re-login ────────────────────────────────
async def test_login_cached_and_base_url(client, user, api):
    r1 = await client.post("/v1/subtitles/search", json={"itemId": "m603", "languages": ["en"]}, headers=H(user))
    r2 = await client.post("/v1/subtitles/search", json={"itemId": "m604", "languages": ["en"]}, headers=H(user))
    assert r1.status_code == r2.status_code == 200
    assert api.login.call_count == 1 and api.search.call_count == 2
    login_req = api.login.calls[0].request
    assert login_req.headers["Api-Key"] == "test-os-key" and login_req.headers["User-Agent"] == "ftbtv v0.1"
    req = api.search.calls[0].request
    assert req.headers["Authorization"] == "Bearer jwt-token-123"
    assert dict(req.url.params) == {"languages": "en", "order_by": "download_count", "tmdb_id": "603"}
    assert list(req.url.params.keys()) == sorted(req.url.params.keys())


async def test_relogin_on_401(client, user, api):
    api.search.side_effect = [
        httpx.Response(401, json={"message": "token expired"}),
        httpx.Response(200, json={"data": [sub(111, "x", 1)]}),
    ]
    r = await client.post("/v1/subtitles/search", json={"itemId": "m603"}, headers=H(user))
    assert r.status_code == 200 and len(r.json()["results"]) == 1
    assert api.login.call_count == 2


async def test_bad_login_is_503_and_secrets_not_logged(client, user, api, caplog):
    api.login.respond(401, json={"message": "invalid credentials"})
    with caplog.at_level("DEBUG"):
        r = await client.post("/v1/subtitles/search", json={"itemId": "m603"}, headers=H(user))
    assert r.status_code == 503 and r.json()["type"] == "subtitles_unavailable"
    for secret in ("test-os-key", "os-secret-pw", "jwt-token-123"):
        assert secret not in caplog.text and secret not in r.text


async def test_episode_query_and_search_cache(client, user, api):
    body = {"itemId": "s1399:1:3", "languages": ["FR", "en"]}
    r = await client.post("/v1/subtitles/search", json=body, headers=H(user))
    assert r.status_code == 200
    p = dict(api.search.calls[0].request.url.params)
    assert p == {
        "episode_number": "3",
        "languages": "en,fr",
        "order_by": "download_count",
        "parent_tmdb_id": "1399",
        "season_number": "1",
    }
    await client.post("/v1/subtitles/search", json=body, headers=H(user))
    assert api.search.call_count == 1  # cached 6 h per (item, languages, hash)


async def test_search_validation(client, user, api):
    r = await client.post("/v1/subtitles/search", json={"itemId": "s1399"}, headers=H(user))
    assert r.status_code == 400
    r = await client.post("/v1/subtitles/search", json={"itemId": "m603", "languages": ["english!"]}, headers=H(user))
    assert r.status_code == 400 and r.json()["type"] == "validation"
    r = await client.post("/v1/subtitles/search", json={"itemId": "zzz"}, headers=H(user))
    assert r.status_code == 400


# ── moviehash ────────────────────────────────────────────────────────────────
def reference_hash(path: str) -> str:
    """The reference Python implementation from the OpenSubtitles wiki, on a real file."""
    longlongformat = "<q"
    bytesize = struct.calcsize(longlongformat)
    with open(path, "rb") as f:
        filesize = os.path.getsize(path)
        hash_ = filesize
        for _ in range(65536 // bytesize):
            (val,) = struct.unpack(longlongformat, f.read(bytesize))
            hash_ += val
            hash_ &= 0xFFFFFFFFFFFFFFFF
        f.seek(max(0, filesize - 65536), 0)
        for _ in range(65536 // bytesize):
            (val,) = struct.unpack(longlongformat, f.read(bytesize))
            hash_ += val
            hash_ &= 0xFFFFFFFFFFFFFFFF
    return f"{hash_:016x}"


@pytest.fixture
def blob(tmp_path):
    data = os.urandom(300_001) + b"\xff" * 70_000  # odd size, high bytes (signed/unsigned overflow paths)
    p = tmp_path / "movie.bin"
    p.write_bytes(data)
    return p, data


def test_moviehash_matches_reference(blob):
    p, data = blob
    want = reference_hash(str(p))
    got = moviehash.moviehash(len(data), data[:65536], data[-65536:])
    assert got == want and len(got) == 16


def test_moviehash_known_vector():
    # all-zero chunks: hash == size; all 0x01 bytes: size + 2 * 8192 * 0x0101010101010101 (mod 2^64)
    assert moviehash.moviehash(131072, bytes(65536), bytes(65536)) == f"{131072:016x}"
    ones = b"\x01" * 65536
    assert moviehash.moviehash(200000, ones, ones) == f"{(200000 + 16384 * 0x0101010101010101) & (2**64 - 1):016x}"
    with pytest.raises(moviehash.HashError):
        moviehash.moviehash(1000, b"x" * 1000, b"x" * 1000)


def cdn_route(m, data: bytes):
    def handler(request):
        rng = request.headers.get("range", "")
        start, end = (int(x) for x in rng.removeprefix("bytes=").split("-"))
        return httpx.Response(
            206, content=data[start : end + 1], headers={"Content-Range": f"bytes {start}-{end}/{len(data)}"}
        )

    return m.get(url__startswith=CDN).mock(side_effect=handler)


async def test_remote_moviehash(blob):
    p, data = blob
    with respx.mock() as m:
        route = cdn_route(m, data)
        h, size = await moviehash.remote_moviehash(f"{CDN}?token=secret", None)
    assert (h, size) == (reference_hash(str(p)), len(data)) and route.call_count == 2


async def test_remote_moviehash_rejects_non_range():
    with respx.mock() as m:
        m.get(url__startswith=CDN).respond(200, content=b"x" * 10)
        with pytest.raises(moviehash.HashError):
            await moviehash.remote_moviehash(f"{CDN}?token=secret", 10)


async def make_version(release="The.Matrix.1999.1080p.BluRay.x264-GRP", size=None) -> int:
    async with sessionmaker()() as db:
        t = Title(kind="movie", tmdb_id=603, title="The Matrix")
        tor = Torrent(infohash="a" * 40, added_by="ftbtv", torbox_id=5)
        db.add_all([t, tor])
        await db.flush()
        v = Version(
            title_id=t.id,
            torrent_id=tor.id,
            file_id=1,
            file_name=f"{release}.mkv",
            release_name=release,
            size=size,
            source="ftbtv",
        )
        db.add(v)
        await db.commit()
        return v.id


async def test_search_with_play_session_uses_hash(client, user, api, blob, monkeypatch, caplog):
    from app.playback import links
    from app.playback import service as pb

    _, data = blob
    vid = await make_version(size=len(data))
    pb.remember_play_session("ps-1", user.id, "m603", vid)
    minted = []

    async def fake_cdn(db, version):
        minted.append(version.id)
        return f"{CDN}?token=cdn-secret"

    monkeypatch.setattr(links, "cdn_url_for", fake_cdn)
    want = moviehash.moviehash(len(data), data[:65536], data[-65536:])
    api.search.respond(
        json={
            "data": [
                sub(1, "Matrix.Other.Release", 5000),
                sub(2, "The.Matrix.1999.1080p.BluRay.x264-GRP", 100),
                sub(3, "Random", 50, hash=True),
                sub(4, "The.Matrix.1999.1080p.BluRay.x264-GRP", 9999, mt=True),
                sub(5, "multi cd", 99999, files=[{"file_id": 5}, {"file_id": 6}]),
            ]
        }
    )
    cdn_route(api, data)
    with caplog.at_level("INFO"):
        r = await client.post(
            "/v1/subtitles/search",
            json={"itemId": "m603", "playSessionId": "ps-1", "languages": ["en"]},
            headers=H(user),
        )
    assert r.status_code == 200, r.text
    assert "cdn-secret" not in caplog.text
    params = dict(api.search.calls[-1].request.url.params)
    assert params["moviehash"] == want
    results = r.json()["results"]
    assert [x["subtitleId"] for x in results] == ["3.en.m", "2.en.-", "1.en.-"]  # MT + multi-CD dropped
    assert results[0]["hashMatch"] and results[0]["label"] == "English · hash match"
    async with sessionmaker()() as db:
        row = await db.get(SubtitleHash, vid)
        assert row.moviehash == want and row.size == len(data)
    # hash cached on the version: a second search (other language) mints no link
    await client.post(
        "/v1/subtitles/search", json={"itemId": "m603", "playSessionId": "ps-1", "languages": ["de"]}, headers=H(user)
    )
    assert minted == [vid]
    # a play session from another user is ignored
    r = await client.post(
        "/v1/subtitles/search", json={"itemId": "m603", "playSessionId": "nope", "languages": ["nl"]}, headers=H(user)
    )
    assert "moviehash" not in dict(api.search.calls[-1].request.url.params)


async def test_hash_failure_still_searches(client, user, api, monkeypatch):
    from app.deps import ProblemError
    from app.playback import links
    from app.playback import service as pb

    vid = await make_version()
    pb.remember_play_session("ps-2", user.id, "m603", vid)

    async def gone(db, version):
        raise ProblemError(404, "source_gone", "gone")

    monkeypatch.setattr(links, "cdn_url_for", gone)
    r = await client.post("/v1/subtitles/search", json={"itemId": "m603", "playSessionId": "ps-2"}, headers=H(user))
    assert r.status_code == 200 and "moviehash" not in dict(api.search.calls[-1].request.url.params)
    async with sessionmaker()() as db:
        assert (await db.execute(select(SubtitleHash))).first() is None


# ── ranking ──────────────────────────────────────────────────────────────────
def ids(results):
    return [r.subtitle_id.split(".")[0] for r, _ in results]


def test_ranking_order():
    raw = [
        sub(1, "Some.Other.Rip", 10_000),
        sub(2, "The.Matrix.1999.1080p.BluRay.x264-GRP", 10),
        sub(3, "The Matrix 1999 720p WEB", 500),
        sub(4, "zzz", 1, hash=True),
    ]
    out = service.rank(raw, ["The.Matrix.1999.1080p.BluRay.x264-GRP", "The.Matrix.1999.1080p.BluRay.x264-GRP.mkv"])
    assert ids(out) == ["4", "2", "3", "1"]
    assert ids(service.rank(raw, [])) == ["4", "1", "3", "2"]  # no release known: hash, then downloads


def test_machine_translated_only_when_nothing_else():
    mt_only = [sub(1, "a", 5, mt=True), sub(2, "b", 50, ai=True)]
    assert ids(service.rank(mt_only, [])) == ["2", "1"]
    mixed = [*mt_only, sub(3, "c", 1)]
    assert ids(service.rank(mixed, [])) == ["3"]


def test_labels_and_ids():
    raw = [sub(7, "r", 1, lang="pt-BR", hi=True, hash=True), sub(8, "r", 1, forced=True)]
    out = [r for r, _ in service.rank(raw, [])]
    assert out[0].label == "Portuguese (BR) (SDH) · hash match" and out[0].subtitle_id == "7.pt-br.hm"
    assert out[1].label == "English (Forced)" and out[1].forced and out[1].subtitle_id == "8.en.f"
    ref = service.parse_subtitle_id("7.pt-br.hm")
    assert (ref.file_id, ref.language, ref.hearing_impaired, ref.hash_match) == (7, "pt-br", True, True)
    assert service.parse_subtitle_id("123").language == "und"
    with pytest.raises(Exception):  # noqa: B017
        service.parse_subtitle_id("abc.en")


# ── conversion ───────────────────────────────────────────────────────────────
def test_cp1252_to_utf8():
    raw = "1\r\n00:00:01,000 --> 00:00:02,000\r\nCafé déjà vu – “quotes”\r\n".encode("cp1252")
    out = convert.to_srt(raw)
    assert out == "1\n00:00:01,000 --> 00:00:02,000\nCafé déjà vu – “quotes”\n"
    out.encode("utf-8")


def test_utf8_bom_utf16_and_latin1():
    srt = "1\n00:00:01,000 --> 00:00:02,000\nÜber naïve\n"
    assert convert.to_srt(b"\xef\xbb\xbf" + srt.encode()) == srt
    assert convert.to_srt(b"\xff\xfe" + srt.encode("utf-16-le")) == srt
    assert convert.to_srt(srt.encode("utf-16-le")) == srt  # no BOM
    latin = "1\n00:00:01,000 --> 00:00:02,000\nx\x81y\n".encode("latin-1")  # 0x81 undefined in cp1252
    assert "x\x81y" in convert.to_srt(latin)


def test_srt_renumber_and_cleanup():
    raw = (
        b"\n\n5\n00:00:03.5 --> 00:00:04,000\nB\n\n\n\n2\n0:00:01,000 --> 0:00:02,000\nA\nA2\n\n"
        b"9\n00:00:05,000 --> 00:00:06,000\n\n"
    )
    assert convert.to_srt(raw) == ("1\n00:00:03,500 --> 00:00:04,000\nB\n\n2\n00:00:01,000 --> 00:00:02,000\nA\nA2\n")


def test_vtt_to_srt():
    vtt = (
        "WEBVTT\n\nNOTE comment\n\n1\n00:01.000 --> 00:02.500 align:start\n<v Neo>Whoa</v>\n\n"
        "01:00:00.000 --> 01:00:01.000\n<c.yellow>Hi</c> <i>there</i>\n"
    )
    assert convert.to_srt(vtt.encode()) == (
        "1\n00:00:01,000 --> 00:00:02,500\nWhoa\n\n2\n01:00:00,000 --> 01:00:01,000\nHi <i>there</i>\n"
    )


def test_ass_to_srt():
    ass = (
        "[Script Info]\nTitle: x\n\n[V4+ Styles]\nFormat: Name, Fontname\nStyle: Default,Arial\n\n[Events]\n"
        "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
        "Dialogue: 0,0:00:05.10,0:00:06.00,Default,,0,0,0,,{\\i1}Second{\\i0}, with comma\n"
        "Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,First\\Nline\n"
        "Comment: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,ignored\n"
    )
    assert convert.to_srt(ass.encode(), "x.ass") == (
        "1\n00:00:01,000 --> 00:00:02,500\nFirst\nline\n\n2\n00:00:05,100 --> 00:00:06,000\nSecond, with comma\n"
    )


def test_reject_unsupported():
    with pytest.raises(convert.ConvertError):
        convert.to_srt(b"{100}{200}MicroDVD line\n{300}{400}more\n", "x.sub")
    with pytest.raises(convert.ConvertError):
        convert.to_srt(b"WEBVTT\n\n")


# ── fetch + serve ────────────────────────────────────────────────────────────
async def test_fetch_normalizes_caches_and_serves(client, user, api):
    r = await client.post("/v1/subtitles/fetch", json={"subtitleId": "111.en.m", "itemId": "m603"}, headers=H(user))
    assert r.status_code == 200, r.text
    f = r.json()
    assert f["mimeType"] == "application/x-subrip" and f["language"] == "en"
    assert f["label"] == "English · hash match" and f["url"].startswith("http://test/sub/")
    assert api.download.calls[0].request.read() == b'{"file_id":111}'
    assert api.download.calls[0].request.headers["Authorization"] == "Bearer jwt-token-123"

    stored = service.file_path(111)
    assert stored.read_bytes().decode("utf-8") == "1\n00:00:01,000 --> 00:00:02,500\nCafé déjà vu\n"

    # second fetch: served from disk, no quota used
    r2 = await client.post("/v1/subtitles/fetch", json={"subtitleId": "111.en.m", "itemId": "m603"}, headers=H(user))
    assert r2.status_code == 200 and api.download.call_count == 1 and api.file.call_count == 1

    got = await client.get(f["url"].removeprefix("http://test"))
    assert got.status_code == 200
    assert got.headers["content-type"] == "application/x-subrip; charset=utf-8"
    assert got.headers["cache-control"] == "private, max-age=86400"
    assert got.text.startswith("1\n00:00:01,000") and "Café" in got.text

    st = (await client.get("/v1/subtitles/status", headers=H(user))).json()
    assert st == {"enabled": True, "downloadsRemaining": 19}


async def test_status_reads_user_info(client, user, api):
    api.get(f"{VIP}/infos/user").respond(json={"data": {"remaining_downloads": 17, "allowed_downloads": 20}})
    st = (await client.get("/v1/subtitles/status", headers=H(user))).json()
    assert st == {"enabled": True, "downloadsRemaining": 17}


async def test_status_right_after_the_machine_started(client, user, api, monkeypatch):
    from app.subtitles import service

    monkeypatch.setattr(service, "_clock", lambda: 5.0)  # time.monotonic() counts from boot on Linux
    api.get(f"{VIP}/infos/user").respond(json={"data": {"remaining_downloads": 17, "allowed_downloads": 20}})
    assert (await client.get("/v1/subtitles/status", headers=H(user))).json()["downloadsRemaining"] == 17


async def test_fetch_quota_and_bad_format(client, user, api):
    api.download.respond(406, json={"message": "You have downloaded your allowed 20 subtitles", "remaining": 0})
    r = await client.post("/v1/subtitles/fetch", json={"subtitleId": "111.en.-", "itemId": "m603"}, headers=H(user))
    assert r.status_code == 429 and r.json()["type"] == "rate_limited"

    api.download.respond(json={"link": "https://dl.opensubtitles.example/file/111.srt", "remaining": 5})
    api.file.respond(content=b"{1}{2}microdvd")
    r = await client.post("/v1/subtitles/fetch", json={"subtitleId": "111.en.-", "itemId": "m603"}, headers=H(user))
    assert r.status_code == 502 and not service.file_path(111).exists()

    r = await client.post("/v1/subtitles/fetch", json={"subtitleId": "nope", "itemId": "m603"}, headers=H(user))
    assert r.status_code == 400


async def test_sub_token_tamper_and_expiry(client, user, api):
    service.file_path(42).parent.mkdir(parents=True, exist_ok=True)
    service.file_path(42).write_text("1\n00:00:01,000 --> 00:00:02,000\nx\n", encoding="utf-8")
    tok, exp = tokens.sign(42, user.id)
    assert exp > time.time() + 23 * 3600
    assert (await client.get(f"/sub/{tok}")).status_code == 200
    assert tokens.verify(tok).file_id == 42

    p, mac = tok.split(".")
    other, _ = tokens.sign(43, user.id)
    forged = f"{other.split('.')[0]}.{mac}"
    r = await client.get(f"/sub/{forged}")
    assert r.status_code == 401 and r.json()["type"] == "unauthorized"
    assert (await client.get(f"/sub/{p}.AAAA")).status_code == 401
    assert (await client.get("/sub/garbage")).status_code == 401

    old, _ = tokens.sign(42, user.id, expires_at=int(time.time()) - 1)
    r = await client.get(f"/sub/{old}")
    assert r.status_code == 410 and r.json()["type"] == "expired_token"

    # stream tokens and subtitle tokens don't cross-verify (different key derivation)
    from app.playback import tokens as stream_tokens

    st, _ = stream_tokens.sign(42, user.id, None)
    assert (await client.get(f"/sub/{st}")).status_code == 401

    missing, _ = tokens.sign(999, user.id)
    assert (await client.get(f"/sub/{missing}")).status_code == 404
