"""Playback: /v1/play, stream tokens, /s redirect + link cache + self-heal, sources/requests/jobs, progress,
watched, app update. catalog.service and acquisition.service are monkeypatched."""

import hashlib
import logging
import time
from datetime import date, timedelta

import httpx
import pytest
import respx
from httpx import ASGITransport, AsyncClient

from app.acquisition import service as acq
from app.auth import service as auth
from app.catalog import service as cat
from app.db import sessionmaker
from app.ids import ItemId, parse_item_id
from app.models import Episode, Job, Progress, Season, Title, Torrent, Version, utcnow
from app.playback import links, tokens
from app.playback import service as pb
from app.schemas import Card, SourceInfo

TB = "https://api.torbox.app/v1/api"
CDN = "https://cdn.torbox.example/dl/abc?token=cdn-secret"


@pytest.fixture(autouse=True)
def _reset_state():
    auth.reset_state()
    links.reset_state()
    pb.reset_state()
    yield
    auth.reset_state()
    links.reset_state()
    pb.reset_state()


def H(u) -> dict:
    return {"X-Dev-User": str(u.id)}


def source(sid="v1") -> SourceInfo:
    return SourceInfo(
        source_id=sid, label="1080p · AAC", release_name="Movie.2020.1080p", cached=True, in_library=True, playable=True
    )


@pytest.fixture
async def lib():
    """A movie (m603) and a show (s1399) with 2 seasons; versions for the movie and S1E1."""
    today = date.today()
    async with sessionmaker()() as db:
        movie = Title(kind="movie", tmdb_id=603, title="The Matrix", logo_path="/mlogo.png")
        show = Title(kind="show", tmdb_id=1399, title="GoT", logo_path="/glogo.png")
        db.add_all([movie, show])
        await db.flush()
        db.add_all([Season(title_id=show.id, number=n, episode_count=3) for n in (0, 1, 2)])
        eps = []
        for s in (1, 2):
            for e in (1, 2, 3):
                aired = (today - timedelta(days=30)) if not (s == 2 and e == 3) else (today + timedelta(days=7))
                eps.append(Episode(title_id=show.id, season=s, number=e, air_date=aired.isoformat()))
        eps.append(Episode(title_id=show.id, season=0, number=1, air_date="2010-01-01"))
        db.add_all(eps)
        tor = Torrent(infohash="a" * 40, torbox_id=111, name="x", added_by="ftbtv")
        db.add(tor)
        await db.flush()
        vm = Version(
            title_id=movie.id,
            torrent_id=tor.id,
            file_id=3,
            file_name="m.mp4",
            container="mp4",
            duration_ms=8_160_000,
            source="ftbtv",
        )
        ve = Version(
            title_id=show.id,
            episode_id=eps[0].id,
            torrent_id=tor.id,
            file_id=4,
            file_name="e.mkv",
            container=None,
            source="ftbtv",
        )
        db.add_all([vm, ve])
        await db.commit()
        return {"movie": movie, "show": show, "torrent": tor, "vm": vm, "ve": ve, "eps": eps}


@pytest.fixture
def fake_catalog(monkeypatch, lib):
    calls = {"next_up": [], "card_for": []}

    async def card_for(db, user_id, item_id):
        calls["card_for"].append(item_id)
        it = parse_item_id(item_id)
        kind = "episode" if it.kind == "episode" else it.kind
        return Card(id=item_id, kind=kind, title=f"card {item_id}")

    async def next_up(db, user_id, show):
        calls["next_up"].append(show)
        return ItemId("episode", show.tmdb_id, 1, 2)

    async def next_episode(db, ep):
        return ItemId("episode", ep.tmdb_id, ep.season, ep.episode + 1) if ep.episode < 3 else None

    async def ensure_title(db, item):
        return lib["show"] if item.kind != "movie" else lib["movie"]

    async def ensure_season_episodes(db, show, season):
        from sqlalchemy import select

        q = select(Episode).where(Episode.title_id == show.id, Episode.season == season)
        return list((await db.execute(q)).scalars())

    for name, fn in [
        ("card_for", card_for),
        ("next_up", next_up),
        ("next_episode", next_episode),
        ("ensure_title", ensure_title),
        ("ensure_season_episodes", ensure_season_episodes),
    ]:
        monkeypatch.setattr(cat, name, fn)
    return calls


@pytest.fixture
def ready(monkeypatch, lib):
    """resolve_for_play → Ready(movie version or episode version)."""
    seen = {}

    async def resolve_for_play(db, user_id, item, device, purpose, source_id=None, exclude_source_ids=None, **kw):
        seen.update(item=item, device=device, purpose=purpose, source_id=source_id, exclude=exclude_source_ids)
        v = await db.get(Version, (lib["vm"] if item.kind == "movie" else lib["ve"]).id)
        return acq.Ready(version=v, source=source(f"v{v.id}"))

    monkeypatch.setattr(acq, "resolve_for_play", resolve_for_play)
    return seen


