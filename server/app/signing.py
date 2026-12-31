"""base64url for signed tokens, without padding. Decoding accepts only what encoding produces, so a token has exactly
one valid spelling (Python's decoder skips characters it doesn't know and ignores extra padding and unused bits)."""

import base64


def b64e(b: bytes) -> str:
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def b64d(s: str) -> bytes:
    """Raises ValueError."""
    if len(s) > 512:
        raise ValueError("too long")
    b = base64.urlsafe_b64decode(s.encode("ascii") + b"=" * (-len(s) % 4))
    if b64e(b) != s:
        raise ValueError("not canonical base64url")
    return b
