"""Comet (Stremio stream protocol) provider.

URL: `{comet_url}/{base64(config)}/stream/{movie|series}/{imdb}[:{season}:{episode}].json`.
The config asks for *raw torrents* (`enableTorrent: true`, no debrid services): every stream then carries
`infoHash` and `fileIdx`, and no debrid key ever leaves the server. Comet's own filtering is switched off
(all resolutions, no language rules, very low rank floor) because we rank and filter ourselves; only its
trash removal stays on. Requests are rate limited (`comet_max_rps`, 1/s by default)."""

import asyncio
import base64
import json
import logging
import re
import time

import httpx

from app.acquisition.providers import MAX_BYTES, RawResult, TitleMeta, is_infohash, parse_streams, safe_size
from app.clients.capped import capped_request
from app.config import get_settings
from app.ids import ItemId

log = logging.getLogger("ftbtv.acquisition.comet")

COMET_CONFIG: dict = {
    "maxResultsPerResolution": 0,
    "maxSize": 0,
    "cachedOnly": False,
    "removeTrash": True,
    "resultFormat": ["all"],
    "debridServices": [],
    "enableTorrent": True,
    "deduplicateStreams": False,
    "scrapeDebridAccountTorrents": False,
    "debridStreamProxyPassword": "",
    "languages": {"required": [], "allowed": [], "exclude": [], "preferred": []},
    "resolutions": {},
    "options": {
        "remove_ranks_under": -10_000_000_000,
        "allow_english_in_languages": True,
        "remove_unknown_languages": False,
    },
}

_SEEDERS = re.compile(r"👤\s*([0-9]{1,7})")
_HASH_IN_URL = re.compile(r"/([a-fA-F0-9]{40})(?:/|$)")


def encoded_config() -> str:
    return base64.b64encode(json.dumps(COMET_CONFIG).encode()).decode()


def stream_path(item: ItemId, imdb_id: str) -> str:
    if item.kind == "movie":
        return f"/{encoded_config()}/stream/movie/{imdb_id}.json"
    if item.kind != "episode":
        raise ValueError("comet searches movies and episodes only")
    return f"/{encoded_config()}/stream/series/{imdb_id}:{item.season}:{item.episode}.json"


def parse_stream(s: dict) -> RawResult | None:
    h = s.get("infoHash")
    if not h:
        m = _HASH_IN_URL.search(s.get("url") or "")
        h = m.group(1) if m else None
    if not is_infohash(h):
        return None
    desc = s.get("description") or s.get("title") or ""
    first = desc.split("\n", 1)[0].replace("📄", "").strip()
    hints = s.get("behaviorHints") or {}
    raw_title = first or hints.get("filename") or ""
    if not raw_title:
        return None
    seeders = None
    if m := _SEEDERS.search(desc):
        seeders = int(m.group(1))
    fidx = s.get("fileIdx")
    return RawResult(
        infohash=h.lower(),
        raw_title=raw_title,
        size=safe_size(hints.get("videoSize")),
        file_idx=fidx if isinstance(fidx, int) else None,
        file_name=None,  # Comet's `filename` hint is the torrent title, not the file
        seeders=seeders,
        provider="comet",
    )


class CometProvider:
    name = "comet"

    def __init__(self, base: str | None = None, rps: float | None = None, transport=None):
        s = get_settings()
        self._http = httpx.AsyncClient(
            base_url=(base or s.comet_url).rstrip("/"),
            timeout=httpx.Timeout(s.comet_timeout_seconds, connect=5),
            headers={"User-Agent": "ftbtv/0.1"},
            transport=transport,
        )
        rps = rps if rps is not None else s.comet_max_rps
        self._interval = 1.0 / rps if rps > 0 else 0.0
        self._lock = asyncio.Lock()
        self._next = 0.0

    async def _wait(self) -> None:
        async with self._lock:
            now = time.monotonic()
            if self._next > now:
                await asyncio.sleep(self._next - now)
            self._next = max(now, self._next) + self._interval

    async def search(self, item: ItemId, title_meta: TitleMeta) -> list[RawResult]:
        if not title_meta.imdb_id:
            return []
        await self._wait()
        t0 = time.monotonic()
        try:
            r = await capped_request(self._http, "GET", stream_path(item, title_meta.imdb_id), max_bytes=MAX_BYTES)
        except httpx.HTTPError as e:
            log.warning("comet request failed for %s: %s", item, type(e).__name__)
            return []
        if r.status_code != 200:
            log.warning("comet HTTP %s for %s", r.status_code, item)
            return []
        out = parse_streams(r, parse_stream)
        log.info("comet %s: %d results in %.2fs", item, len(out), time.monotonic() - t0)
        return out

    async def aclose(self) -> None:
        await self._http.aclose()


_comet: CometProvider | None = None


def get_comet() -> CometProvider:
    """Process-wide provider (one rate limiter). Tests: set `app.acquisition.providers.comet._comet = None`."""
    global _comet
    if _comet is None:
        _comet = CometProvider()
    return _comet
