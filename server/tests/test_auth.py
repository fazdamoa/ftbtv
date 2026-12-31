"""Auth: register/login/refresh rotation + reuse, logout, sessions, rate limit, admin, device flow, access checks."""

from datetime import timedelta

import pytest

from app.auth import security
from app.auth import service as auth
from app.db import sessionmaker
from app.models import DeviceCode, Invite, Session, User, utcnow

PW = "correct horse battery"


@pytest.fixture(autouse=True)
def _reset_auth_state():
    auth.reset_state()
    yield
    auth.reset_state()


async def make_user(username="carol", password=PW, is_admin=False) -> User:
    async with sessionmaker()() as db:
        u = await auth.create_user(db, username, password, is_admin=is_admin)
        await db.commit()
        return u


async def make_invite(days=7, expired=False) -> str:
    async with sessionmaker()() as db:
        inv = await auth.create_invite(db, None, days)
        if expired:
            inv.expires_at = utcnow() - timedelta(minutes=1)
            await db.commit()
        return inv.code


async def login(client, username="carol", password=PW, **extra):
    body = {"username": username, "password": password, "deviceName": "Pixel", "deviceKind": "phone", **extra}
    return await client.post("/v1/auth/login", json=body)


def bearer(tokens: dict) -> dict:
    return {"Authorization": f"Bearer {tokens['accessToken']}"}


# ── primitives ──────────────────────────────────────────────────────────────
def test_password_hash_is_argon2id():
    h = security.hash_password(PW)
    assert h.startswith("$argon2id$")
    assert security.verify_password(h, PW)
    assert not security.verify_password(h, PW + "x")
    assert not security.verify_password(None, PW)
    assert not security.verify_password("garbage", PW)


def test_username_and_password_rules():
    assert security.username_problem("ab")
    assert security.username_problem("a" * 33)
    assert security.username_problem("bad name")
    assert security.username_problem("émile")
    assert security.username_problem("ok_user.name-1") is None
    assert security.password_problem("123456789")
    assert security.password_problem("correct horse battery") is None


def test_password_rejects_common_repetitive_and_username():
    assert "common" in security.password_problem("1234567890")
    assert "common" in security.password_problem("Password12")  # case-insensitive
    assert "repetitive" in security.password_problem("aaaaaaaaaaaa")
    assert "repetitive" in security.password_problem("abababababab")
    assert "username" in security.password_problem("carol-is-great", "Carol")
    assert security.password_problem("carol-is-great", "bob") is None
    assert security.password_problem("tea at the lighthouse") is None


def test_codes_use_unambiguous_alphabet():
    for _ in range(200):
        c = security.new_user_code()
        assert len(c) == 9 and c[4] == "-"
        assert not set(c) & set("01OI")
    assert security.normalize_user_code("abcd 2345") == "ABCD-2345"
    assert security.normalize_invite_code("abcd-efgh-jkmn") == "ABCD-EFGH-JKMN"


def test_jwt_claims_and_expiry():
    t = security.encode_access_token(7, "sid-1", True)
    c = security.decode_access_token(t)
    assert (c.user_id, c.session_id, c.is_admin) == (7, "sid-1", True)
    with pytest.raises(security.TokenInvalid):
        security.decode_access_token(security.encode_access_token(7, "sid-1", False, lifetime_s=-10))
    with pytest.raises(security.TokenInvalid):
        security.decode_access_token(t[:-2] + ("A" if t[-2] != "A" else "B") + t[-1])


# ── register / login / me ───────────────────────────────────────────────────
async def test_register_with_invite_single_use(client):
    code = await make_invite()
    body = {"inviteCode": code.lower(), "username": "Dave", "password": PW, "deviceName": "TV", "deviceKind": "tv"}
    r = await client.post("/v1/auth/register", json=body)
    assert r.status_code == 200, r.text
    tok = r.json()
    assert tok["user"] == {"id": tok["user"]["id"], "username": "Dave", "isAdmin": False}
    assert tok["expiresIn"] == 900 and len(tok["refreshToken"]) >= 40

    r = await client.get("/v1/me", headers=bearer(tok))
    assert r.status_code == 200 and r.json()["username"] == "Dave"

    # invite already used
    body["username"] = "Eve"
    r = await client.post("/v1/auth/register", json=body)
    assert r.status_code == 400 and r.json()["type"] == "invite_invalid"
    assert r.headers["content-type"].startswith("application/problem+json")