async def play(client, u, item_id="m603", **extra):
    body = {"itemId": item_id, "device": {"formFactor": "tv", "maxWidth": 3840, "maxHeight": 2160}, **extra}
    return await client.post("/v1/play", json=body, headers=H(u))


# ── /v1/play ────────────────────────────────────────────────────────────────
async def test_play_movie_ready(client, user, fake_catalog, ready, lib):
    r = await play(client, user, purpose="cast", sourceId="v9", excludeSourceIds=["v8"])
    assert r.status_code == 200, r.text
    p = r.json()
    assert p["status"] == "ready"
    assert p["mimeType"] == "video/mp4"
    assert p["streamUrl"].startswith("http://test/s/")
    assert len(p["streamUrl"].rsplit("/", 1)[1]) < 200
    assert p["expiresAt"].endswith("Z")
    assert p["resumePositionMs"] == 0 and p["durationMs"] == 8_160_000
    assert p["item"]["id"] == "m603" and p["next"] is None
    assert p["source"]["sourceId"] == f"v{lib['vm'].id}"
    assert p["showLogo"] == "https://image.tmdb.org/t/p/w500/mlogo.png"
    assert ready["purpose"] == "cast" and ready["source_id"] == "v9" and ready["exclude"] == ["v8"]
    assert ready["device"].max_width == 3840
    claims = tokens.verify(p["streamUrl"].rsplit("/", 1)[1])
    assert claims.version_id == lib["vm"].id and claims.user_id == user.id and claims.session_id is None


async def test_play_episode_has_next_and_matroska_default(client, user, fake_catalog, ready):
    p = (await play(client, user, "s1399:1:1")).json()
    assert p["mimeType"] == "video/x-matroska"  # container None, .mkv
    assert p["next"]["id"] == "s1399:1:2"
    assert p["showLogo"] == "https://image.tmdb.org/t/p/w500/glogo.png"
    assert p["durationMs"] is None
    assert p["creditsMs"] is None  # no Plex credits marker


async def test_play_reports_credits_marker(client, user, fake_catalog, ready):
    from app.playback.models import CreditsMark

    async with sessionmaker()() as db:
        db.add(CreditsMark(item_id="s1399:1:1", credits_ms=95_000))
        await db.commit()
    p = (await play(client, user, "s1399:1:1")).json()
    assert p["creditsMs"] == 95_000


@respx.mock
async def test_prepare_warms_source_and_link_without_a_play(client, user, fake_catalog, ready, lib):
    import asyncio

    from sqlalchemy import select

    from app.playback.models import PlayEvent

    route = respx.get(f"{TB}/torrents/requestdl").mock(return_value=_ok(CDN))
    body = {"itemId": "m603", "device": {"formFactor": "tv", "maxWidth": 3840, "maxHeight": 2160}}
    r = await client.post("/v1/prepare", json=body, headers=H(user))
    assert r.status_code == 202
    for _ in range(50):
        if route.call_count:
            break
        await asyncio.sleep(0.02)
    assert route.call_count == 1 and ready["item"] == parse_item_id("m603")
    async with sessionmaker()() as db:  # no play history for a warm-up
        assert (await db.execute(select(PlayEvent))).scalars().all() == []
    # the real play's stream link is now served from the link cache
    p = (await play(client, user)).json()
    r = await client.get(p["streamUrl"].removeprefix("http://test"))
    assert r.status_code == 302 and route.call_count == 1
    bad = await client.post("/v1/prepare", json={"itemId": "s1399"}, headers=H(user))
    assert bad.status_code == 400


async def test_play_show_uses_next_up(client, user, fake_catalog, ready):
    p = (await play(client, user, "s1399")).json()
    assert fake_catalog["next_up"] == [ItemId("show", 1399)]
    assert ready["item"] == ItemId("episode", 1399, 1, 2)
    assert p["item"]["id"] == "s1399:1:2"


async def test_play_show_nothing_aired(client, user, fake_catalog, ready, monkeypatch):
    async def none(db, user_id, show):
        return None

    monkeypatch.setattr(cat, "next_up", none)
    r = await play(client, user, "s1399")
    assert r.status_code == 404 and r.json()["type"] == "no_source"


