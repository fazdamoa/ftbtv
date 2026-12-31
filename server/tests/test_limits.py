"""Nothing an outsider, a signed-in user or an upstream service sends may exhaust the server or break it for others."""

import asyncio
import gzip
import os
import shutil
import subprocess
import time

import httpx
import pytest
from sqlalchemy import select

from app.db import sessionmaker
from app.models import Progress
from app.playback.models import PlayEvent


def H(user):
    return {"X-Dev-User": str(user.id)}


# ── request bodies ──────────────────────────────────────────────────────────
class Upload:
    """A request straight into the ASGI app, so a test can count how much of the body was read."""

    def __init__(self, path: str, chunks: int, chunk: bytes = b"x" * 16_384, headers=(), ip="1.2.3.4"):
        self.chunks, self.chunk, self.read, self.sent = chunks, chunk, 0, []
        self.scope = {
            "type": "http", "method": "POST", "path": path, "raw_path": path.encode(), "query_string": b"",
            "headers": [(k.lower().encode(), v.encode()) for k, v in headers], "http_version": "1.1", "scheme": "http",
            "client": (ip, 1), "server": ("test", 80), "root_path": "",
        }  # fmt: skip

    async def receive(self):
        if self.read >= self.chunks:
            await asyncio.sleep(3600)
        self.read += 1
        return {"type": "http.request", "body": self.chunk, "more_body": self.read < self.chunks}

    async def send(self, message):
        self.sent.append(message)

    async def run(self, app) -> int:
        await asyncio.wait_for(app(self.scope, self.receive, self.send), 20)
        return self.sent[0]["status"]


CHUNKED = [("content-type", "application/json"), ("transfer-encoding", "chunked")]


async def test_declared_large_body_is_refused_unread():
    from app.main import create_app

    app = create_app()
    for path in ("/v1/auth/login", "/v1/auth/register", "/join", "/admin/login", "/nowhere", "/v1/me"):
        up = Upload(path, 5, headers=[("content-type", "application/json"), ("content-length", "500000000")])
        assert await up.run(app) == 413, path
        assert up.read == 0, path


async def test_chunked_body_is_cut_off_at_the_cap():
    from app.main import create_app

    up = Upload("/v1/auth/login", 1000, headers=CHUNKED)
    assert await up.run(create_app()) == 413
    assert up.read < 20  # of 16 MB offered, a few chunks were read


async def test_size_errors_match_the_client(client):
    big = b"x" * 200_000
    r = await client.post("/v1/auth/login", content=big, headers={"content-type": "application/json"})
    assert r.status_code == 413 and r.json()["type"] == "validation"
    assert r.headers["content-type"].startswith("application/problem+json") and r.headers["connection"] == "close"
    form = {"content-type": "application/x-www-form-urlencoded", "accept": "text/html"}
    for path in ("/join", "/link", "/admin/login"):
        r = await client.post(path, content=big, headers=form)
        assert r.status_code == 413 and r.headers["content-type"].startswith("text/html"), path
        assert "default-src 'none'" in r.headers["content-security-policy"]


async def test_multipart_is_refused(client):
    """No endpoint takes files, and the multipart parser writes large parts to /tmp."""
    for path in ("/join", "/link", "/admin/login", "/v1/auth/login"):
        assert (await client.post(path, files={"csrf": b"x"})).status_code == 415, path


async def test_too_many_form_fields_and_odd_json(client):
    r = await client.post("/join", content="a&" * 5000, headers={"content-type": "application/x-www-form-urlencoded"})
    assert r.status_code == 400
    for body in ("[" * 50_000, '{"username":' + "9" * 6000 + "}", b"\xff\xfe"):
        r = await client.post("/v1/auth/login", content=body, headers={"content-type": "application/json"})
        assert r.status_code == 400, body[:10]