async def test_register_rejects_bad_input(client):
    code = await make_invite()
    base = {"inviteCode": code, "username": "frank", "password": PW, "deviceName": "P", "deviceKind": "phone"}
    r = await client.post("/v1/auth/register", json={**base, "password": "short"})
    assert r.status_code == 400 and r.json()["type"] == "validation"
    r = await client.post("/v1/auth/register", json={**base, "username": "x y"})
    assert r.status_code == 400 and r.json()["type"] == "validation"
    r = await client.post("/v1/auth/register", json={**base, "inviteCode": "NOPE-NOPE-NOPE"})
    assert r.json()["type"] == "invite_invalid"
    expired = await make_invite(expired=True)
    r = await client.post("/v1/auth/register", json={**base, "inviteCode": expired})
    assert r.json()["type"] == "invite_invalid"
    # case-insensitive uniqueness
    await make_user("Frank")
    r = await client.post("/v1/auth/register", json=base)
    assert r.status_code == 400 and r.json()["type"] == "validation"
    async with sessionmaker()() as db:  # invite not consumed by the failed attempt
        assert (await db.get(Invite, code)).used_by is None


async def test_login_case_insensitive_and_invalid(client):
    await make_user("Carol")
    r = await login(client, "carol")
    assert r.status_code == 200 and r.json()["user"]["username"] == "Carol"
    r = await login(client, "carol", "wrong password!")
    assert r.status_code == 401 and r.json()["type"] == "invalid_credentials"
    r = await login(client, "nobody")
    assert r.status_code == 401 and r.json()["type"] == "invalid_credentials"


async def test_login_rate_limit_per_username_and_ip(client, monkeypatch, cf_header):
    await make_user()
    now = [1000.0]
    monkeypatch.setattr(auth, "_clock", lambda: now[0])
    for _ in range(5):
        assert (await login(client, password="wrong wrong wrong")).status_code == 401
    r = await login(client)  # even the right password is blocked now
    assert r.status_code == 429 and r.json()["type"] == "rate_limited"
    assert r.headers["retry-after"] == "900"
    assert r.json()["detail"] == "Too many wrong passwords. Try again in 15 minutes."
    now[0] += 14 * 60 + 1
    r = await login(client)
    assert r.headers["retry-after"] == "59" and r.json()["detail"].endswith("Try again in a minute.")
    now[0] -= 14 * 60 + 1
    # a different client IP isn't limited
    r = await client.post(
        "/v1/auth/login",
        json={"username": "carol", "password": PW, "deviceName": "x", "deviceKind": "phone"},
        headers={"CF-Connecting-IP": "203.0.113.9"},
    )
    assert r.status_code == 200
    now[0] += 15 * 60 + 1
    assert (await login(client)).status_code == 200


async def test_login_limit_per_account_across_ips(client, monkeypatch, cf_header):
    from app import ratelimit

    await make_user()
    now = [5000.0]
    monkeypatch.setattr(ratelimit, "_clock", lambda: now[0])

    def from_ip(i: int, password: str):
        body = {"username": "Carol", "password": password, "deviceName": "x", "deviceKind": "phone"}
        return client.post("/v1/auth/login", json=body, headers={"CF-Connecting-IP": f"203.0.113.{i}"})

    for i in range(auth.ACCOUNT_LOGIN_MAX_FAILURES):  # one guess per IP: the per-IP limits never trigger
        assert (await from_ip(i, "wrong wrong wrong")).status_code == 401
    r = await from_ip(200, PW)  # right password, fresh IP: the account is locked
    assert r.status_code == 429 and r.json()["type"] == "rate_limited"
    assert (await login(client, "dave")).status_code == 401  # other accounts unaffected
    now[0] += auth.ACCOUNT_LOGIN_WINDOW_SECONDS + 1
    assert (await from_ip(200, PW)).status_code == 200