async def test_play_season_next_up(client, user, fake_catalog, ready):
    await play(client, user, "s1399:2")
    assert ready["item"] == ItemId("episode", 1399, 2, 1)
    async with sessionmaker()() as db:
        db.add(Progress(user_id=user.id, item_id="s1399:2:1", show_tmdb_id=1399, watched=True))
        db.add(Progress(user_id=user.id, item_id="s1399:1:2", show_tmdb_id=1399, position_ms=60_000, duration_ms=10**6))
        await db.commit()
    await play(client, user, "s1399:2")
    assert ready["item"] == ItemId("episode", 1399, 2, 2)  # first unwatched aired
    await play(client, user, "s1399:1")
    assert ready["item"] == ItemId("episode", 1399, 1, 2)  # in progress wins


async def test_play_pending_and_no_source(client, user, fake_catalog, monkeypatch):
    async def pending(db, user_id, item, *a, **kw):
        j = Job(id="job-1", user_id=user_id, item_id=str(item), kind="play", status="searching")
        j.created_at = j.updated_at = utcnow()
        return acq.Pending(job=j)

    monkeypatch.setattr(acq, "resolve_for_play", pending)
    r = await play(client, user)
    assert r.status_code == 202
    body = r.json()
    assert body["status"] == "pending" and body["pollAfterMs"] == 2000
    assert body["job"]["jobId"] == "job-1" and body["job"]["status"] == "searching"
    assert body["job"]["createdAt"].endswith("Z")

    async def nosrc(*a, **kw):
        return acq.NoSource(detail="Nothing cached that this TV can play")

    monkeypatch.setattr(acq, "resolve_for_play", nosrc)
    r = await play(client, user)
    assert r.status_code == 404
    assert r.json()["type"] == "no_source" and "Nothing cached" in r.json()["detail"]


async def test_play_validation(client, user):
    r = await play(client, user, "x123")
    assert r.status_code == 400 and r.json()["type"] == "validation"
    assert (await client.post("/v1/play", json={"itemId": "m603"})).status_code == 401


@pytest.mark.parametrize(
    "position,duration,watched,expected",
    [
        (0, 0, False, 0),
        (29_999, 100_000, False, 0),
        (30_000, 100_000, False, 30_000),
        (94_999, 100_000, False, 94_999),
        (95_000, 100_000, False, 0),
        (50_000, 100_000, True, 0),
        (40_000, 0, False, 40_000),
    ],
)
async def test_resume_rules(client, user, fake_catalog, ready, position, duration, watched, expected):
    async with sessionmaker()() as db:
        db.add(Progress(user_id=user.id, item_id="m603", position_ms=position, duration_ms=duration, watched=watched))
        await db.commit()
    assert (await play(client, user)).json()["resumePositionMs"] == expected


# ── stream token ────────────────────────────────────────────────────────────
def test_stream_token_roundtrip_tamper_expiry(monkeypatch):
    sid = "6f1f7a0e-4b8e-4d7e-9f4c-3a1b2c3d4e5f"
    tok, exp = tokens.sign(42, 7, sid)
    assert len(tok) < 200
    c = tokens.verify(tok)
    assert (c.version_id, c.user_id, c.session_id, c.expires_at) == (42, 7, sid, exp)
    assert exp - time.time() > 11.9 * 3600
    p, m = tok.split(".")
    for bad in [p[:-1] + ("A" if p[-1] != "A" else "B") + "." + m, p + "." + m[::-1], "garbage", "a.b", ""]:
        with pytest.raises(tokens.StreamTokenError) as ei:
            tokens.verify(bad)
        assert not ei.value.expired
    old, _ = tokens.sign(42, 7, sid, expires_at=int(time.time()) - 1)
    with pytest.raises(tokens.StreamTokenError) as ei:
        tokens.verify(old)
    assert ei.value.expired
    # other key → invalid
    from app import config

    monkeypatch.setenv("SECRET_KEY", "another-secret-key-entirely-xxxxxxxx")
    config.get_settings.cache_clear()
    with pytest.raises(tokens.StreamTokenError):
        tokens.verify(tok)


def test_stream_token_requires_session_outside_dev(monkeypatch):
    from app import config

    tok, _ = tokens.sign(1, 1, None)  # dev bypass on in tests
    monkeypatch.setenv("DEV_AUTH_BYPASS", "false")
    config.get_settings.cache_clear()
    with pytest.raises(ValueError):
        tokens.sign(1, 1, None)
    with pytest.raises(tokens.StreamTokenError):
        tokens.verify(tok)


# ── /s redirect ─────────────────────────────────────────────────────────────
def _ok(data):
    return httpx.Response(200, json={"success": True, "data": data})


