"""Admin portal (/admin) and play history (play_events)."""

import re
from datetime import timedelta

import pytest
from sqlalchemy import select

from app.auth import service as auth
from app.db import sessionmaker
from app.models import Invite, Progress, Session, User, utcnow
from app.playback import history
from app.playback.models import PlayEvent
from tests.test_playback import H, _reset_state, fake_catalog, lib, play, ready  # noqa: F401, F811

PASSWORD = "correct horse battery"


@pytest.fixture
def clock(monkeypatch):
    now = [utcnow()]
    monkeypatch.setattr(history, "utcnow", lambda: now[0])
    return now


async def _events(user_id: int) -> list[PlayEvent]:
    async with sessionmaker()() as db:
        q = select(PlayEvent).where(PlayEvent.user_id == user_id).order_by(PlayEvent.started_at)
        return list((await db.execute(q)).scalars())


async def _progress(client, u, pos, event="tick", sid=None, item="m603", duration=8_160_000):
    body = {"itemId": item, "positionMs": pos, "durationMs": duration, "event": event}
    if sid:
        body["playSessionId"] = sid
    r = await client.post("/v1/progress", json=body, headers=H(u))
    assert r.status_code == 204


# ── play history ────────────────────────────────────────────────────────────
async def test_play_records_event_and_counts_real_watching(client, user, fake_catalog, ready, clock):  # noqa: F811
    r = await play(client, user)
    sid = r.json()["playSessionId"]
    [ev] = await _events(user.id)
    assert (ev.id, ev.purpose, ev.item_id, ev.quality, ev.watched_ms) == (sid, "local", "m603", "1080p · AAC", 0)

    clock[0] += timedelta(seconds=10)
    await _progress(client, user, 10_000, "start", sid)
    clock[0] += timedelta(seconds=10)
    await _progress(client, user, 20_000, sid=sid)
    clock[0] += timedelta(seconds=10)
    await _progress(client, user, 3_600_000, sid=sid)  # a seek: not watching
    clock[0] += timedelta(seconds=10)
    await _progress(client, user, 3_610_000, sid=sid)
    clock[0] += timedelta(seconds=10)
    await _progress(client, user, 3_600_000, sid=sid)  # rewind: nothing
    [ev] = await _events(user.id)
    assert ev.watched_ms == 30_000 and not ev.completed and ev.reports == 5
    clock[0] += timedelta(seconds=10)
    await _progress(client, user, 8_000_000, "end", sid)
    [ev] = await _events(user.id)
    assert ev.completed and ev.position_ms == 8_000_000


async def test_offline_viewing_is_credited_from_saved_progress(client, user, clock):
    async with sessionmaker()() as db:
        db.add(Progress(user_id=user.id, item_id="m603", position_ms=600_000, duration_ms=8_160_000))
        await db.commit()
    await _progress(client, user, 2_400_000, "stop")  # synced later, no play session
    [ev] = await _events(user.id)
    assert (ev.purpose, ev.start_position_ms, ev.watched_ms) == ("offline", 600_000, 1_800_000)
    clock[0] += timedelta(seconds=10)
    await _progress(client, user, 2_410_000)  # same sitting continues the row
    [ev] = await _events(user.id)
    assert ev.watched_ms == 1_810_000
    clock[0] += timedelta(hours=2)
    await _progress(client, user, 3_000_000)
    assert len(await _events(user.id)) == 2


async def test_download_is_logged_and_unknown_sessions_ignored(client, user, fake_catalog, ready, clock):  # noqa: F811
    r = await play(client, user, purpose="download")
    [ev] = await _events(user.id)
    assert ev.purpose == "download" and ev.start_position_ms == 0
    await _progress(client, user, 60_000, sid="00000000-0000-0000-0000-000000000000")
    assert len(await _events(user.id)) == 1
    await _progress(client, user, 60_000, sid=r.json()["playSessionId"])  # playing the downloaded file
    evs = await _events(user.id)
    assert [e.purpose for e in evs] == ["download", "offline"]