async def test_register_and_reset_reject_weak_passwords(client):
    code = await make_invite()
    base = {"inviteCode": code, "username": "erin", "deviceName": "p", "deviceKind": "phone"}
    for pw in ("qwertyuiop", "erin123456", "zzzzzzzzzzzz"):
        r = await client.post("/v1/auth/register", json={**base, "password": pw})
        assert r.status_code == 400 and r.json()["type"] == "validation", pw
    assert (await client.post("/v1/auth/register", json={**base, "password": PW})).status_code == 200


async def test_disabled_user_cannot_login(client):
    u = await make_user()
    async with sessionmaker()() as db:
        (await db.get(User, u.id)).disabled = True
        await db.commit()
    assert (await login(client)).json()["type"] == "invalid_credentials"


# ── refresh rotation / reuse ────────────────────────────────────────────────
async def test_refresh_rotation_and_reuse_revokes(client):
    await make_user()
    t1 = (await login(client)).json()
    r = await client.post("/v1/auth/refresh", json={"refreshToken": t1["refreshToken"]})
    assert r.status_code == 200
    t2 = r.json()
    assert t2["refreshToken"] != t1["refreshToken"]
    assert (await client.get("/v1/me", headers=bearer(t2))).status_code == 200

    # replay the old refresh token → token_reused + session revoked
    r = await client.post("/v1/auth/refresh", json={"refreshToken": t1["refreshToken"]})
    assert r.status_code == 401 and r.json()["type"] == "token_reused"
    r = await client.post("/v1/auth/refresh", json={"refreshToken": t2["refreshToken"]})
    assert r.status_code == 401 and r.json()["type"] == "unauthorized"
    r = await client.get("/v1/me", headers=bearer(t2))
    assert r.status_code == 401  # access token dies with the session (cache invalidated in-process)


async def test_refresh_unknown_and_expired(client):
    await make_user()
    r = await client.post("/v1/auth/refresh", json={"refreshToken": "nope"})
    assert r.status_code == 401 and r.json()["type"] == "unauthorized"
    t = (await login(client)).json()
    async with sessionmaker()() as db:
        s = (await db.execute(Session.__table__.select())).first()
        row = await db.get(Session, s.id)
        row.expires_at = utcnow() - timedelta(seconds=1)
        await db.commit()
    r = await client.post("/v1/auth/refresh", json={"refreshToken": t["refreshToken"]})
    assert r.status_code == 401


async def test_refresh_slides_expiry(client):
    await make_user()
    t = (await login(client)).json()
    async with sessionmaker()() as db:
        row = (await db.execute(Session.__table__.select())).first()
        s = await db.get(Session, row.id)
        s.expires_at = utcnow() + timedelta(days=1)
        await db.commit()
    await client.post("/v1/auth/refresh", json={"refreshToken": t["refreshToken"]})
    async with sessionmaker()() as db:
        s = await db.get(Session, row.id)
        assert s.expires_at > utcnow() + timedelta(days=89)


# ── access token checks ─────────────────────────────────────────────────────
async def test_bad_and_expired_access_tokens(client):
    u = await make_user()
    t = (await login(client)).json()
    r = await client.get("/v1/me", headers={"Authorization": "Bearer garbage"})
    assert r.status_code == 401 and r.json()["type"] == "unauthorized"
    async with sessionmaker()() as db:
        sid = (await db.execute(Session.__table__.select())).first().id
    expired = security.encode_access_token(u.id, sid, False, lifetime_s=-5)
    assert (await client.get("/v1/me", headers={"Authorization": f"Bearer {expired}"})).status_code == 401
    # token for a session that doesn't exist
    ghost = security.encode_access_token(u.id, "00000000-0000-0000-0000-000000000000", False)
    assert (await client.get("/v1/me", headers={"Authorization": f"Bearer {ghost}"})).status_code == 401
    assert (await client.get("/v1/me", headers=bearer(t))).status_code == 200


async def test_session_cache_and_out_of_band_revocation(client, monkeypatch):
    await make_user()
    now = [5000.0]
    monkeypatch.setattr(auth, "_clock", lambda: now[0])
    t = (await login(client)).json()
    assert (await client.get("/v1/me", headers=bearer(t))).status_code == 200
    async with sessionmaker()() as db:  # revoke behind the cache's back (e.g. another process)
        row = (await db.execute(Session.__table__.select())).first()
        (await db.get(Session, row.id)).revoked_at = utcnow()
        await db.commit()
    assert (await client.get("/v1/me", headers=bearer(t))).status_code == 200  # cached
    now[0] += 31
    assert (await client.get("/v1/me", headers=bearer(t))).status_code == 401


