"""Signed /sub/{token} URLs: base64url(payload).base64url(hmac_sha256(payload)), key domain-separated from the
stream and JWT keys. payload (17 bytes, big-endian): format u8 · OpenSubtitles file id u64 · user id u32 ·
expiry u32 (unix s)."""

import hashlib
import hmac
import struct
import time
from dataclasses import dataclass

from app.config import get_settings
from app.signing import b64d, b64e

_FMT = struct.Struct(">BQII")
_VERSION = 1
TTL_SECONDS = 24 * 3600


@dataclass(frozen=True, slots=True)
class SubClaims:
    file_id: int
    user_id: int
    expires_at: int


class SubTokenError(Exception):
    def __init__(self, expired: bool = False):
        super().__init__("expired" if expired else "invalid")
        self.expired = expired


def _key() -> bytes:
    return hashlib.sha256(b"ftbtv/subtitle-token\x00" + get_settings().secret_key.encode()).digest()


def sign(file_id: int, user_id: int, expires_at: int | None = None) -> tuple[str, int]:
    exp = expires_at if expires_at is not None else int(time.time()) + TTL_SECONDS
    payload = _FMT.pack(_VERSION, file_id, user_id, exp)
    return f"{b64e(payload)}.{b64e(hmac.new(_key(), payload, hashlib.sha256).digest())}", exp


def verify(token: str, now: float | None = None) -> SubClaims:
    try:
        p64, m64 = token.split(".", 1)
        payload, mac = b64d(p64), b64d(m64)
    except (ValueError, TypeError):
        raise SubTokenError() from None
    want = hmac.new(_key(), payload, hashlib.sha256).digest()
    if not hmac.compare_digest(mac, want) or len(payload) != _FMT.size:
        raise SubTokenError()
    ver, file_id, user_id, exp = _FMT.unpack(payload)
    if ver != _VERSION:
        raise SubTokenError()
    if exp <= (now if now is not None else time.time()):
        raise SubTokenError(expired=True)
    return SubClaims(file_id, user_id, exp)
