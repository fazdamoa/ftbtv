"""Auth domain logic. `caller_from_access_token` is called by `app.deps` for every authed request.

State kept in this process (the API runs as a single one): session-validity cache, last-seen throttle and the login
rate limiter. Call `reset_state()` in tests."""

import asyncio
import ipaddress
import logging
import time
from collections import deque
from datetime import datetime, timedelta
from functools import lru_cache
from typing import NoReturn

from fastapi import Request
from sqlalchemy import func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth import security
from app.config import get_settings
from app.db import sessionmaker
from app.models import DeviceCode, Invite, Session, User, utcnow
from app.schemas import UserOut

log = logging.getLogger("ftbtv.auth")

SESSION_CACHE_SECONDS = 30
LAST_SEEN_EVERY_SECONDS = 60
LOGIN_MAX_FAILURES = 5
LOGIN_WINDOW_SECONDS = 15 * 60
IP_LOGIN_MAX_FAILURES = 30
# Per account, from any mix of IPs (stops a botnet getting 5 tries per IP). While over the limit even the right
# password is refused, so someone hammering an account locks its owner out for up to an hour (or until the API
# restarts: limits are in memory). Acceptable for a small invite-only server; the warning log shows it happening.
ACCOUNT_LOGIN_MAX_FAILURES = 20
ACCOUNT_LOGIN_WINDOW_SECONDS = 60 * 60
TOO_MANY_PASSWORDS = "Too many wrong passwords."
DEVICE_CODE_SECONDS = 600
DEVICE_POLL_INTERVAL = 5
DEVICE_POLL_TOLERANCE = 1.0  # polls up to 1 s early (network jitter) aren't slow_down

_clock = time.monotonic  # monkeypatchable in tests

# sid -> (valid_until_monotonic, user_id)
_session_cache: dict[str, tuple[float, int]] = {}
# sid -> monotonic time of the last last_seen_at write
_last_seen: dict[str, float] = {}
# (username_lower, ip) -> failure timestamps (monotonic)
_login_failures: dict[tuple[str, str], deque[float]] = {}


def reset_state() -> None:
    from app import ratelimit

    ratelimit.reset()
    _session_cache.clear()
    _last_seen.clear()
    _login_failures.clear()


def iso(dt: datetime | None) -> str | None:
    """Naive-UTC datetime → ISO-8601 with Z."""
    return dt.isoformat(timespec="seconds") + "Z" if dt else None


def _problem(status: int, type_: str, title: str, detail: str | None = None, headers=None):
    from app.deps import ProblemError

    return ProblemError(status, type_, title, detail, headers)


def user_out(u: User) -> UserOut:
    return UserOut(id=u.id, username=u.username, is_admin=u.is_admin)


# ── access tokens / per-request check ───────────────────────────────────────
def forget_session(session_id: str) -> None:
    _session_cache.pop(session_id, None)
    _last_seen.pop(session_id, None)


def forget_user_sessions(user_id: int) -> None:
    for sid, (_, uid) in list(_session_cache.items()):
        if uid == user_id:
            forget_session(sid)


async def session_is_live(db: AsyncSession, session_id: str, user_id: int) -> bool:
    """Session exists, belongs to user, not revoked, not expired. Positive results cached ≤ 30 s."""
    now_m = _clock()
    hit = _session_cache.get(session_id)
    if hit and hit[0] > now_m and hit[1] == user_id:
        return True
    row = await db.get(Session, session_id)
    if row is None or row.user_id != user_id or row.revoked_at is not None or row.expires_at <= utcnow():
        forget_session(session_id)
        return False
    _session_cache[session_id] = (now_m + SESSION_CACHE_SECONDS, user_id)
    return True


async def _bump_last_seen(session_id: str) -> None:
    now_m = _clock()
    last = _last_seen.get(session_id)
    if last is not None and now_m - last < LAST_SEEN_EVERY_SECONDS:
        return
    _last_seen[session_id] = now_m
    try:  # own DB session: never commits anything of the request's
        async with sessionmaker()() as s:
            await s.execute(update(Session).where(Session.id == session_id).values(last_seen_at=utcnow()))
            await s.commit()
    except Exception:  # pragma: no cover - best effort
        log.warning("last_seen update failed", exc_info=True)