async def test_disabled_user_access_token_rejected_immediately(client):
    u = await make_user()
    t = (await login(client)).json()
    async with sessionmaker()() as db:
        (await db.get(User, u.id)).disabled = True
        await db.commit()
    assert (await client.get("/v1/me", headers=bearer(t))).status_code == 401


async def test_last_seen_bumped_at_most_once_a_minute(client, monkeypatch):
    await make_user()
    now = [100.0]
    monkeypatch.setattr(auth, "_clock", lambda: now[0])
    t = (await login(client)).json()

    async def last_seen():
        async with sessionmaker()() as db:
            return (await db.execute(Session.__table__.select())).first().last_seen_at

    async with sessionmaker()() as db:
        row = (await db.execute(Session.__table__.select())).first()
        (await db.get(Session, row.id)).last_seen_at = utcnow() - timedelta(hours=1)
        await db.commit()
    await client.get("/v1/me", headers=bearer(t))
    first = await last_seen()
    assert first > utcnow() - timedelta(minutes=1)
    async with sessionmaker()() as db:
        (await db.get(Session, row.id)).last_seen_at = utcnow() - timedelta(hours=2)
        await db.commit()
    await client.get("/v1/me", headers=bearer(t))
    assert await last_seen() < utcnow() - timedelta(hours=1)  # throttled
    now[0] += 61
    await client.get("/v1/me", headers=bearer(t))
    assert await last_seen() > utcnow() - timedelta(minutes=1)


# ── logout / sessions ───────────────────────────────────────────────────────
async def test_logout_revokes_current_session_only(client):
    await make_user()
    a = (await login(client, deviceName="A")).json()
    b = (await login(client, deviceName="B")).json()
    r = await client.post("/v1/auth/logout", headers=bearer(a))
    assert r.status_code == 204
    assert (await client.get("/v1/me", headers=bearer(a))).status_code == 401
    assert (await client.get("/v1/me", headers=bearer(b))).status_code == 200
    r = await client.post("/v1/auth/refresh", json={"refreshToken": a["refreshToken"]})
    assert r.status_code == 401


async def test_sessions_list_and_revoke(client):
    await make_user()
    other = await make_user("mallory")
    a = (await login(client, deviceName="Phone")).json()
    b = (await login(client, deviceName="Living room", deviceKind="tv")).json()
    m = (await login(client, "mallory", deviceName="M")).json()
    r = await client.get("/v1/me/sessions", headers=bearer(a))
    assert r.status_code == 200
    sessions = r.json()
    assert {s["deviceName"] for s in sessions} == {"Phone", "Living room"}
    cur = [s for s in sessions if s["current"]]
    assert len(cur) == 1 and cur[0]["deviceName"] == "Phone"
    assert all(s["createdAt"].endswith("Z") and s["lastSeenAt"].endswith("Z") for s in sessions)
    tv = next(s for s in sessions if s["deviceKind"] == "tv")

    # can't revoke someone else's session
    msess = (await client.get("/v1/me/sessions", headers=bearer(m))).json()[0]["sessionId"]
    assert (await client.delete(f"/v1/me/sessions/{msess}", headers=bearer(a))).status_code == 404
    assert other.id

    r = await client.delete(f"/v1/me/sessions/{tv['sessionId']}", headers=bearer(a))
    assert r.status_code == 204
    assert (await client.get("/v1/me", headers=bearer(b))).status_code == 401
    assert len((await client.get("/v1/me/sessions", headers=bearer(a))).json()) == 1
    assert (await client.delete(f"/v1/me/sessions/{tv['sessionId']}", headers=bearer(a))).status_code == 404


# ── admin ───────────────────────────────────────────────────────────────────
async def test_admin_endpoints_require_admin(client):
    await make_user()
    t = (await login(client)).json()
    for method, path, body in [
        ("POST", "/v1/admin/invites", {"expiresInDays": 7}),
        ("GET", "/v1/admin/users", None),
        ("PATCH", "/v1/admin/users/1", {"disabled": True}),
    ]:
        r = await client.request(method, path, json=body, headers=bearer(t))
        assert r.status_code == 403 and r.json()["type"] == "forbidden", path
    assert (await client.get("/v1/admin/users")).status_code == 401