@respx.mock
async def test_stream_redirect_and_link_cache(client, user, lib, caplog):
    caplog.set_level(logging.DEBUG)
    route = respx.get(f"{TB}/torrents/requestdl").mock(return_value=_ok(CDN))
    tok, _ = tokens.sign(lib["vm"].id, user.id, None)
    r = await client.get(f"/s/{tok}")
    assert r.status_code == 302
    assert r.headers["location"] == CDN and r.headers["cache-control"] == "no-store"
    params = route.calls[0].request.url.params
    assert params["torrent_id"] == "111" and params["file_id"] == "3"
    r = await client.head(f"/s/{tok}")
    assert r.status_code == 302 and r.headers["location"] == CDN
    assert route.call_count == 1  # cached
    assert "cdn-secret" not in caplog.text and "test-torbox-key" not in caplog.text


@respx.mock
async def test_stream_link_cache_expires(client, user, lib, monkeypatch):
    now = [100.0]
    monkeypatch.setattr(links, "_clock", lambda: now[0])
    route = respx.get(f"{TB}/torrents/requestdl").mock(return_value=_ok(CDN))
    tok, _ = tokens.sign(lib["vm"].id, user.id, None)
    await client.get(f"/s/{tok}")
    now[0] += 1801
    await client.get(f"/s/{tok}")
    assert route.call_count == 2


async def test_stream_expired_and_invalid(client, user, lib):
    old, _ = tokens.sign(lib["vm"].id, user.id, None, expires_at=int(time.time()) - 5)
    r = await client.get(f"/s/{old}")
    assert r.status_code == 410 and r.json()["type"] == "expired_token"
    tok, _ = tokens.sign(lib["vm"].id, user.id, None)
    r = await client.get(f"/s/{tok[:-3]}abc")
    assert r.status_code == 401
    ghost, _ = tokens.sign(99999, user.id, None)
    r = await client.get(f"/s/{ghost}")
    assert r.status_code == 404 and r.json()["type"] == "source_gone"


@respx.mock
async def test_stream_rejects_revoked_session(client, lib, fake_catalog, ready):
    respx.get(f"{TB}/torrents/requestdl").mock(return_value=_ok(CDN))
    async with sessionmaker()() as db:
        u = await auth.create_user(db, "carol", "correct horse battery")
        await db.commit()
    t = (
        await client.post(
            "/v1/auth/login",
            json={"username": "carol", "password": "correct horse battery", "deviceName": "P", "deviceKind": "phone"},
        )
    ).json()
    hdr = {"Authorization": f"Bearer {t['accessToken']}"}
    p = (await client.post("/v1/play", json={"itemId": "m603", "device": {}}, headers=hdr)).json()
    claims = tokens.verify(p["streamUrl"].rsplit("/", 1)[1])
    assert claims.session_id is not None and claims.user_id == u.id
    path = "/s/" + p["streamUrl"].rsplit("/", 1)[1]
    assert (await client.get(path)).status_code == 302
    await client.post("/v1/auth/logout", headers=hdr)
    assert (await client.get(path)).status_code == 401


@respx.mock
async def test_stream_self_heals_when_torrent_gone(client, user, lib, monkeypatch):
    healed = {}

    async def ensure_torrent_live(db, torrent):
        healed["torrent"] = torrent.infohash
        return 222

    async def file_id_for(db, version):
        return 9

    monkeypatch.setattr(acq, "ensure_torrent_live", ensure_torrent_live)
    monkeypatch.setattr(acq, "file_id_for", file_id_for)

    def requestdl(request):
        if request.url.params["torrent_id"] == "111":
            return httpx.Response(200, json={"success": False, "error": "DATABASE_ERROR", "detail": "not found"})
        assert request.url.params["file_id"] == "9"
        return _ok(CDN)

    route = respx.get(f"{TB}/torrents/requestdl").mock(side_effect=requestdl)
    tok, _ = tokens.sign(lib["vm"].id, user.id, None)
    r = await client.get(f"/s/{tok}")
    assert r.status_code == 302 and r.headers["location"] == CDN
    assert healed["torrent"] == "a" * 40 and route.call_count == 2


@respx.mock
async def test_stream_heals_when_no_torbox_id_and_source_gone(client, user, lib, monkeypatch):
    async with sessionmaker()() as db:
        (await db.get(Torrent, lib["torrent"].id)).torbox_id = None
        await db.commit()
    route = respx.get(f"{TB}/torrents/requestdl").mock(return_value=_ok(CDN))

    async def gone(db, torrent):
        return None

    async def never(db, version):  # pragma: no cover
        raise AssertionError

    monkeypatch.setattr(acq, "ensure_torrent_live", gone)
    monkeypatch.setattr(acq, "file_id_for", never)
    tok, _ = tokens.sign(lib["vm"].id, user.id, None)
    r = await client.get(f"/s/{tok}")
    assert r.status_code == 404 and r.json()["type"] == "source_gone"
    assert route.call_count == 0