async def caller_from_access_token(db: AsyncSession, token: str):
    from app.deps import Caller

    try:
        claims = security.decode_access_token(token)
    except security.TokenInvalid:
        raise _problem(401, "unauthorized", "Invalid or expired access token") from None
    user = await db.get(User, claims.user_id)
    if user is None or user.disabled:
        raise _problem(401, "unauthorized", "Account disabled or unknown")
    if not await session_is_live(db, claims.session_id, user.id):
        raise _problem(401, "unauthorized", "Session revoked or expired")
    await _bump_last_seen(claims.session_id)
    return Caller(user=user, session_id=claims.session_id)


# ── sessions / tokens ───────────────────────────────────────────────────────
async def create_session(db: AsyncSession, user: User, device_name: str, device_kind: str) -> dict:
    """New device session + tokens. Commits."""
    refresh = security.new_refresh_token()
    now = utcnow()
    sess = Session(
        id=security.new_session_id(),
        user_id=user.id,
        device_name=(device_name or "Unknown device").strip()[:128] or "Unknown device",
        device_kind=device_kind if device_kind in security.DEVICE_KINDS else "phone",
        refresh_hash=security.sha256_hex(refresh),
        created_at=now,
        last_seen_at=now,
        expires_at=now + timedelta(days=get_settings().refresh_token_days),
    )
    db.add(sess)
    await db.commit()
    return tokens_body(user, sess.id, refresh)


def tokens_body(user: User, session_id: str, refresh: str) -> dict:
    s = get_settings()
    return {
        "accessToken": security.encode_access_token(user.id, session_id, user.is_admin),
        "refreshToken": refresh,
        "expiresIn": s.access_token_minutes * 60,
        "user": user_out(user).model_dump(by_alias=True),
    }


async def refresh(db: AsyncSession, token: str) -> dict:
    h = security.sha256_hex(token or "")
    sess = (await db.execute(select(Session).where(Session.refresh_hash == h))).scalar_one_or_none()
    if sess is None:
        reused = (await db.execute(select(Session).where(Session.prev_refresh_hash == h))).scalar_one_or_none()
        if reused is not None:
            await _revoke_reused(db, reused.id)
        raise _problem(401, "unauthorized", "Invalid refresh token")
    now = utcnow()
    if sess.revoked_at is not None or sess.expires_at <= now:
        raise _problem(401, "unauthorized", "Session revoked or expired")
    if sess.device_kind == "web" and sess.device_name == "Admin portal":  # admin/web.py sessions: cookie only
        raise _problem(401, "unauthorized", "Invalid refresh token")
    user = await db.get(User, sess.user_id)
    if user is None or user.disabled:
        raise _problem(401, "unauthorized", "Account disabled")
    new = security.new_refresh_token()
    # One statement that only matches while the token is still the current one: of several requests with the same token,
    # exactly one rotates it. The others used a token that is no longer valid, which is reuse like any other.
    won = await db.execute(
        update(Session)
        .where(Session.id == sess.id, Session.refresh_hash == h, Session.revoked_at.is_(None))
        .values(
            prev_refresh_hash=h,
            refresh_hash=security.sha256_hex(new),
            expires_at=now + timedelta(days=get_settings().refresh_token_days),  # sliding
            last_seen_at=now,
        )
        .execution_options(synchronize_session=False)
    )
    await db.commit()
    if won.rowcount != 1:
        await _revoke_reused(db, sess.id)
    return tokens_body(user, sess.id, new)


async def _revoke_reused(db: AsyncSession, session_id: str) -> NoReturn:
    await db.execute(
        update(Session)
        .where(Session.id == session_id, Session.revoked_at.is_(None))
        .values(revoked_at=utcnow())
        .execution_options(synchronize_session=False)
    )
    await db.commit()
    forget_session(session_id)
    log.warning("refresh token reuse: session %s revoked", session_id)
    raise _problem(401, "token_reused", "Refresh token reused", "The session has been revoked; log in again.")


