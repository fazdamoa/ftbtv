"""HTTP requests to services we don't control, with a ceiling on how much of the answer is read and how long it takes.

httpx reads and unpacks a whole answer into memory; a broken or hostile service could fill it. Used by every client for
an outside service."""

import asyncio
import zlib

import httpx


class TooLarge(httpx.RequestError):
    """The answer is larger than allowed. An httpx error, so callers treat it like any other failed request."""


async def capped_request(
    http: httpx.AsyncClient, method: str, url: str, *, max_bytes: int, seconds: float = 60, **kw
) -> httpx.Response:
    """Like `http.request`, with the answer read and unpacked up to `max_bytes`, within `seconds`."""
    headers = {**(kw.pop("headers", None) or {}), "Accept-Encoding": "gzip"}  # unpacked here, so only what we know
    try:
        async with asyncio.timeout(seconds):
            async with http.stream(method, url, headers=headers, **kw) as r:
                if r.is_stream_consumed:  # a ready-made answer, as mock transports give in tests
                    if len(r.content) > max_bytes:
                        raise TooLarge(f"answer larger than {max_bytes} bytes", request=r.request)
                    return r
                encoding = r.headers.get("content-encoding", "identity").strip().lower()
                if encoding not in ("gzip", "x-gzip", "deflate", "identity", ""):
                    raise httpx.DecodingError(f"unexpected content-encoding {encoding[:20]!r}", request=r.request)
                unpack = zlib.decompressobj(47) if encoding not in ("identity", "") else None
                body = bytearray()
                async for chunk in r.aiter_raw():
                    if unpack is not None:
                        try:
                            chunk = unpack.decompress(chunk, max_bytes + 1 - len(body))
                        except zlib.error:
                            raise httpx.DecodingError("corrupt answer", request=r.request) from None
                    body += chunk
                    if len(body) > max_bytes:
                        raise TooLarge(f"answer larger than {max_bytes} bytes", request=r.request)
    except TimeoutError:
        raise httpx.ReadTimeout("answer took too long") from None
    keep = [(k, v) for k, v in r.headers.multi_items() if k not in ("content-encoding", "content-length")]
    return httpx.Response(r.status_code, headers=keep, content=bytes(body), request=r.request)