@respx.mock
async def test_stream_heal_then_failure_is_source_gone(client, user, lib, monkeypatch):
    async def live(db, torrent):
        return 333

    async def fid(db, version):
        return 3

    monkeypatch.setattr(acq, "ensure_torrent_live", live)
    monkeypatch.setattr(acq, "file_id_for", fid)
    respx.get(f"{TB}/torrents/requestdl").mock(
        return_value=httpx.Response(200, json={"success": False, "error": "NOT_FOUND", "detail": "x"})
    )
    tok, _ = tokens.sign(lib["vm"].id, user.id, None)
    r = await client.get(f"/s/{tok}")
    assert r.status_code == 404 and r.json()["type"] == "source_gone"


@respx.mock
async def test_stream_transient_torbox_error_is_502(client, user, lib, monkeypatch):
    async def never(*a):  # pragma: no cover
        raise AssertionError("must not heal on transient errors")

    monkeypatch.setattr(acq, "ensure_torrent_live", never)
    respx.get(f"{TB}/torrents/requestdl").mock(return_value=httpx.Response(429, json={"detail": "slow"}))
    tok, _ = tokens.sign(lib["vm"].id, user.id, None)
    r = await client.get(f"/s/{tok}")
    assert r.status_code == 502
    assert "test-torbox-key" not in r.text


# ── sources / requests / jobs ───────────────────────────────────────────────
async def test_sources(client, user, monkeypatch):
    seen = {}

    async def list_sources(db, item, device, purpose):
        seen.update(item=item, purpose=purpose, form=device.form_factor)
        return [source("a"), source("b")]

    monkeypatch.setattr(acq, "list_sources", list_sources)
    r = await client.post(
        "/v1/items/s1399:1:2/sources", json={"device": {"formFactor": "phone"}, "purpose": "cast"}, headers=H(user)
    )
    assert r.status_code == 200
    assert [s["sourceId"] for s in r.json()["sources"]] == ["a", "b"]
    assert seen == {"item": ItemId("episode", 1399, 1, 2), "purpose": "cast", "form": "phone"}
    r = await client.post("/v1/items/s1399/sources", json={}, headers=H(user))
    assert r.status_code == 400


async def test_requests_and_jobs(client, user, admin, monkeypatch):
    async def create_request(db, user_id, item):
        j = Job(id=f"req-{item}", user_id=user_id, item_id=str(item), kind="request", status="queued")
        db.add(j)
        await db.commit()
        return j

    monkeypatch.setattr(acq, "create_request", create_request)
    r = await client.post("/v1/requests", json={"itemId": "m603"}, headers=H(user))
    assert r.status_code == 200
    j = r.json()
    assert j["jobId"] == "req-m603" and j["kind"] == "request" and j["status"] == "queued"
    assert j["createdAt"].endswith("Z") and j["updatedAt"].endswith("Z")

    async with sessionmaker()() as db:
        base = utcnow()
        for i in range(55):
            db.add(
                Job(id=f"j{i:02d}", user_id=user.id, item_id="m1", kind="play", created_at=base + timedelta(seconds=i))
            )
        db.add(Job(id="other", user_id=admin.id, item_id="m2", kind="play"))
        await db.commit()
    lst = (await client.get("/v1/requests", headers=H(user))).json()
    assert len(lst) == 50 and lst[0]["jobId"] == "j54" and "other" not in [x["jobId"] for x in lst]

    assert (await client.get("/v1/jobs/j00", headers=H(user))).status_code == 200
    r = await client.get("/v1/jobs/other", headers=H(user))
    assert r.status_code == 404 and r.json()["type"] == "not_found"
    assert (await client.get("/v1/jobs/j00", headers=H(admin))).status_code == 200
    assert (await client.get("/v1/jobs/nope", headers=H(admin))).status_code == 404


# ── progress / watched ──────────────────────────────────────────────────────
async def _progress(user, item_id) -> Progress | None:
    async with sessionmaker()() as db:
        return await db.get(Progress, (user.id, item_id))