async def test_parallel_uploads_cant_add_up(monkeypatch):
    from app import limits
    from app.main import create_app

    monkeypatch.setattr(limits, "READ_SECONDS", 1.0)
    app = create_app()
    # 40 uploads that stay just under the cap for one request and then stall
    ups = [Upload("/v1/auth/login", 7, headers=CHUNKED) for _ in range(40)]
    for up in ups:
        up.chunks, up.chunk = 99, b"x" * 16_384
        orig = up.receive

        async def stall(up=up, orig=orig):
            if up.read == 7:
                await asyncio.sleep(3600)
            return await orig()

        up.receive = stall
    peak = 0

    async def watch():
        nonlocal peak
        while True:
            peak = max(peak, limits.held_bytes())
            await asyncio.sleep(0.01)

    w = asyncio.create_task(watch())
    codes = await asyncio.gather(*(u.run(app) for u in ups))
    w.cancel()
    assert peak <= limits.MAX_PER_CLIENT + 16_384 and limits.held_bytes() == 0
    assert set(codes) == {408, 429}  # stalled ones time out, the rest are turned away at once
    ok = Upload("/v1/auth/login", 1, b"{}", CHUNKED, ip="5.6.7.8")
    assert await ok.run(app) == 400  # everybody else is unaffected (400: the body isn't a login)


# ── numbers ─────────────────────────────────────────────────────────────────
HUGE = 9_000_000_000_000_000_000


async def test_huge_progress_is_refused(client, user):
    for body in ({"positionMs": HUGE, "durationMs": 1}, {"positionMs": 1, "durationMs": HUGE}):
        r = await client.post("/v1/progress", json={"itemId": "m603", **body}, headers=H(user))
        assert r.status_code == 400 and r.json()["type"] == "validation"
    ok = {"itemId": "m603", "positionMs": 14 * 3_600_000, "durationMs": 15 * 3_600_000}  # the longest films there are
    assert (await client.post("/v1/progress", json=ok, headers=H(user))).status_code == 204


@pytest.mark.parametrize(
    "bad",
    ["m99999999999999999999", "s1:99999999999999999999", "s1:1:99999999999999999999", "m" + "9" * 5000, "m603\n", "m٣"],
)
def test_item_ids_are_bounded(bad):
    from app.ids import parse_item_id

    with pytest.raises(ValueError):
        parse_item_id(bad)


async def test_big_numbers_in_requests_never_reach_the_database(client, user, admin):
    big = "99999999999999999999"
    gets = [
        f"/v1/items/m{big}", f"/v1/items/s1/seasons/{big}", f"/v1/items/s1/seasons/-{big}", f"/v1/people/p{big}",
        f"/v1/browse/movie?genre={big}", f"/v1/browse/movie?genre=-{big}", f"/v1/browse/movie?page={big}",
        f"/v1/search?q=x&page={big}", f"/v1/watchlist?page={big}", f"/v1/library?page={big}",
        f"/v1/app/update?versionCode={big}", f"/v1/app/update?versionCode=-{big}",
    ]  # fmt: skip
    for path in gets:
        r = await client.get(path, headers=H(user))
        assert r.status_code in (400, 404), (path, r.status_code)
    for path in (f"/v1/watchlist/m{big}", f"/v1/follows/s{big}", f"/v1/watched/m{big}", f"/v1/dismissed/m{big}"):
        assert (await client.put(path, headers=H(user))).status_code in (400, 404), path
        assert (await client.delete(path, headers=H(user))).status_code in (400, 404), path
    r = await client.patch(f"/v1/admin/users/{big}", json={"disabled": True}, headers=H(admin))
    assert r.status_code in (400, 404)
    for sub in (f"{big}.en.-", f"st{big}.en.-", "9" * 5000 + ".en.-"):
        r = await client.post("/v1/subtitles/fetch", json={"subtitleId": sub}, headers=H(user))
        assert r.status_code in (400, 503), sub[:30]
    device = {"maxWidth": int(big), "maxHeight": int(big), "maxSizeBytes": int(big)}
    r = await client.post("/v1/items/m603/sources", json={"device": device}, headers=H(user))
    assert r.status_code == 400


def test_chart_survives_absurd_values():
    from app.admin import web

    days = [web.today()]
    t0 = time.monotonic()
    page = web.usage_chart(days, [("alice", "s1", [HUGE])], "x")
    assert time.monotonic() - t0 < 1 and len(page) < 20_000


