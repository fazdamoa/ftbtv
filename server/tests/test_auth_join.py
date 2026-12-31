"""/join HTML page: create an account from an invite code in the browser."""

import re

import pytest
from sqlalchemy import select

from app.auth import service as auth
from app.auth.join import CSRF_COOKIE
from app.db import sessionmaker
from app.models import Invite, Session, User

PW = "correct horse battery"


@pytest.fixture(autouse=True)
def _reset_auth_state():
    auth.reset_state()
    yield
    auth.reset_state()


async def make_invite() -> str:
    async with sessionmaker()() as db:
        return (await auth.create_invite(db, None, 7)).code


async def _open(client, code=""):
    r = await client.get("/join", params={"code": code} if code else None)
    assert r.status_code == 200
    return r, re.search(r"name=csrf value='([^']+)'", r.text).group(1)


async def _submit(client, token, code, username="dana", pw=PW, pw2=None):
    data = {"csrf": token, "code": code, "username": username, "password": pw, "password2": pw if pw2 is None else pw2}
    return await client.post("/join", data=data)


async def test_join_get_prefills_code_and_sets_csrf(client):
    r, token = await _open(client, "abcdefghjkmn")
    assert "value='ABCD-EFGH-JKMN'" in r.text
    assert r.cookies.get(CSRF_COOKIE) == token
    cookie = r.headers["set-cookie"].lower()
    assert "httponly" in cookie and "samesite=strict" in cookie and "path=/join" in cookie
    assert "<script" not in r.text and r.headers["cache-control"] == "no-store"
    assert "frame-ancestors 'none'" in r.headers["content-security-policy"]


async def test_join_creates_account_and_uses_invite(client):
    code = await make_invite()
    _, token = await _open(client, code)
    r = await _submit(client, token, code.lower().replace("-", ""))
    assert r.status_code == 200, r.text
    assert "is ready" in r.text and "dana" in r.text
    async with sessionmaker()() as db:
        user = (await db.execute(select(User).where(User.username == "dana"))).scalar_one()
        assert not user.is_admin
        assert (await db.get(Invite, code)).used_by == user.id
        assert (await db.execute(select(Session).where(Session.user_id == user.id))).first() is None
    # The new account signs in through the API.
    r = await client.post("/v1/auth/login", json={"username": "dana", "password": PW})
    assert r.status_code == 200
    # The invite can't be used twice.
    r = await _submit(client, token, code, username="erin")
    assert r.status_code == 400 and "already used" in r.text


async def test_join_rejects_bad_input(client):
    code = await make_invite()
    _, token = await _open(client)
    r = await _submit(client, token, code, pw2=PW + "x")
    assert r.status_code == 400 and "don&#x27;t match" in r.text
    r = await _submit(client, token, code, pw="password12")
    assert r.status_code == 400 and "too common" in r.text
    r = await _submit(client, token, "ZZZZ-ZZZZ-ZZZZ")
    assert r.status_code == 400 and "unknown" in r.text
    # Nothing was consumed: the invite still works.
    async with sessionmaker()() as db:
        assert (await db.get(Invite, code)).used_by is None
    assert (await _submit(client, token, code)).status_code == 200


async def test_join_requires_csrf(client):
    code = await make_invite()
    r = await client.post(
        "/join", data={"csrf": "x", "code": code, "username": "dana", "password": PW, "password2": PW}
    )
    assert r.status_code == 403 and "expired" in r.text


async def test_join_rate_limited(client):
    _, token = await _open(client)
    for _ in range(10):
        await _submit(client, token, "ZZZZ-ZZZZ-ZZZZ")
    r = await _submit(client, token, "ZZZZ-ZZZZ-ZZZZ")
    assert r.status_code == 429


async def test_owner_name_is_shown_escaped(client, set_env):
    r, token = await _open(client)
    assert "the invite code the person who runs this server sent you" in r.text
    set_env(SERVER_OWNER="Alex <b>")
    r, token = await _open(client)
    assert "the invite code Alex &lt;b&gt; sent you" in r.text
    r = await _submit(client, token, "NOPE-NOPE-NOPE")
    assert r.status_code == 400 and "Ask Alex &lt;b&gt; for a new one." in r.text and "<b>" not in r.text


async def test_link_with_a_bad_code_says_so_at_once(client):
    code = await make_invite()
    r, token = await _open(client, code)
    assert "role=alert" not in r.text
    assert (await _submit(client, token, code)).status_code == 200
    used, _ = await _open(client, code)
    unknown, _ = await _open(client, "ZZZZ-ZZZZ-ZZZZ")
    alert = re.search(r"role=alert>([^<]+)<", used.text).group(1)
    assert "unknown, already used or expired" in alert
    assert re.search(r"role=alert>([^<]+)<", unknown.text).group(1) == alert  # nothing tells the two apart
    assert "role=alert" not in (await client.get("/join")).text


async def test_looking_at_codes_shares_the_limit_with_submitting_them(client):
    good = await make_invite()
    for _ in range(30):  # reloading a good link costs nothing
        assert (await client.get("/join", params={"code": good})).status_code == 200
    for i in range(10):
        r = await client.get("/join", params={"code": f"ZZZZ-ZZZZ-ZZ{i:02d}"})
        assert r.status_code == 200
    r = await client.get("/join", params={"code": good})  # over the limit: no answer about any code
    assert r.status_code == 429 and "Too many attempts. Try again in 60 minutes." in r.text
    assert int(r.headers["retry-after"]) > 3500
    body = {"inviteCode": good, "username": "dana", "password": PW, "deviceName": "p", "deviceKind": "phone"}
    assert (await client.post("/v1/auth/register", json=body)).status_code == 429