async def test_progress_ticks_watched_threshold_and_version(client, user, fake_catalog, ready, lib):
    p = (await play(client, user, "s1399:1:1")).json()
    psid = p["playSessionId"]

    async def send(pos, dur=3_000_000, event="tick", item="s1399:1:1", sid=psid):
        body = {"itemId": item, "playSessionId": sid, "positionMs": pos, "durationMs": dur, "event": event}
        r = await client.post("/v1/progress", json=body, headers=H(user))
        assert r.status_code == 204, r.text

    await send(0, event="start")
    await send(120_000)
    row = await _progress(user, "s1399:1:1")
    assert row.position_ms == 120_000 and not row.watched and row.show_tmdb_id == 1399
    assert row.last_version_id == lib["ve"].id
    await send(2_699_999)  # 50 min episode: just under 90 %, 5 min left (more than credits)
    assert not (await _progress(user, "s1399:1:1")).watched
    await send(2_700_000)
    row = await _progress(user, "s1399:1:1")
    assert row.watched and row.play_count == 1
    await send(2_850_000, event="stop")
    assert (await _progress(user, "s1399:1:1")).play_count == 1  # no double count

    # end event marks watched regardless of position; unknown playSessionId leaves version unset
    await send(10_000, dur=0, event="end", item="m603", sid="bogus")
    row = await _progress(user, "m603")
    assert row.watched and row.play_count == 1 and row.last_version_id is None and row.show_tmdb_id is None


async def test_progress_counts_a_stop_in_the_credits(client, user, fake_catalog, ready):
    from app.playback.models import CreditsMark

    async def send(item, pos, dur):
        body = {"itemId": item, "positionMs": pos, "durationMs": dur, "event": "stop"}
        assert (await client.post("/v1/progress", json=body, headers=H(user))).status_code == 204

    await send("s1399:1:2", 47 * 60_000, 49 * 60_000)  # 2 min left of an episode (96 %... and credits)
    await send("s1399:1:3", 3_000_000 - 170_000, 3_000_000)  # 2:50 left, 94 %
    async with sessionmaker()() as db:
        db.add(CreditsMark(item_id="m603", credits_ms=26 * 60_000))  # a long credits roll
        await db.commit()
    await send("m603", 125 * 60_000, 150 * 60_000)  # 83 %: in the credits
    for item in ("s1399:1:2", "s1399:1:3", "m603"):
        assert (await _progress(user, item)).watched, item


async def test_progress_play_session_bound_to_item_and_user(client, user, admin, fake_catalog, ready):
    psid = (await play(client, user, "m603")).json()["playSessionId"]
    body = {"itemId": "s1399:1:1", "playSessionId": psid, "positionMs": 1000, "durationMs": 10_000}
    await client.post("/v1/progress", json=body, headers=H(user))
    assert (await _progress(user, "s1399:1:1")).last_version_id is None
    body = {"itemId": "m603", "playSessionId": psid, "positionMs": 1000, "durationMs": 10_000}
    await client.post("/v1/progress", json=body, headers=H(admin))
    assert (await _progress(admin, "m603")).last_version_id is None


async def test_progress_validation(client, user):
    r = await client.post("/v1/progress", json={"itemId": "s1399", "positionMs": 1}, headers=H(user))
    assert r.status_code == 400
    r = await client.post("/v1/progress", json={"itemId": "m1", "positionMs": 1, "event": "bogus"}, headers=H(user))
    assert r.status_code == 400 and r.json()["type"] == "validation"


async def test_watched_movie_and_episode(client, user, fake_catalog):
    async with sessionmaker()() as db:
        db.add(Progress(user_id=user.id, item_id="m603", position_ms=500_000, duration_ms=1_000_000))
        await db.commit()
    assert (await client.put("/v1/watched/m603", headers=H(user))).status_code == 204
    row = await _progress(user, "m603")
    assert row.watched and row.position_ms == 0 and row.play_count == 1
    await client.put("/v1/watched/m603", headers=H(user))
    assert (await _progress(user, "m603")).play_count == 1
    assert (await client.delete("/v1/watched/m603", headers=H(user))).status_code == 204
    assert not (await _progress(user, "m603")).watched
    await client.put("/v1/watched/s1399:2:3", headers=H(user))  # explicit episode: no aired check
    assert (await _progress(user, "s1399:2:3")).show_tmdb_id == 1399


async def test_watched_show_and_season_aired_only(client, user, fake_catalog):
    assert (await client.put("/v1/watched/s1399", headers=H(user))).status_code == 204
    async with sessionmaker()() as db:
        from sqlalchemy import select

        rows = (await db.execute(select(Progress).where(Progress.user_id == user.id))).scalars().all()
        ids = sorted(p.item_id for p in rows if p.watched)
    # seasons ≥1 only, unaired S2E3 excluded
    assert ids == ["s1399:1:1", "s1399:1:2", "s1399:1:3", "s1399:2:1", "s1399:2:2"]

    assert (await client.delete("/v1/watched/s1399:1", headers=H(user))).status_code == 204
    assert not (await _progress(user, "s1399:1:2")).watched
    assert (await _progress(user, "s1399:2:1")).watched
    await client.delete("/v1/watched/s1399", headers=H(user))
    assert not (await _progress(user, "s1399:2:1")).watched

    await client.put("/v1/watched/s1399:0", headers=H(user))  # specials only when asked explicitly
    assert (await _progress(user, "s1399:0:1")).watched