async def test_admin_pages_survive_bad_rows(client, user):
    from datetime import datetime

    from tests.test_admin import _account, _login

    boss = await _account("boss", True)
    now = datetime.now()
    ids = ("m603", "m99999999999999999999", "s1:99999999999999999999:1", "junk")
    async with sessionmaker()() as db:
        for i, item in enumerate(ids):
            db.add(Progress(user_id=user.id, item_id=item, position_ms=HUGE, duration_ms=HUGE, updated_at=now))
            for kind in ("offline", "local"):
                db.add(
                    PlayEvent(
                        id=f"{kind}{i}",
                        user_id=user.id,
                        item_id=item,
                        purpose=kind,
                        started_at=now,
                        last_at=now,
                        start_position_ms=0,
                        position_ms=HUGE,
                        duration_ms=HUGE,
                        watched_ms=HUGE,
                        reports=1,
                        completed=False,
                    )  # fmt: skip
                )
        await db.commit()
    await _login(client, "boss")
    for path in ("/admin", "/admin/users", f"/admin/users/{user.id}", f"/admin/users/{boss.id}", "/admin/activity"):
        t0 = time.monotonic()
        r = await client.get(path)
        assert r.status_code == 200 and time.monotonic() - t0 < 2, path
        assert len(r.content) < 200_000, path
    for path in ("/v1/home", "/v1/mylist"):  # and the person's own pages
        assert (await client.get(path, headers=H(user))).status_code == 200, path
    big = "99999999999999999999"
    for path in (f"/admin/users/{big}", f"/admin/activity?user={big}"):
        assert (await client.get(path)).status_code in (400, 404), path


# ── upstream data ───────────────────────────────────────────────────────────
CUE = "1\n00:00:01,000 --> 00:00:02,000\nHi\n"


@pytest.mark.parametrize(
    "junk",
    ["\n" * 40_000, " \n" * 40_000, "<c " * 20_000, "{" * 60_000, " " * 60_000, "\t\n \n" * 20_000],
    ids=["blank", "spaces", "tags", "braces", "line", "mixed"],
)
def test_subtitle_conversion_is_linear(junk):
    from app.subtitles import convert

    vtt = f"WEBVTT\n\n00:01.000 --> 00:02.000\nHi {junk}x\n\n00:03.000 --> 00:04.000\nYo\n"
    ass = (
        "[Events]\nFormat: Start, End, Text\n"
        f"Dialogue: 0:00:01.00,0:00:02.00,Hi {junk.replace(chr(10), ' ')}x\nDialogue: 0:00:03.00,0:00:04.00,Yo\n"
    )
    for raw in (CUE + junk + "x\n\n" + CUE, vtt, ass):
        t0 = time.monotonic()
        out = convert.to_srt(raw.encode())
        assert time.monotonic() - t0 < 1.0
        assert "Hi" in out and "00:00:01,000 --> 00:00:02,000" in out


def test_gzip_bomb_is_refused():
    from app.subtitles import convert

    bomb = gzip.compress(b"\n" * 20_000_000)  # 20 KB
    with pytest.raises(convert.ConvertError, match="too large"):
        convert.to_srt(bomb)
    assert "Hi" in convert.to_srt(gzip.compress(CUE.encode()))
    with pytest.raises(convert.ConvertError):
        convert.to_srt(gzip.compress(CUE.encode())[:-12])


def test_release_names_are_cut_before_parsing():
    from app.acquisition.parsing import parse_release

    for name in ("Мо " * 500, "[" * 1500, "Мо a/" * 300, "S01E01 " * 220):
        t0 = time.monotonic()
        parse_release(name, name + ".mkv")
        assert time.monotonic() - t0 < 1.0, name[:20]
    # what matters is at both ends: the title first, the tags and the extension last
    long = (
        "Матрица / The Matrix (Лана Вачовски) [1999, США, " + "фантастика, боевик, " * 20 + "BDRemux 1080p] Dub + Eng"
    )
    a, _ = parse_release(long, "The.Matrix.1999." + "x" * 400 + ".2160p.HEVC.mp4")
    assert a.resolution == "1080p" and a.quality == "BluRay REMUX" and "en" in a.languages and a.container == "mp4"
    real = "The Matrix 1999 UHD BluRay 2160p TrueHD Atmos 7 1 DV HEVC REMUX-FraMeSToR"
    assert parse_release(real)[0].resolution == "2160p"