async def revoke_session(db: AsyncSession, session_id: str) -> None:
    sess = await db.get(Session, session_id)
    if sess is not None and sess.revoked_at is None:
        sess.revoked_at = utcnow()
        await db.commit()
    forget_session(session_id)


async def revoke_all_sessions(db: AsyncSession, user_id: int, keep: str | None = None) -> int:
    """Sign the user out everywhere, except session `keep`. TVs they approved that haven't finished signing in are
    turned away too. Commits."""
    q = update(Session).where(Session.user_id == user_id, Session.revoked_at.is_(None))
    if keep is not None:
        q = q.where(Session.id != keep)
    res = await db.execute(q.values(revoked_at=utcnow()))
    await db.execute(
        update(DeviceCode).where(DeviceCode.approved_by == user_id, DeviceCode.consumed.is_(False)).values(denied=True)
    )
    await db.commit()
    forget_user_sessions(user_id)
    return res.rowcount or 0


async def live_sessions(db: AsyncSession, user_id: int) -> list[Session]:
    q = (
        select(Session)
        .where(Session.user_id == user_id, Session.revoked_at.is_(None), Session.expires_at > utcnow())
        .order_by(Session.last_seen_at.desc())
    )
    return list((await db.execute(q)).scalars())


# ── users / login ───────────────────────────────────────────────────────────
async def find_user(db: AsyncSession, username: str) -> User | None:
    q = select(User).where(func.lower(User.username) == (username or "").strip().lower())
    return (await db.execute(q)).scalar_one_or_none()


@lru_cache(maxsize=1)  # once
def _warn_untrusted_proxy() -> None:
    log.warning(
        "Ignoring an X-Forwarded-For header, because no proxy is set up. If you put a reverse proxy or Cloudflare in "
        "front, set FORWARDED_ALLOW_IPS or CLIENT_IP_HEADER in .env (docs/configuration.md): until then everyone "
        "behind it shares one sign-in limit."
    )


def client_ip(request: Request) -> str:
    """The client's address, for rate limits. `request.client` is the connection's address, or the one a trusted proxy
    reported (uvicorn applies X-Forwarded-For only for peers in FORWARDED_ALLOW_IPS). A header is used only when
    CLIENT_IP_HEADER names it, and only if it holds a single valid address."""
    if name := get_settings().client_ip_header:
        values = request.headers.getlist(name)
        try:
            if len(values) == 1:
                return str(ipaddress.ip_address(values[0].strip()))
        except ValueError:
            pass
    host = request.client.host if request.client else "unknown"
    if not name and host not in request.headers.get("x-forwarded-for", host):
        _warn_untrusted_proxy()
    return host


def _failures(username: str, ip: str) -> deque[float]:
    key = ((username or "").strip().lower(), ip)
    dq = _login_failures.setdefault(key, deque())
    cutoff = _clock() - LOGIN_WINDOW_SECONDS
    while dq and dq[0] <= cutoff:
        dq.popleft()
    return dq


def check_rate_limit(username: str, ip: str) -> None:
    from app import ratelimit

    dq = _failures(username, ip)
    if len(dq) >= LOGIN_MAX_FAILURES:
        raise ratelimit.problem(dq[0] + LOGIN_WINDOW_SECONDS - _clock(), TOO_MANY_PASSWORDS)


def record_failure(username: str, ip: str) -> None:
    _failures(username, ip).append(_clock())
    if len(_login_failures) > 10_000:  # bound memory: drop empty / oldest keys
        for k in [k for k, v in _login_failures.items() if not v][:5000]:
            _login_failures.pop(k, None)


def clear_failures(username: str, ip: str) -> None:
    _login_failures.pop(((username or "").strip().lower(), ip), None)