async def test_watched_rejects_bad_id(client, user):
    assert (await client.put("/v1/watched/zzz", headers=H(user))).status_code == 400


# ── app update + downloads ──────────────────────────────────────────────────
async def test_app_update_and_downloads(tmp_path, monkeypatch, user):
    from app import config

    apk_dir = tmp_path / "apks"
    apk_dir.mkdir()
    monkeypatch.setenv("APK_DIR", str(apk_dir))
    config.get_settings.cache_clear()
    (apk_dir / "ftbtv-3-0.3.0.apk").write_bytes(b"three")
    (apk_dir / "ftbtv-12-1.2.0.apk").write_bytes(b"twelve")
    (apk_dir / "ftbtv-12-1.2.0.txt").write_text("Bug fixes\n")
    (apk_dir / "ftbtv-99-bad name.apk").write_bytes(b"ignored")
    (apk_dir / "other.apk").write_bytes(b"ignored")

    from app.main import create_app

    async with AsyncClient(transport=ASGITransport(app=create_app()), base_url="http://test") as c:
        r = await c.get("/v1/app/update", params={"versionCode": 5}, headers=H(user))
        assert r.status_code == 200
        latest = r.json()["latest"]
        assert latest == {
            "versionCode": 12,
            "versionName": "1.2.0",
            "url": "http://test/downloads/ftbtv-12-1.2.0.apk",
            "sha256": hashlib.sha256(b"twelve").hexdigest(),
            "notes": "Bug fixes",
            "signature": None,
        }
        assert (await c.get("/v1/app/update", params={"versionCode": 12}, headers=H(user))).json() == {"latest": None}
        assert (await c.get("/v1/app/update", headers=H(user))).json()["latest"]["versionCode"] == 12
        d = await c.get("/downloads/ftbtv-12-1.2.0.apk")
        assert d.status_code == 200 and d.content == b"twelve"
        assert (await c.get("/downloads/nope.apk")).status_code == 404

        # sha cached by mtime/size: replaced file → new hash
        (apk_dir / "ftbtv-12-1.2.0.apk").write_bytes(b"twelve, rebuilt")
        r = await c.get("/v1/app/update", params={"versionCode": 5}, headers=H(user))
        assert r.json()["latest"]["sha256"] == hashlib.sha256(b"twelve, rebuilt").hexdigest()


def test_mime_for():
    assert pb.mime_for("mkv") == "video/x-matroska"
    assert pb.mime_for("mp4") == "video/mp4"
    assert pb.mime_for("webm") == "video/webm"
    assert pb.mime_for("ts") == "video/mp2t"
    assert pb.mime_for(None, "x.MP4") == "video/mp4"
    assert pb.mime_for("avi") == "video/x-matroska"


async def test_play_download_link_lasts_72h(client, user, fake_catalog, ready):
    import time as _t

    r = await play(client, user, purpose="download")
    assert r.status_code == 200 and ready["purpose"] == "download"
    claims = tokens.verify(r.json()["streamUrl"].rsplit("/", 1)[1])
    assert 71 * 3600 < claims.expires_at - _t.time() <= 72 * 3600


async def test_install_redirects_to_newest_apk(client, tmp_path, monkeypatch):
    from app import config

    d = tmp_path / "apks"
    d.mkdir()
    monkeypatch.setenv("APK_DIR", str(d))
    config.get_settings.cache_clear()
    assert (await client.get("/install")).status_code == 404
    for name in ("ftbtv-4-0.2.0.apk", "ftbtv-5-0.3.0.apk", "notes.txt"):
        (d / name).write_bytes(b"x")
    r = await client.get("/install")  # no auth needed
    assert r.status_code == 302 and r.headers["location"] == "http://test/downloads/ftbtv-5-0.3.0.apk"