def test_review_cleanup_is_linear():
    from app.catalog.reviews import plain_text

    for piece in ("*a ", "<", "[", "![", "- ", "[a](", " ", "**a", "` ", "<br "):
        junk = piece * 60_000
        t0 = time.monotonic()
        plain_text("Great " + junk)
        assert time.monotonic() - t0 < 1.0, junk[:4]


class Endless(httpx.AsyncByteStream):
    """A response body that never stops."""

    def __init__(self, chunk: bytes):
        self.chunk, self.sent = chunk, 0

    async def __aiter__(self):
        while True:
            self.sent += len(self.chunk)
            assert self.sent < 60_000_000, "read far past any sensible limit"
            yield self.chunk


async def test_upstream_answers_are_capped():
    from app.acquisition.providers import TitleMeta
    from app.acquisition.providers.comet import CometProvider
    from app.acquisition.providers.torrentio import TorrentioProvider
    from app.clients.mdblist import MdblistClient, MdblistError
    from app.clients.opensubtitles import OpenSubtitlesClient, OpenSubtitlesError
    from app.clients.stremio_subs import StremioSubsClient, StremioSubsError
    from app.clients.tmdb import TmdbClient
    from app.ids import ItemId

    streams = []

    def handler(request):
        s = Endless(b" " * 65_536)
        streams.append(s)
        return httpx.Response(200, stream=s)

    t = httpx.MockTransport(handler)
    meta = TitleMeta(kind="movie", tmdb_id=603, imdb_id="tt0133093", title="The Matrix")
    assert await CometProvider("http://comet.test", 0, t).search(ItemId("movie", 603), meta) == []
    assert await TorrentioProvider("http://torrentio.test", 0, t).search(ItemId("movie", 603), meta) == []
    with pytest.raises(httpx.HTTPError):
        await TmdbClient("k", t).get("/movie/603", use_cache=False)
    with pytest.raises(MdblistError):
        await MdblistClient("k", t).get_title("movie", 603)
    with pytest.raises(StremioSubsError):
        await StremioSubsClient("https://subs.test", t).search("tt0133093")
    with pytest.raises(StremioSubsError):
        await StremioSubsClient("https://subs.test", t).fetch(1, None)
    with pytest.raises(OpenSubtitlesError):
        await OpenSubtitlesClient("k", "u", "p", transport=t).fetch_file("https://files.test/1")
    assert len(streams) == 7 and max(s.sent for s in streams) < 20_000_000


async def test_compressed_upstream_answer_is_capped_after_unpacking():
    from app.clients.capped import TooLarge, capped_request

    def handler(request):
        body = gzip.compress(b" " * 3_000_000) if request.url.path == "/bomb" else gzip.compress(b'{"a": 1}')
        return httpx.Response(200, headers={"content-encoding": "gzip"}, stream=httpx.ByteStream(body))

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://x") as http:
        with pytest.raises(TooLarge):
            await capped_request(http, "GET", "/bomb", max_bytes=1_000_000)
        r = await capped_request(http, "GET", "/ok", max_bytes=1_000_000)
        assert r.status_code == 200 and r.json() == {"a": 1}


async def test_one_malformed_result_doesnt_discard_the_rest():
    from app.acquisition.providers import TitleMeta
    from app.acquisition.providers.comet import CometProvider
    from app.acquisition.providers.torrentio import TorrentioProvider
    from app.ids import ItemId

    good = {
        "title": "The Matrix 1999 1080p\n👤 5 💾 1.5 GB ⚙️ x",
        "description": "The Matrix 1999 1080p",
        "infoHash": "a" * 40,
    }
    bad = [
        {**good, "infoHash": "b" * 40, "title": "The Matrix 1999 720p\n👤 5 💾 1.2.3 GB ⚙️ x"},
        {**good, "infoHash": "c" * 40, "title": "x\n👤 " + "9" * 5000 + " 💾 1 GB"},
        {**good, "infoHash": 5}, {**good, "title": 7, "description": 7}, None, "x", {"behaviorHints": 3, **good},
        {**good, "infoHash": "d" * 40, "behaviorHints": {"videoSize": "lots"}},
        {**good, "infoHash": "e" * 40, "behaviorHints": {"videoSize": 1e400}},
    ]  # fmt: skip

    def handler(request):
        import json

        return httpx.Response(200, content=json.dumps({"streams": [*bad, good]}))

    t = httpx.MockTransport(handler)
    meta = TitleMeta(kind="movie", tmdb_id=603, imdb_id="tt0133093", title="The Matrix")
    for p in (CometProvider("http://c.test", 0, t), TorrentioProvider("http://t.test", 0, t)):
        res = await p.search(ItemId("movie", 603), meta)
        assert "a" * 40 in {r.infohash for r in res}, p.name
        assert all(r.size is None or 0 <= r.size < 2**53 for r in res)
    assert next(r for r in res if r.infohash == "b" * 40).size is None  # kept, just without a size