async def test_admin_invites_users_patch(client):
    await make_user("boss", is_admin=True)
    victim = await make_user("victim")
    adm = (await login(client, "boss")).json()
    assert adm["user"]["isAdmin"] is True
    r = await client.post("/v1/admin/invites", json={"expiresInDays": 3}, headers=bearer(adm))
    assert r.status_code == 200
    inv = r.json()
    assert inv["expiresAt"].endswith("Z") and len(inv["code"]) == 14
    r = await client.post(
        "/v1/auth/register",
        json={"inviteCode": inv["code"], "username": "newbie", "password": PW, "deviceName": "x", "deviceKind": "web"},
    )
    assert r.status_code == 200

    vt = (await login(client, "victim")).json()
    users = (await client.get("/v1/admin/users", headers=bearer(adm))).json()
    assert {u["username"] for u in users} == {"boss", "victim", "newbie"}
    v = next(u for u in users if u["username"] == "victim")
    assert v["disabled"] is False and v["lastSeenAt"].endswith("Z") and v["createdAt"].endswith("Z")

    r = await client.patch(f"/v1/admin/users/{victim.id}", json={"disabled": True}, headers=bearer(adm))
    assert r.status_code == 200 and r.json() == {"id": victim.id, "username": "victim", "isAdmin": False}
    assert (await client.get("/v1/me", headers=bearer(vt))).status_code == 401
    assert (await client.post("/v1/auth/refresh", json={"refreshToken": vt["refreshToken"]})).status_code == 401

    r = await client.patch(
        f"/v1/admin/users/{victim.id}", json={"disabled": False, "isAdmin": True}, headers=bearer(adm)
    )
    assert r.json()["isAdmin"] is True
    assert (await client.patch("/v1/admin/users/999", json={}, headers=bearer(adm))).status_code == 404
    me = adm["user"]["id"]
    r = await client.patch(f"/v1/admin/users/{me}", json={"isAdmin": False}, headers=bearer(adm))
    assert r.status_code == 400


async def test_admin_flag_comes_from_db_not_token(client):
    u = await make_user("boss", is_admin=True)
    t = (await login(client, "boss")).json()
    async with sessionmaker()() as db:
        (await db.get(User, u.id)).is_admin = False
        await db.commit()
    assert (await client.get("/v1/admin/users", headers=bearer(t))).status_code == 403


# ── device flow ─────────────────────────────────────────────────────────────
async def _age_last_poll(device_code: str, seconds: float = 6):
    async with sessionmaker()() as db:
        row = await db.get(DeviceCode, security.sha256_hex(device_code))
        if row.last_polled_at:
            row.last_polled_at -= timedelta(seconds=seconds)
        await db.commit()


async def test_device_flow_end_to_end(client):
    await make_user()
    r = await client.post("/v1/auth/device/start", json={"deviceName": "Shield TV"})
    assert r.status_code == 200
    d = r.json()
    assert d["expiresIn"] == 600 and d["interval"] == 5
    assert d["verificationUrl"] == "http://test/link"
    assert d["verificationUrlComplete"] == f"http://test/link?code={d['userCode']}"
    async with sessionmaker()() as db:  # stored hashed only
        assert await db.get(DeviceCode, d["deviceCode"]) is None
        assert await db.get(DeviceCode, security.sha256_hex(d["deviceCode"])) is not None

    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.status_code == 400 and r.json()["type"] == "authorization_pending"
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.status_code == 400 and r.json()["type"] == "slow_down"
    await _age_last_poll(d["deviceCode"])
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.json()["type"] == "authorization_pending"

    phone = (await login(client)).json()
    r = await client.post("/v1/auth/device/approve", json={"userCode": d["userCode"].lower()}, headers=bearer(phone))
    assert r.status_code == 204
    await _age_last_poll(d["deviceCode"])
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.status_code == 200, r.text
    tv = r.json()
    assert tv["user"]["username"] == "carol"
    sessions = (await client.get("/v1/me/sessions", headers=bearer(tv))).json()
    me = next(s for s in sessions if s["current"])
    assert me["deviceKind"] == "tv" and me["deviceName"] == "Shield TV"

    # one-shot
    await _age_last_poll(d["deviceCode"])
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.json()["type"] == "expired_token"
    r = await client.post("/v1/auth/device/approve", json={"userCode": d["userCode"]}, headers=bearer(phone))
    assert r.status_code == 404