# ── portal ──────────────────────────────────────────────────────────────────
async def _account(name: str, is_admin: bool) -> User:
    async with sessionmaker()() as db:
        u = await auth.create_user(db, name, PASSWORD, is_admin=is_admin)
        await db.commit()
        return u


async def _login(client, username: str, password: str = PASSWORD):
    r = await client.get("/admin/login")
    csrf = re.search(r"name=csrf value='([^']+)'", r.text).group(1)
    return await client.post("/admin/login", data={"csrf": csrf, "username": username, "password": password})


def _csrf(html: str) -> str:
    return re.search(r"name=csrf value='([^']+)'", html).group(1)


async def test_requires_admin_sign_in(client):
    await _account("boss", True)
    await _account("kid", False)
    r = await client.get("/admin")
    assert r.status_code == 303 and r.headers["location"] == "/admin/login"
    r = await client.get("/admin/login")
    assert r.status_code == 200 and "script" not in r.headers["content-security-policy"]
    assert (await _login(client, "kid")).status_code == 403
    assert (await _login(client, "boss", "wrong password!")).status_code == 401
    r = await client.post("/admin/login", data={"csrf": "x", "username": "boss", "password": PASSWORD})
    assert r.status_code == 403  # no matching CSRF cookie
    r = await _login(client, "boss")
    assert r.status_code == 303 and r.headers["location"] == "/admin"
    assert "httponly" in r.headers["set-cookie"].lower() and "samesite=strict" in r.headers["set-cookie"].lower()
    async with sessionmaker()() as db:
        [s] = (await db.execute(select(Session).where(Session.device_kind == "web"))).scalars().all()
        assert s.device_name == "Admin portal" and s.expires_at <= utcnow() + timedelta(hours=12)
    r = await client.get("/admin")
    assert r.status_code == 200 and "Overview" in r.text


async def test_pages_render_with_history(client, user, fake_catalog, ready, lib, clock):  # noqa: F811
    boss = await _account("boss", True)
    sid = (await play(client, user)).json()["playSessionId"]
    for i in range(1, 8):
        clock[0] += timedelta(seconds=10)
        await _progress(client, user, i * 10_000, sid=sid)
    await play(client, user, "s1399:1:1", purpose="download")
    await _login(client, "boss")
    r = await client.get("/admin")
    assert r.status_code == 200
    assert "Watching now" in r.text and "The Matrix" in r.text and "alice" in r.text
    assert "<svg class=chart" in r.text and "Show as table" in r.text
    for path in ("/admin/users", f"/admin/users/{user.id}", f"/admin/users/{boss.id}", "/admin/invites"):
        r = await client.get(path)
        assert r.status_code == 200, path
    r = await client.get("/admin/activity?kind=download")
    assert "GoT" in r.text and "S1 · E1" in r.text and "The Matrix" not in r.text
    r = await client.get(f"/admin/activity?user={user.id}&page=2")
    assert r.status_code == 200 and "Nothing yet" in r.text
    assert (await client.get("/admin/users/999")).status_code == 404


async def test_admin_cookie_and_app_tokens_are_not_interchangeable(client):
    await _account("boss", True)
    r = await _login(client, "boss")
    cookie = r.cookies.get("ftbtv_admin") or client.cookies.get("ftbtv_admin")
    assert cookie
    # the portal cookie can't be exchanged for an app session
    r = await client.post("/v1/auth/refresh", json={"refreshToken": cookie})
    assert r.status_code == 401
    # and an app refresh token (even from a "web" login) can't be used as the portal cookie
    r = await client.post(
        "/v1/auth/login",
        json={"username": "boss", "password": PASSWORD, "deviceName": "Admin portal", "deviceKind": "web"},
    )
    refresh = r.json()["refreshToken"]
    client.cookies.clear()
    client.cookies.set("ftbtv_admin", refresh, path="/admin")
    r = await client.get("/admin")
    assert r.status_code == 303 and r.headers["location"] == "/admin/login"
    # an app session named like the portal can't be refreshed either (pre-namespace portal rows)
    r = await client.post("/v1/auth/refresh", json={"refreshToken": refresh})
    assert r.status_code == 401


