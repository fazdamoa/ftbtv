"""/link HTML page (CSRF, rate limit, approve/deny) and the admin CLI."""

import io
import re

import pytest

from app.auth import service as auth
from app.auth.link import CSRF_COOKIE
from app.db import sessionmaker
from app.models import DeviceCode, Invite, Session, User

PW = "correct horse battery"


@pytest.fixture(autouse=True)
def _reset_auth_state():
    auth.reset_state()
    yield
    auth.reset_state()


async def make_user(username="carol", password=PW):
    async with sessionmaker()() as db:
        u = await auth.create_user(db, username, password)
        await db.commit()
        return u


def _csrf(html: str) -> str:
    return re.search(r"name=csrf value='([^']+)'", html).group(1)


async def _open(client, code=""):
    r = await client.get("/link", params={"code": code} if code else None)
    assert r.status_code == 200
    assert r.headers["content-type"].startswith("text/html")
    return r, _csrf(r.text)


async def test_link_get_renders_prefilled_and_sets_csrf(client):
    r, token = await _open(client, "abcd2345")
    assert "value='ABCD-2345'" in r.text
    assert r.cookies.get(CSRF_COOKIE) == token
    cookie = r.headers["set-cookie"].lower()
    assert "httponly" in cookie and "samesite=strict" in cookie and "path=/link" in cookie
    assert "frame-ancestors 'none'" in r.headers["content-security-policy"]
    assert r.headers["cache-control"] == "no-store"
    assert "prefers-color-scheme:dark" in r.text and "<script" not in r.text


async def test_link_escapes_code(client):
    r = await client.get("/link", params={"code": "<script>x</script>"})
    assert "<script>" not in r.text


async def test_link_approve_flow(client):
    await make_user()
    d = (await client.post("/v1/auth/device/start", json={"deviceName": "Bedroom TV"})).json()
    _, token = await _open(client, d["userCode"])
    r = await client.post(
        "/link", data={"csrf": token, "code": d["userCode"], "username": "Carol", "password": PW, "action": "approve"}
    )
    assert r.status_code == 200, r.text
    assert "TV linked" in r.text and "Bedroom TV" in r.text
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.status_code == 200 and r.json()["user"]["username"] == "carol"


async def test_link_deny(client):
    await make_user()
    d = (await client.post("/v1/auth/device/start", json={"deviceName": "TV"})).json()
    _, token = await _open(client)
    r = await client.post(
        "/link", data={"csrf": token, "code": d["userCode"], "username": "carol", "password": PW, "action": "deny"}
    )
    assert r.status_code == 200 and "Denied" in r.text
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.json()["type"] == "access_denied"


async def test_link_csrf_required(client):
    await make_user()
    d = (await client.post("/v1/auth/device/start", json={"deviceName": "TV"})).json()
    _, token = await _open(client)
    form = {"code": d["userCode"], "username": "carol", "password": PW}
    # missing token
    r = await client.post("/link", data=form)
    assert r.status_code == 403
    # mismatched token
    r = await client.post("/link", data={**form, "csrf": token + "x"})
    assert r.status_code == 403
    # right token but no cookie (cross-site POST)
    client.cookies.clear()
    r = await client.post("/link", data={**form, "csrf": token})
    assert r.status_code == 403
    async with sessionmaker()() as db:
        from app.auth import security

        row = await db.get(DeviceCode, security.sha256_hex(d["deviceCode"]))
        assert row.approved_by is None


async def test_link_bad_credentials_and_unknown_code(client):
    await make_user()
    d = (await client.post("/v1/auth/device/start", json={"deviceName": "TV"})).json()
    _, token = await _open(client)
    r = await client.post(
        "/link", data={"csrf": token, "code": d["userCode"], "username": "carol", "password": "nopenope!!"}
    )
    assert r.status_code == 401 and "Wrong username or password" in r.text
    r = await client.post("/link", data={"csrf": token, "code": "ZZZZ-9999", "username": "carol", "password": PW})
    assert r.status_code == 400 and "unknown or has expired" in r.text


async def test_link_rate_limited(client):
    await make_user()
    d = (await client.post("/v1/auth/device/start", json={"deviceName": "TV"})).json()
    _, token = await _open(client)
    bad = {"csrf": token, "code": d["userCode"], "username": "carol", "password": "wrongwrongwrong"}
    for _ in range(5):
        assert (await client.post("/link", data=bad)).status_code == 401
    r = await client.post("/link", data={**bad, "password": PW})
    assert (
        r.status_code == 429
        and "Too many wrong passwords. Try again in 15 minutes." in r.text
        and int(r.headers["retry-after"]) > 0
    )
    # shared with the JSON login endpoint
    r = await client.post(
        "/v1/auth/login", json={"username": "carol", "password": PW, "deviceName": "x", "deviceKind": "phone"}
    )
    assert r.status_code == 429


# ── CLI ─────────────────────────────────────────────────────────────────────
async def test_cli_commands(monkeypatch, capsys):
    from app import cli

    async def run(argv, stdin=""):
        monkeypatch.setattr("sys.stdin", io.StringIO(stdin))
        await cli._run(cli.build_parser().parse_args(argv))

    await run(["create-admin", "Boss", "--password-stdin"], PW + "\n")
    async with sessionmaker()() as db:
        u = await auth.find_user(db, "boss")
        assert u.is_admin and u.password_hash.startswith("$argon2id$")
        exp = u.created_at.replace(year=u.created_at.year + 1)
        db.add(Session(id="s1", user_id=u.id, device_name="x", device_kind="phone", refresh_hash="h", expires_at=exp))
        await db.commit()

    with pytest.raises(SystemExit):
        await run(["create-admin", "boss", "--password-stdin"], PW + "\n")  # taken (case-insensitive)
    with pytest.raises(SystemExit):
        await run(["create-admin", "other", "--password-stdin"], "short\n")

    capsys.readouterr()
    await run(["invite", "--days", "2"])
    link, code = capsys.readouterr().out.strip().split("/join?code=")
    assert link == "http://test"
    async with sessionmaker()() as db:
        assert await db.get(Invite, code) is not None

    await run(["reset-password", "BOSS", "--password-stdin"], "another long password\n")
    async with sessionmaker()() as db:
        u = await db.get(User, u.id)
        from app.auth import security

        assert security.verify_password(u.password_hash, "another long password")
        assert (await db.get(Session, "s1")).revoked_at is not None
    with pytest.raises(SystemExit):
        await run(["reset-password", "ghost", "--password-stdin"], PW + "\n")
