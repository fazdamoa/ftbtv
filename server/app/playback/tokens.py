"""Compact signed stream tokens for /s/{token}: base64url(payload).base64url(hmac_sha256(payload)).

payload (30 bytes, big-endian): format u8 · version_id u32 · user_id u32 · expiry u32 (unix s) · has_sid u8 ·
session uuid 16 bytes (zeros when absent). Token length is 84 chars."""

import hashlib
import hmac
import struct
import time
import uuid
from dataclasses import dataclass

from app.config import get_settings
from app.signing import b64d, b64e

_FMT = struct.Struct(">BIIIB16s")
_VERSION = 1


@dataclass(frozen=True, slots=True)
class StreamClaims:
    version_id: int
    user_id: int
    expires_at: int  # unix seconds
    session_id: str | None


class StreamTokenError(Exception):
    def __init__(self, expired: bool = False):
        super().__init__("expired" if expired else "invalid")
        self.expired = expired


def _key() -> bytes:
    # domain-separated from the JWT key
    return hashlib.sha256(b"ftbtv/stream-token\x00" + get_settings().secret_key.encode()).digest()


def sign(version_id: int, user_id: int, session_id: str | None, expires_at: int | None = None) -> tuple[str, int]:
    """Returns (token, expires_at unix seconds)."""
    s = get_settings()
    if session_id is None and not s.dev_auth_bypass:
        raise ValueError("stream tokens need a session id")
    exp = expires_at if expires_at is not None else int(time.time()) + s.stream_token_hours * 3600
    sid = uuid.UUID(session_id).bytes if session_id else bytes(16)
    payload = _FMT.pack(_VERSION, version_id, user_id, exp, 1 if session_id else 0, sid)
    mac = hmac.new(_key(), payload, hashlib.sha256).digest()
    return f"{b64e(payload)}.{b64e(mac)}", exp


def verify(token: str, now: float | None = None) -> StreamClaims:
    try:
        p64, m64 = token.split(".", 1)
        payload, mac = b64d(p64), b64d(m64)
    except (ValueError, TypeError):
        raise StreamTokenError() from None
    want = hmac.new(_key(), payload, hashlib.sha256).digest()
    if not hmac.compare_digest(mac, want) or len(payload) != _FMT.size:
        raise StreamTokenError()
    ver, version_id, user_id, exp, has_sid, sid = _FMT.unpack(payload)
    if ver != _VERSION:
        raise StreamTokenError()
    if exp <= (now if now is not None else time.time()):
        raise StreamTokenError(expired=True)
    session_id = str(uuid.UUID(bytes=sid)) if has_sid else None
    if session_id is None and not get_settings().dev_auth_bypass:
        raise StreamTokenError()
    return StreamClaims(version_id, user_id, exp, session_id)