async def test_actions_need_csrf_and_work(client, user):
    await _account("boss", True)
    await _login(client, "boss")
    page = await client.get(f"/admin/users/{user.id}")
    csrf = _csrf(page.text)
    assert (await client.post("/admin/invites", data={"csrf": "nope"})).status_code == 403
    r = await client.post("/admin/invites", data={"csrf": csrf}, headers={"Origin": "https://evil.example"})
    assert r.status_code == 403

    r = await client.post("/admin/invites", data={"csrf": csrf, "days": "7"})
    assert r.status_code == 303 and "/admin/invites?code=" in r.headers["location"]
    code = r.headers["location"].split("=", 1)[1]
    shown = (await client.get(r.headers["location"])).text
    assert f"http://test/join?code={code}" in shown and "<b>http://test/get</b>" in shown
    assert "<b>I have an invite</b> on Windows" in shown
    r = await client.post(f"/admin/invites/{code}/delete", data={"csrf": csrf})
    async with sessionmaker()() as db:
        assert await db.get(Invite, code) is None

    async with sessionmaker()() as db:
        await auth.create_session(db, await db.get(User, user.id), "Pixel", "phone")
    r = await client.post(f"/admin/users/{user.id}/disable", data={"csrf": csrf})
    assert r.status_code == 303
    async with sessionmaker()() as db:
        u = await db.get(User, user.id)
        assert u.disabled
        live = await auth.live_sessions(db, user.id)
        assert live == []
    await client.post(f"/admin/users/{user.id}/enable", data={"csrf": csrf})
    r = await client.post(f"/admin/users/{user.id}/password", data={"csrf": csrf, "password": "short"})
    assert "err=" in r.headers["location"]
    r = await client.post(f"/admin/users/{user.id}/password", data={"csrf": csrf, "password": "a much longer one"})
    assert "ok=" in r.headers["location"]
    async with sessionmaker()() as db:
        u = await db.get(User, user.id)
        assert not u.disabled
        assert await auth.authenticate(db, "alice", "a much longer one", "1.2.3.4")


async def test_cannot_lock_self_out_and_sign_out_ends_session(client):
    boss = await _account("boss", True)
    await _login(client, "boss")
    csrf = _csrf((await client.get("/admin")).text)
    r = await client.post(f"/admin/users/{boss.id}/disable", data={"csrf": csrf})
    assert "err=" in r.headers["location"]
    r = await client.post("/admin/logout", data={"csrf": csrf})
    assert r.status_code == 303
    assert (await client.get("/admin")).status_code == 303


async def test_demoted_or_disabled_admin_loses_portal(client):
    boss = await _account("boss", True)
    await _login(client, "boss")
    assert (await client.get("/admin")).status_code == 200
    async with sessionmaker()() as db:
        (await db.get(User, boss.id)).is_admin = False
        await db.commit()
    assert (await client.get("/admin")).status_code == 303


async def test_web_app_people_count_as_using_ftbtv(client):
    """Only sign-ins to the portal itself are left out of "last seen" and the device counts."""
    await _account("boss", True)
    web_user = await _account("webby", False)
    async with sessionmaker()() as db:
        await auth.create_session(db, await db.get(User, web_user.id), "Web app · Mac Safari", "web")
    await _login(client, "boss")
    page = (await client.get("/admin/users")).text
    row = page[page.index("webby") :].split("</tr>")[0]
    assert "just now" in row and "<td class='num sm-hide'>1</td>" in row
    own = page[page.index("<b>boss</b>") :].split("</tr>")[0]
    assert "never" in own and "<td class='num sm-hide'>0</td>" in own
    assert "1 / 2" in (await client.get("/admin")).text  # active people
    assert "last seen just now" in (await client.get(f"/admin/users/{web_user.id}")).text


async def test_lockout_message_on_the_portal(client):
    await _account("boss", True)
    for _ in range(5):
        await _login(client, "boss", "wrong password!")
    r = await _login(client, "boss")
    assert r.status_code == 429 and "Too many wrong passwords. Try again in 15 minutes." in r.text
    assert 890 <= int(r.headers["retry-after"]) <= 900