async def authenticate(db: AsyncSession, username: str, password: str, ip: str) -> User:
    """Rate-limited username/password check. Raises 429 rate_limited / 401 invalid_credentials.
    Three limits: 5 failures/15 min per (username, IP); 30 failures/15 min per IP across all usernames (stops
    password spraying and argon2 CPU exhaustion with rotating usernames); 20 failures/hour per username across
    all IPs (stops distributed guessing). Unknown usernames are counted too, so the limit doesn't reveal which
    accounts exist. A successful login doesn't reset the per-account count (an attacker's progress survives the
    real person signing in)."""
    from app import ratelimit
    from app.deps import ProblemError

    account = (username or "").strip().lower()
    check_rate_limit(username, ip)
    ratelimit.check("login-ip-fail", ip, IP_LOGIN_MAX_FAILURES, LOGIN_WINDOW_SECONDS, TOO_MANY_PASSWORDS)
    try:
        ratelimit.check(
            "login-user-fail", account, ACCOUNT_LOGIN_MAX_FAILURES, ACCOUNT_LOGIN_WINDOW_SECONDS, TOO_MANY_PASSWORDS
        )
    except ProblemError:
        log.warning("login refused: account %r is over the failure limit", account[:64])
        raise
    user = await find_user(db, username)
    ok = await asyncio.to_thread(security.verify_password, user.password_hash if user else None, password or "")
    if not ok or user is None or user.disabled:
        record_failure(username, ip)
        ratelimit.record("login-ip-fail", ip)
        ratelimit.record("login-user-fail", account)
        raise _problem(401, "invalid_credentials", "Invalid username or password")
    clear_failures(username, ip)
    if security._ph.check_needs_rehash(user.password_hash):
        user.password_hash = await asyncio.to_thread(security.hash_password, password)
    return user


async def create_user(db: AsyncSession, username: str, password: str, is_admin: bool = False) -> User:
    """Validates, checks case-insensitive uniqueness, hashes. Flushes, doesn't commit."""
    username = (username or "").strip()
    if msg := security.username_problem(username):
        raise _problem(400, "validation", "Invalid username", msg)
    if msg := security.password_problem(password or "", username):
        raise _problem(400, "validation", "Invalid password", msg)
    if await find_user(db, username) is not None:
        raise _problem(400, "validation", "Username taken", "That username is already in use.")
    user = User(username=username, password_hash=await asyncio.to_thread(security.hash_password, password))
    user.is_admin = is_admin
    db.add(user)
    await db.flush()
    return user


async def register(
    db: AsyncSession, invite_code: str, username: str, password: str, device_name: str, device_kind: str
) -> dict:
    user = await redeem_invite(db, invite_code, username, password)
    return await create_session(db, user, device_name, device_kind)  # commits user + invite + session


async def usable_invite(db: AsyncSession, invite_code: str) -> Invite | None:
    """The invite if it can still be used. Callers must not tell unknown, used and expired codes apart."""
    inv = await db.get(Invite, security.normalize_invite_code(invite_code))
    return inv if inv is not None and inv.used_by is None and inv.expires_at > utcnow() else None


async def redeem_invite(db: AsyncSession, invite_code: str, username: str, password: str) -> User:
    """Create the account an invite is for and mark the invite used. Flushes, doesn't commit."""
    username = (username or "").strip()
    if msg := security.username_problem(username):
        raise _problem(400, "validation", "Invalid username", msg)
    if msg := security.password_problem(password or "", username):
        raise _problem(400, "validation", "Invalid password", msg)
    inv = await usable_invite(db, invite_code)
    if inv is None:
        raise _problem(400, "invite_invalid", "Invite invalid", "The invite code is unknown, used or expired.")
    user = await create_user(db, username, password)
    inv.used_by, inv.used_at = user.id, utcnow()
    return user


async def create_invite(db: AsyncSession, created_by: int | None, days: int) -> Invite:
    days = max(1, min(int(days or 7), 365))
    inv = Invite(
        code=security.new_invite_code(),
        created_by=created_by,
        created_at=utcnow(),
        expires_at=utcnow() + timedelta(days=days),
    )
    db.add(inv)
    await db.commit()
    return inv


async def set_password(db: AsyncSession, user: User, password: str) -> None:
    if msg := security.password_problem(password or "", user.username):
        raise _problem(400, "validation", "Invalid password", msg)
    user.password_hash = await asyncio.to_thread(security.hash_password, password)
    await db.flush()


