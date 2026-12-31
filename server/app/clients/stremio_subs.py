"""Stremio's public "OpenSubtitles v3" add-on: OpenSubtitles results with no API key, account or download quota.

`GET {base}/subtitles/movie/tt0133093.json` (series: `/subtitles/series/tt0903747:1:1.json`) →
`{"subtitles": [{"id", "url", "lang" (ISO 639-2, e.g. eng/pob), "subtitleFileName", "movieReleaseName", ...}]}`.
`url` points at `https://subs5.strem.io/en/download/subencoding-stremio-utf8/src-api/file/<n>[?senc=<enc>]`, which
serves UTF-8 SubRip. We keep only results whose URL has exactly that shape and later rebuild the URL from
(<n>, <enc>), so a fetch never goes to a host that came from a response.
Unofficial and without an SLA. The add-on ignores videoHash, so matching is by release name.
"""

import asyncio
import logging
import re
import time
from dataclasses import dataclass

import httpx

from app.clients.capped import TooLarge, capped_request
from app.config import get_settings

log = logging.getLogger("ftbtv.stremio_subs")

MIN_INTERVAL = 0.5
MAX_BYTES = 5 * 1024 * 1024
FILE_URL = "https://subs5.strem.io/en/download/subencoding-stremio-utf8/src-api/file/{n}"
_URL_RE = re.compile(
    r"^https://subs5\.strem\.io/en/download/subencoding-stremio-utf8/src-api/file/(\d{1,15})(?:\?senc=([A-Za-z0-9-]{1,24}))?$"
)
_IMDB_RE = re.compile(r"^tt\d{1,10}$")


class StremioSubsError(Exception):
    def __init__(self, status: int | None, code: str):
        super().__init__(f"stremio subtitles {status or ''} {code}".strip())
        self.status, self.code = status, code


@dataclass(frozen=True, slots=True)
class StremioSub:
    file_num: int
    senc: str | None
    lang3: str
    file_name: str | None
    release: str | None


def parse_file_url(url: str) -> tuple[int, str | None] | None:
    m = _URL_RE.match(url or "")
    return (int(m.group(1)), m.group(2)) if m else None


def file_url(file_num: int, senc: str | None) -> str:
    url = FILE_URL.format(n=int(file_num))
    return f"{url}?senc={senc}" if senc else url


class StremioSubsClient:
    def __init__(self, base_url: str | None = None, transport: httpx.AsyncBaseTransport | None = None):
        base = base_url if base_url is not None else get_settings().stremio_subtitles_url
        self.base = (base or "").strip().rstrip("/")
        self._http = httpx.AsyncClient(
            headers={"Accept": "application/json", "User-Agent": "ftbtv/0.1"},
            timeout=httpx.Timeout(15, connect=8),
            transport=transport,
            follow_redirects=False,
        )
        self._rate_lock = asyncio.Lock()
        self._last = 0.0

    @property
    def enabled(self) -> bool:
        return self.base.startswith("https://")

    async def aclose(self) -> None:
        await self._http.aclose()

    async def _throttle(self) -> None:
        async with self._rate_lock:
            wait = self._last + MIN_INTERVAL - time.monotonic()
            if wait > 0:
                await asyncio.sleep(wait)
            self._last = time.monotonic()

    async def _get(self, url: str) -> httpx.Response:
        await self._throttle()
        try:
            return await capped_request(self._http, "GET", url, max_bytes=MAX_BYTES)
        except TooLarge:
            raise StremioSubsError(None, "TOO_LARGE") from None
        except httpx.HTTPError as e:
            raise StremioSubsError(None, type(e).__name__) from None

    async def search(self, imdb_id: str, season: int | None = None, episode: int | None = None) -> list[StremioSub]:
        if not _IMDB_RE.match(imdb_id or ""):
            raise StremioSubsError(None, "BAD_ID")
        if season is not None and episode is not None:
            path = f"series/{imdb_id}:{int(season)}:{int(episode)}"
        else:
            path = f"movie/{imdb_id}"
        r = await self._get(f"{self.base}/subtitles/{path}.json")
        if r.status_code == 429:
            raise StremioSubsError(429, "RATE_LIMITED")
        if r.status_code != 200:
            raise StremioSubsError(r.status_code, "HTTP")
        try:
            items = r.json().get("subtitles")
        except (ValueError, AttributeError):
            raise StremioSubsError(r.status_code, "BAD_RESPONSE") from None
        out: list[StremioSub] = []
        for d in items if isinstance(items, list) else []:
            if not isinstance(d, dict):
                continue
            parsed = parse_file_url(str(d.get("url") or ""))
            lang = str(d.get("lang") or "").lower()
            if parsed is None or not re.fullmatch(r"[a-z]{3}", lang):
                continue
            name = d.get("subtitleFileName")
            rel = d.get("movieReleaseName")
            out.append(
                StremioSub(
                    file_num=parsed[0],
                    senc=parsed[1],
                    lang3=lang,
                    file_name=str(name)[:300] if name else None,
                    release=str(rel)[:300] if rel else None,
                )
            )
        return out

    async def fetch(self, file_num: int, senc: str | None) -> bytes:
        r = await self._get(file_url(file_num, senc))
        if r.status_code == 429:
            raise StremioSubsError(429, "RATE_LIMITED")
        if r.status_code != 200:
            raise StremioSubsError(r.status_code, "FILE_HTTP")
        return r.content


_client: StremioSubsClient | None = None


def get_stremio_subs() -> StremioSubsClient:
    global _client
    if _client is None:
        _client = StremioSubsClient()
    return _client


__all__ = ["StremioSub", "StremioSubsClient", "StremioSubsError", "file_url", "get_stremio_subs", "parse_file_url"]