async def test_app_update_windows(tmp_path, monkeypatch, user):
    from app import config

    d = tmp_path / "apks"
    d.mkdir()
    monkeypatch.setenv("APK_DIR", str(d))
    config.get_settings.cache_clear()
    files = {
        "ftbtv-20-2.0.0.apk": b"apk20",  # Android build with a higher code: never offered to Windows
        "ftbtv-20-2.0.0.txt": "android notes",
        "ftbtv-windows-2-1.0.1.exe": b"win2",
        "ftbtv-windows-10-1.1.0.exe": b"win10",  # 10 > 2 numerically
        "ftbtv-windows-10-1.1.0.txt": " Faster start-up \n",
        "ftbtv-windows-10-1.1.0.exe.sig": "A" * 86 + "==\n",
        "ftbtv-windows-99-bad name.exe": b"ignored",
        "ftbtv-windows-50-5.0.apk": b"ignored",  # wrong extension for either pattern
        "ftbtv-60-6.0.exe": b"ignored",
        "ftbtv-windows-x-1.0.exe": b"ignored",
    }
    for name, content in files.items():
        p = d / name
        p.write_bytes(content) if isinstance(content, bytes) else p.write_text(content)
    (d / "ftbtv-windows-70-7.0.exe").mkdir()  # a directory, not a file

    assert pb.APK_RE.match("ftbtv-windows-10-1.1.0.exe") is None
    assert pb.APK_RE.match("ftbtv-windows-10-1.1.0.apk") is None
    assert pb.WINDOWS_RE.match("ftbtv-20-2.0.0.apk") is None
    assert pb.WINDOWS_RE.match("ftbtv-20-2.0.0.exe") is None

    from app.main import create_app

    async with AsyncClient(transport=ASGITransport(app=create_app()), base_url="http://test") as c:

        async def upd(**params):
            r = await c.get("/v1/app/update", params=params, headers=H(user))
            assert r.status_code == 200, r.text
            return r.json()["latest"]

        win = await upd(versionCode=2, platform="windows")
        assert win == {
            "versionCode": 10,
            "versionName": "1.1.0",
            "url": "http://test/downloads/windows/ftbtv-windows-10-1.1.0.exe",
            "sha256": hashlib.sha256(b"win10").hexdigest(),
            "notes": "Faster start-up",
            "signature": "A" * 86 + "==",
        }
        (d / "ftbtv-windows-10-1.1.0.exe.sig").write_text("<not a signature>")
        assert (await upd(platform="windows"))["signature"] is None
        assert await upd(versionCode=10, platform="windows") is None
        assert await upd(versionCode=11, platform="windows") is None
        assert (await upd(platform="windows"))["versionCode"] == 10

        # Android unchanged, with or without platform
        android = await upd(versionCode=5)
        assert android["url"] == "http://test/downloads/ftbtv-20-2.0.0.apk" and android["notes"] == "android notes"
        assert await upd(versionCode=5, platform="android") == android

        r = await c.get("/v1/app/update", params={"versionCode": 1, "platform": "mac"}, headers=H(user))
        assert r.status_code == 400 and r.json()["type"] == "validation"
        assert (await c.get("/v1/app/update", params={"platform": "windows"})).status_code == 401

        # the update url downloads the installer, as an attachment, no auth
        dl = await c.get(win["url"])
        assert dl.status_code == 200 and dl.content == b"win10"
        assert dl.headers["content-type"] == "application/vnd.microsoft.portable-executable"
        cd = dl.headers["content-disposition"]
        assert cd.startswith("attachment") and 'filename="ftbtv-windows-10-1.1.0.exe"' in cd
        assert (await c.head(win["url"])).status_code == 200
        part = await c.get(win["url"], headers={"Range": "bytes=0-2"})
        assert part.status_code == 206 and part.content == b"win"
        for bad in ("ftbtv-windows-11-1.2.exe", "ftbtv-20-2.0.0.apk", "x.exe"):
            assert (await c.get(f"/downloads/windows/{bad}")).status_code == 404
        # APKs still come from the static mount
        assert (await c.get("/downloads/ftbtv-20-2.0.0.apk")).content == b"apk20"

        # sha cached by mtime/size: a rebuilt installer gets a new hash
        (d / "ftbtv-windows-10-1.1.0.exe").write_bytes(b"win10, rebuilt")
        assert (await upd(platform="windows"))["sha256"] == hashlib.sha256(b"win10, rebuilt").hexdigest()


async def test_install_windows_redirects_to_newest_installer(client, tmp_path, monkeypatch):
    from app import config

    d = tmp_path / "apks"
    d.mkdir()
    monkeypatch.setenv("APK_DIR", str(d))
    config.get_settings.cache_clear()
    (d / "ftbtv-5-0.3.0.apk").write_bytes(b"x")
    r = await client.get("/install/windows")  # only an APK: no Windows build yet
    assert r.status_code == 404 and "doesn't have the Windows app yet" in r.text
    for name in ("ftbtv-windows-1-1.0.0.exe", "ftbtv-windows-3-1.0.2.exe"):
        (d / name).write_bytes(b"x")
    r = await client.get("/install/windows")  # no auth needed
    assert r.status_code == 302
    assert r.headers["location"] == "http://test/downloads/windows/ftbtv-windows-3-1.0.2.exe"
    assert (await client.head("/install/windows")).status_code == 302
    r = await client.get("/install")  # Android link unaffected
    assert r.status_code == 302 and r.headers["location"] == "http://test/downloads/ftbtv-5-0.3.0.apk"
