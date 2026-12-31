"""OpenSubtitles "moviehash": (file size + sum of the 64-bit little-endian words of the first and last 64 KiB)
mod 2^64, as 16 lowercase hex digits. Computed from two HTTP range requests against the CDN link."""

import re
import struct

import httpx

CHUNK = 64 * 1024
_MASK = 0xFFFFFFFFFFFFFFFF


class HashError(Exception):
    pass


def moviehash(size: int, head: bytes, tail: bytes) -> str:
    if size < CHUNK or len(head) != CHUNK or len(tail) != CHUNK:
        raise HashError("file too small or short read")
    h = size
    for chunk in (head, tail):
        for (word,) in struct.iter_unpack("<Q", chunk):
            h = (h + word) & _MASK
    return f"{h:016x}"


def _total_from_content_range(value: str | None) -> int | None:
    # "bytes 0-65535/1234567"
    if not value or "/" not in value:
        return None
    total = value.rsplit("/", 1)[1].strip()
    return int(total) if re.fullmatch(r"[0-9]{1,15}", total) else None


async def _range(http: httpx.AsyncClient, url: str, start: int, end: int) -> tuple[bytes, int | None]:
    async with http.stream("GET", url, headers={"Range": f"bytes={start}-{end}"}) as r:
        if r.status_code != 206:
            raise HashError(f"range request returned {r.status_code}")
        want = end - start + 1
        buf = bytearray()
        async for part in r.aiter_bytes():
            buf.extend(part)
            if len(buf) >= want:
                break
        return bytes(buf[:want]), _total_from_content_range(r.headers.get("content-range"))


async def remote_moviehash(url: str, size_hint: int | None, *, timeout: float = 10.0) -> tuple[str, int]:  # noqa: ASYNC109
    """(hash, size) of the file at `url`. Never put `url` in an exception or log line (it holds a CDN token)."""
    try:
        async with httpx.AsyncClient(timeout=timeout, follow_redirects=True) as http:
            head, total = await _range(http, url, 0, CHUNK - 1)
            size = total or size_hint
            if not size:
                raise HashError("unknown file size")
            tail, _ = await _range(http, url, size - CHUNK, size - 1)
    except httpx.HTTPError as e:
        raise HashError(type(e).__name__) from None
    return moviehash(size, head, tail), size