async def test_searches_dont_block_other_requests(monkeypatch):
    """Parsing hundreds of names takes a while; the event loop keeps answering meanwhile."""
    from app.acquisition import search
    from app.acquisition.providers import RawResult, TitleMeta
    from app.ids import ItemId

    raws = [RawResult(infohash=f"{i:040x}", raw_title="Мо " * 100, size=None, provider="comet") for i in range(60)]

    class P:
        async def search(self, item, meta):
            return raws

    monkeypatch.setattr(search, "get_providers", lambda: [P()])
    gaps, last = [], time.monotonic()

    async def beat():
        nonlocal last
        while True:
            await asyncio.sleep(0.005)
            gaps.append(time.monotonic() - last)
            last = time.monotonic()

    b = asyncio.create_task(beat())
    t0 = time.monotonic()
    await search.search(ItemId("movie", 1), TitleMeta(kind="movie", tmdb_id=1, imdb_id="tt1", title="x"), fresh=True)
    took = time.monotonic() - t0
    b.cancel()
    assert took > 0.3 and max(gaps) < took / 2


FFMPEG = shutil.which("ffmpeg") or os.path.expanduser("~/.local/bin/ffmpeg")
FFPROBE = shutil.which("ffprobe") or os.path.expanduser("~/.local/bin/ffprobe")


@pytest.mark.skipif(not (os.path.exists(FFMPEG) and os.path.exists(FFPROBE)), reason="needs ffmpeg and ffprobe 7+")
async def test_ffprobe_never_gets_the_key_as_an_argument(tmp_path, set_env, caplog):
    """With the real ffprobe, behind a redirect as TorBox links have."""
    from app.acquisition import probe

    make = [FFMPEG, "-v", "error", "-f", "lavfi", "-i", "testsrc=d=1:s=320x240", "-c:v", "mpeg4"]
    for name in ("a.mkv", "a.mp4"):
        await asyncio.to_thread(subprocess.run, [*make, str(tmp_path / name)], check=True, timeout=30)
    (tmp_path / "list.mkv").write_text("#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:2,\nhttp://127.0.0.1:9/x.ts\n")
    args = tmp_path / "args"
    wrapper = tmp_path / "ffprobe"
    wrapper.write_text(f'#!/bin/sh\necho "$@" >> {args}\nenv >> {args}\nexec {FFPROBE} "$@"\n')
    wrapper.chmod(0o755)
    set_env(FFPROBE_PATH=str(wrapper))

    async def serve(reader, writer):
        path = (await reader.readline()).split()[1].decode()
        start = 0
        while (line := await reader.readline()) not in (b"\r\n", b""):
            if line.lower().startswith(b"range: bytes="):
                start = int(line.split(b"=")[1].split(b"-")[0])
        if path.startswith("/go/"):
            body = b""
            head = f"HTTP/1.1 302 Found\r\nLocation: {path[3:]}\r\nContent-Length: 0\r\n"
        else:
            data = (tmp_path / path.split("?")[0].strip("/")).read_bytes()
            body = data[start:]
            head = f"HTTP/1.1 206 Partial Content\r\nContent-Range: bytes {start}-{len(data) - 1}/{len(data)}\r\n"
            head += f"Accept-Ranges: bytes\r\nContent-Length: {len(body)}\r\n"
        writer.write(head.encode() + b"Connection: close\r\n\r\n" + body)
        writer.close()

    server = await asyncio.start_server(serve, "127.0.0.1", 0)
    base = f"http://127.0.0.1:{server.sockets[0].getsockname()[1]}/go"
    for name, container in (("a.mkv", "mkv"), ("a.mp4", "mp4")):
        s = probe.summarize(await probe.run_ffprobe(f"{base}/{name}?token=THE-SECRET-KEY"), name)
        assert s["video_codec"] == "mpeg4" and s["container"] == container and 900 <= s["duration_ms"] <= 1200
    with pytest.raises(RuntimeError) as e:  # a playlist isn't followed
        await probe.run_ffprobe(f"{base}/list.mkv?token=THE-SECRET-KEY")
    server.close()
    seen = args.read_text()
    assert seen.count("pipe:0") == 3 and "THE-SECRET-KEY" not in seen
    assert "THE-SECRET-KEY" not in str(e.value) and "THE-SECRET-KEY" not in caplog.text