async def test_device_flow_expired_unknown_denied(client):
    await make_user()
    phone = (await login(client)).json()
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": "whatever"})
    assert r.status_code == 400 and r.json()["type"] == "expired_token"

    d = (await client.post("/v1/auth/device/start", json={"deviceName": "TV"})).json()
    async with sessionmaker()() as db:
        row = await db.get(DeviceCode, security.sha256_hex(d["deviceCode"]))
        row.expires_at = utcnow() - timedelta(seconds=1)
        await db.commit()
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.json()["type"] == "expired_token"
    r = await client.post("/v1/auth/device/approve", json={"userCode": d["userCode"]}, headers=bearer(phone))
    assert r.status_code == 404 and r.json()["type"] == "not_found"

    d = (await client.post("/v1/auth/device/start", json={})).json()
    async with sessionmaker()() as db:
        await auth.device_deny(db, d["userCode"])
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.json()["type"] == "access_denied"


async def test_device_approve_requires_auth(client):
    d = (await client.post("/v1/auth/device/start", json={"deviceName": "TV"})).json()
    r = await client.post("/v1/auth/device/approve", json={"userCode": d["userCode"]})
    assert r.status_code == 401


async def test_device_start_without_body(client):
    r = await client.post("/v1/auth/device/start")
    assert r.status_code == 200 and r.json()["userCode"]


async def test_dev_bypass_logout_is_noop(client, user):
    r = await client.post("/v1/auth/logout", headers={"X-Dev-User": str(user.id)})
    assert r.status_code == 204


# ── changing your own password ──────────────────────────────────────────────
NEW = "a different long password"


async def test_change_own_password(client):
    await make_user()
    here, other = (await login(client)).json(), (await login(client)).json()
    # a TV approved but not signed in yet doesn't slip through either
    d = (await client.post("/v1/auth/device/start", json={"deviceName": "TV"})).json()
    await client.post("/v1/auth/device/approve", json={"userCode": d["userCode"]}, headers=bearer(other))
    body = {"currentPassword": PW, "newPassword": NEW}
    r = await client.post("/v1/me/password", json=body, headers=bearer(here))
    assert r.status_code == 204
    assert (await client.get("/v1/me", headers=bearer(here))).status_code == 200  # this device stays signed in
    assert (await client.post("/v1/auth/refresh", json={"refreshToken": here["refreshToken"]})).status_code == 200
    assert (await client.get("/v1/me", headers=bearer(other))).status_code == 401
    assert (await client.post("/v1/auth/refresh", json={"refreshToken": other["refreshToken"]})).status_code == 401
    r = await client.post("/v1/auth/device/poll", json={"deviceCode": d["deviceCode"]})
    assert r.status_code == 400 and r.json()["type"] == "access_denied"
    assert (await login(client)).status_code == 401
    assert (await login(client, password=NEW)).status_code == 200


async def test_change_own_password_is_guarded(client):
    await make_user()
    t = (await login(client)).json()
    assert (await client.post("/v1/me/password", json={"currentPassword": PW, "newPassword": NEW})).status_code == 401
    r = await client.post("/v1/me/password", json={"currentPassword": PW, "newPassword": "short"}, headers=bearer(t))
    assert r.status_code == 400 and r.json()["type"] == "validation"
    assert (await client.get("/v1/me", headers=bearer(t))).status_code == 200
    guess = {"currentPassword": "wrong wrong wrong", "newPassword": NEW}
    for _ in range(5):
        r = await client.post("/v1/me/password", json=guess, headers=bearer(t))
        assert r.status_code == 400 and r.json()["type"] == "invalid_credentials"  # not 401: that means "sign in again"
        assert r.json()["detail"] == "Your current password is wrong."
    r = await client.post("/v1/me/password", json={**guess, "currentPassword": PW}, headers=bearer(t))
    assert r.status_code == 429 and "Too many wrong passwords." in r.json()["detail"]