async def change_password(
    db: AsyncSession, user: User, session_id: str | None, current: str, new: str, ip: str
) -> None:
    """The user's own change: needs the current password (guesses count towards the sign-in limits) and signs out every
    other device. Commits."""
    from app.deps import ProblemError

    try:
        user = await authenticate(db, user.username, current, ip)
    except ProblemError as e:
        if e.type != "invalid_credentials":
            raise
        # 400, not 401: the session is fine, and clients answer a 401 by refreshing their tokens and trying again
        raise _problem(400, "invalid_credentials", "Wrong password", "Your current password is wrong.") from None
    await set_password(db, user, new)
    await revoke_all_sessions(db, user.id, keep=session_id)


# ── TV device-code flow ─────────────────────────────────────────────────────
async def device_start(db: AsyncSession, device_name: str) -> dict:
    now = utcnow()
    # housekeeping: drop codes that expired more than a day ago
    old = (await db.execute(select(DeviceCode).where(DeviceCode.expires_at < now - timedelta(days=1)))).scalars()
    for row in old:
        await db.delete(row)
    device_code = security.new_refresh_token()
    for _ in range(10):
        user_code = security.new_user_code()
        exists = (await db.execute(select(DeviceCode).where(DeviceCode.user_code == user_code))).first()
        if not exists:
            break
    else:  # pragma: no cover - astronomically unlikely
        raise _problem(503, "unavailable", "Try again")
    db.add(
        DeviceCode(
            device_code_hash=security.sha256_hex(device_code),
            user_code=user_code,
            device_name=(device_name or "TV").strip()[:128] or "TV",
            created_at=now,
            expires_at=now + timedelta(seconds=DEVICE_CODE_SECONDS),
        )
    )
    await db.commit()
    base = get_settings().public_base_url.rstrip("/")
    return {
        "deviceCode": device_code,
        "userCode": user_code,
        "verificationUrl": f"{base}/link",
        "verificationUrlComplete": f"{base}/link?code={user_code}",
        "expiresIn": DEVICE_CODE_SECONDS,
        "interval": DEVICE_POLL_INTERVAL,
    }


async def device_poll(db: AsyncSession, device_code: str) -> dict:
    row = await db.get(DeviceCode, security.sha256_hex(device_code or ""))
    now = utcnow()
    if row is None or row.consumed or row.expires_at <= now:
        raise _problem(400, "expired_token", "Device code expired", "Start again to get a new code.")
    if row.denied:
        raise _problem(400, "access_denied", "Access denied", "The sign-in request was denied.")
    last, row.last_polled_at = row.last_polled_at, now
    if last is not None and (now - last).total_seconds() < DEVICE_POLL_INTERVAL - DEVICE_POLL_TOLERANCE:
        await db.commit()
        raise _problem(400, "slow_down", "Polling too fast", f"Poll at most every {DEVICE_POLL_INTERVAL} s.")
    if row.approved_by is None:
        await db.commit()
        raise _problem(400, "authorization_pending", "Waiting for approval")
    user = await db.get(User, row.approved_by)
    if user is None or user.disabled:
        row.denied = True
        await db.commit()
        raise _problem(400, "access_denied", "Access denied")
    row.consumed = True
    return await create_session(db, user, row.device_name, "tv")  # commits


async def _pending_code(db: AsyncSession, user_code: str) -> DeviceCode:
    code = security.normalize_user_code(user_code)
    row = (await db.execute(select(DeviceCode).where(DeviceCode.user_code == code))).scalar_one_or_none()
    if row is None or row.consumed or row.denied or row.expires_at <= utcnow():
        raise _problem(404, "not_found", "Unknown or expired code", "Check the code shown on the TV.")
    return row


async def device_approve(db: AsyncSession, user: User, user_code: str) -> DeviceCode:
    row = await _pending_code(db, user_code)
    if row.approved_by is not None and row.approved_by != user.id:
        raise _problem(404, "not_found", "Unknown or expired code", "This code was already approved.")
    row.approved_by = user.id
    await db.commit()
    return row


async def device_deny(db: AsyncSession, user_code: str) -> DeviceCode:
    row = await _pending_code(db, user_code)
    if row.approved_by is not None:
        raise _problem(404, "not_found", "Unknown or expired code", "This code was already approved.")
    row.denied = True
    await db.commit()
    return row