# ── smaller things ──────────────────────────────────────────────────────────
def test_tokens_accept_only_their_exact_form(set_env):
    from app.playback import tokens as stream
    from app.subtitles import tokens as sub

    good, _ = stream.sign(42, 7, "6f9619ff-8b86-d011-b42d-00c04fc964ff")
    sgood, _ = sub.sign(42, 7)
    for mod, tok, err in ((stream, good, stream.StreamTokenError), (sub, sgood, sub.SubTokenError)):
        mod.verify(tok)
        a, b = tok.split(".")
        alt = b[:-1] + ("B" if b[-1] != "B" else "C")  # same bytes possible: unused low bits in the last character
        for bad in (f"{a}=.{b}", f"{a}==.{b}", f"{a}.{b}=", f"{a[:4]}!{a[4:]}.{b}", f"{a}\n.{b}", f" {tok}", tok + "%",
                    f"{a[:3]} {a[3:]}.{b}", f"{a}.{b}.x", f"{a}.{alt}", ""):  # fmt: skip
            with pytest.raises(err):
                mod.verify(bad)
        for i in range(64):  # every other last character is refused, also those that decode to the same bytes
            c = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"[i]
            if c != b[-1]:
                with pytest.raises(err):
                    mod.verify(f"{a}.{b[:-1]}{c}")


async def test_no_redirect_built_from_the_host_header(client):
    evil = {"host": "evil.example"}
    for path in ("/downloads", "/downloads/", "/static", "/static/", "/admin/", "/get/", "/v1/me/", "/join/"):
        r = await client.get(path, headers={**evil, "accept": "text/html"})
        assert "evil" not in r.headers.get("location", ""), path
        assert not r.headers.get("location", "/").startswith("//"), path
    r = await client.get("//evil.example/", headers={"accept": "text/html"})
    assert not r.headers.get("location", "/").startswith("//")
    assert (await client.get("/downloads")).status_code == 404


async def test_progress_and_requests_have_a_cap_per_user(client, user, admin, monkeypatch):
    from app.acquisition import service as acq
    from app.models import Job, utcnow

    async def fake(db, user_id, item):
        return Job(id="j", user_id=user_id, item_id=str(item), kind="request", status="queued", created_at=utcnow())

    monkeypatch.setattr(acq, "create_request", fake)
    body = {"itemId": "m603", "positionMs": 1000, "durationMs": 60_000}
    # an hour of two devices reporting every 10 s, in one go, is far more than anybody does
    codes = [(await client.post("/v1/progress", json=body, headers=H(user))).status_code for _ in range(310)]
    assert codes[:240] == [204] * 240 and codes[-1] == 429
    assert (await client.post("/v1/progress", json=body, headers=H(admin))).status_code == 204
    codes = [
        (await client.post("/v1/requests", json={"itemId": "m603"}, headers=H(user))).status_code for _ in range(70)
    ]
    assert codes[:40] == [200] * 40 and codes[-1] == 429
    async with sessionmaker()() as db:
        assert (await db.execute(select(Progress).where(Progress.user_id == user.id))).scalars().first()


async def test_only_one_of_many_simultaneous_refreshes_wins(client):
    from app.auth import service
    from tests.test_auth import login, make_user

    await make_user()
    for _ in range(3):
        service.reset_state()
        t = (await login(client)).json()
        rs = await asyncio.gather(
            *(client.post("/v1/auth/refresh", json={"refreshToken": t["refreshToken"]}) for _ in range(5))
        )
        assert sorted(r.status_code for r in rs) == [200, 401, 401, 401, 401]
        assert {r.json()["type"] for r in rs if r.status_code == 401} <= {"token_reused", "unauthorized"}
