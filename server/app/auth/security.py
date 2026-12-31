"""Primitives: password hashing (argon2id), JWT access tokens, opaque refresh tokens, codes, validation."""

import hashlib
import re
import secrets
import time
import uuid
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError, VerifyMismatchError

from app.config import get_settings

MIN_PASSWORD = 10
MAX_PASSWORD = 1024
USERNAME_RE = re.compile(r"^[a-zA-Z0-9_.-]{3,32}$")
DEVICE_KINDS = ("phone", "tv", "tablet", "web")

# Unambiguous alphabets (no 0/O/1/I; L kept because it's distinct in upper case)
CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ"
CODE_DIGITS = "23456789"
CODE_ALNUM = CODE_LETTERS + CODE_DIGITS

_ph = PasswordHasher()  # argon2id with library defaults (RFC 9106 low-memory profile)
_DUMMY_HASH = _ph.hash("dummy-password-for-timing")


def hash_password(password: str) -> str:
    return _ph.hash(password)


def verify_password(password_hash: str | None, password: str) -> bool:
    """Constant-ish time: a missing user still costs one argon2 verification."""
    try:
        return _ph.verify(password_hash or _DUMMY_HASH, password) and password_hash is not None
    except (VerifyMismatchError, VerificationError, InvalidHashError):
        return False


@lru_cache(maxsize=1)
def _common_passwords() -> frozenset[str]:
    """~10k leaked passwords of 10+ characters (common_passwords.txt, lower-cased)."""
    text = (Path(__file__).with_name("common_passwords.txt")).read_text(encoding="utf-8")
    return frozenset(w for w in text.splitlines() if w and not w.startswith("# "))


def password_problem(password: str, username: str | None = None) -> str | None:
    if len(password) < MIN_PASSWORD:
        return f"Password must be at least {MIN_PASSWORD} characters"
    if len(password) > MAX_PASSWORD:
        return "Password is too long"
    low = password.lower()
    if len(set(low)) < 4:
        return "Password is too repetitive. Use a few words or a mix of characters."
    name = (username or "").strip().lower()
    if len(name) >= 3 and name in low:
        return "Password must not contain the username"
    if low in _common_passwords():
        return "That password is too common. Choose something less guessable."
    return None


def username_problem(username: str) -> str | None:
    if not USERNAME_RE.match(username or ""):
        return "Username must be 3–32 characters of letters, digits, '_', '.' or '-'"
    return None


def sha256_hex(value: str) -> str:
    return hashlib.sha256(value.encode()).hexdigest()


def new_refresh_token() -> str:
    return secrets.token_urlsafe(32)  # 32 random bytes


def new_session_id() -> str:
    return str(uuid.uuid4())


def new_user_code() -> str:
    """ABCD-2345: 4 letters + 4 digits from unambiguous alphabets (~1.4e9 combinations)."""
    a = "".join(secrets.choice(CODE_LETTERS) for _ in range(4))
    b = "".join(secrets.choice(CODE_DIGITS) for _ in range(4))
    return f"{a}-{b}"


def normalize_user_code(raw: str) -> str:
    s = re.sub(r"[^A-Za-z0-9]", "", raw or "").upper()
    return f"{s[:4]}-{s[4:]}" if len(s) == 8 else s


def new_invite_code() -> str:
    s = "".join(secrets.choice(CODE_ALNUM) for _ in range(12))  # ~60 bits
    return f"{s[:4]}-{s[4:8]}-{s[8:]}"


def normalize_invite_code(raw: str) -> str:
    s = re.sub(r"[^A-Za-z0-9]", "", raw or "").upper()
    return f"{s[:4]}-{s[4:8]}-{s[8:]}" if len(s) == 12 else s


# ── JWT ─────────────────────────────────────────────────────────────────────
@dataclass(slots=True, frozen=True)
class AccessClaims:
    user_id: int
    session_id: str
    is_admin: bool


class TokenInvalid(Exception):
    pass


def encode_access_token(user_id: int, session_id: str, is_admin: bool, lifetime_s: int | None = None) -> str:
    s = get_settings()
    now = int(time.time())
    ttl = lifetime_s if lifetime_s is not None else s.access_token_minutes * 60
    payload = {"sub": str(user_id), "sid": session_id, "adm": bool(is_admin), "iat": now, "exp": now + ttl}
    return jwt.encode(payload, s.secret_key, algorithm="HS256")


def decode_access_token(token: str) -> AccessClaims:
    try:
        p = jwt.decode(
            token,
            get_settings().secret_key,
            algorithms=["HS256"],
            options={"require": ["sub", "sid", "exp"]},
        )
        return AccessClaims(int(p["sub"]), str(p["sid"]), bool(p.get("adm")))
    except (jwt.PyJWTError, ValueError, TypeError) as e:
        raise TokenInvalid(type(e).__name__) from None
