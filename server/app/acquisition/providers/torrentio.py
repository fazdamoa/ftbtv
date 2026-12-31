"""Torrentio (public Stremio add-on) queried directly, alongside Comet.

Why both: Comet as configured here scrapes Torrentio too, but in torrent-only mode it drops season packs whose title has
no episode number for episode requests ("reject unknown episode files"), even though Torrentio tells it which file in
the pack is the episode. Shows that mostly exist as packs (kids' shows, older series) then find nothing. Asked
directly, Torrentio returns those packs with the episode's file name and index; we parse, rank, check TorBox and pick
the file ourselves. Results from both providers are de-duplicated by infohash downstream.

URL: `{torrentio_url}/stream/{movie|series}/{imdb}[:{season}:{episode}].json` (no debrid options: raw torrents).
Stream `title`: "torrent name\n[file name\n]👤 seeders 💾 size ⚙️ site\n[flags]"."""

import asyncio
import logging
import re
import time

import httpx

from app.acquisition.providers import MAX_BYTES, RawResult, TitleMeta, is_infohash, parse_streams, safe_size
from app.clients.capped import capped_request
from app.config import get_settings
from app.ids import ItemId

log = logging.getLogger("ftbtv.acquisition.torrentio")

_SEEDERS = re.compile(r"👤\s*([0-9]{1,7})")
_SIZE = re.compile(r"💾\s*([\d.]+)\s*(TB|GB|MB|KB|B)\b")
_UNITS = {"B": 1, "KB": 1024, "MB": 1024**2, "GB": 1024**3, "TB": 1024**4}


def stream_path(item: ItemId, imdb_id: str) -> str:
    if item.kind == "movie":
        return f"/stream/movie/{imdb_id}.json"
    if item.kind != "episode":
        raise ValueError("torrentio searches movies and episodes only")
    return f"/stream/series/{imdb_id}:{item.season}:{item.episode}.json"


def parse_stream(s: dict) -> RawResult | None:
    h = s.get("infoHash")
    if not is_infohash(h):
        return None
    h = h.lower()
    lines = [x.strip() for x in (s.get("title") or "").split("\n") if x.strip()]
    if not lines:
        return None
    raw_title = lines[0]
    file_name = None
    if len(lines) > 1 and not lines[1].startswith("👤"):
        file_name = lines[1].rsplit("/", 1)[-1]  # packs list "Season 1/file.mkv"
    hints = s.get("behaviorHints") or {}
    file_name = file_name or hints.get("filename")
    meta = next((x for x in lines if "👤" in x or "💾" in x), "")
    seeders = int(m.group(1)) if (m := _SEEDERS.search(meta)) else None
    size = hints.get("videoSize")
    if not size and (m := _SIZE.search(meta)):
        size = safe_size(m.group(1), _UNITS[m.group(2)])
    fidx = s.get("fileIdx")
    return RawResult(
        infohash=h,
        raw_title=raw_title,
        size=safe_size(size),
        file_idx=fidx if isinstance(fidx, int) else None,
        file_name=file_name if file_name != raw_title else None,
        seeders=seeders,
        provider="torrentio",
    )


class TorrentioProvider:
    name = "torrentio"

    def __init__(self, base: str | None = None, rps: float | None = None, transport=None):
        s = get_settings()
        self._http = httpx.AsyncClient(
            base_url=(base or s.torrentio_url).rstrip("/"),
            timeout=httpx.Timeout(s.torrentio_timeout_seconds, connect=5),
            headers={"User-Agent": "Mozilla/5.0 (compatible; ftbtv)"},
            transport=transport,
        )
        rps = rps if rps is not None else s.torrentio_max_rps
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
            log.warning("torrentio request failed for %s: %s", item, type(e).__name__)
            return []
        if r.status_code != 200:
            log.warning("torrentio HTTP %s for %s", r.status_code, item)
            return []
        out = parse_streams(r, parse_stream)
        log.info("torrentio %s: %d results in %.2fs", item, len(out), time.monotonic() - t0)
        return out

    async def aclose(self) -> None:
        await self._http.aclose()


_torrentio: TorrentioProvider | None = None


def get_torrentio() -> TorrentioProvider:
    """Process-wide provider (one rate limiter)."""
    global _torrentio
    if _torrentio is None:
        _torrentio = TorrentioProvider()
    return _torrentio
