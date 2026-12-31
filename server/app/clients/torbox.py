"""TorBox API client: the only code that talks to TorBox. Shared by playback and acquisition.

Rules: never delete/pause/control torrents; every call goes through one rate limiter;
the API key never appears in logs or exceptions. `requestdl` *requires* the key as a `token` query
parameter, so httpx's request logging is silenced below and errors are redacted.
"""

import asyncio
import logging
import time
from dataclasses import dataclass
from typing import Any

import httpx

from app.clients.capped import capped_request
from app.config import get_settings

logging.getLogger("httpx").setLevel(logging.WARNING)  # httpx logs full URLs (incl. token) at INFO
log = logging.getLogger("ftbtv.torbox")


MAX_BYTES = 64 * 1024 * 1024  # a list of 1,000 torrents with all their files takes several MB


class TorboxError(Exception):
    def __init__(self, code: str, detail: str = "", status: int | None = None):
        super().__init__(f"{code}: {detail}" if detail else code)
        self.code, self.detail, self.status = code, detail, status


@dataclass(slots=True)
class TorboxFile:
    id: int
    name: str  # path inside the torrent
    short_name: str
    size: int
    mimetype: str | None

    @classmethod
    def from_api(cls, f: dict) -> "TorboxFile":
        return cls(
            int(f["id"]),
            f.get("name") or "",
            f.get("short_name") or f.get("name") or "",
            int(f.get("size") or 0),
            f.get("mimetype"),
        )


@dataclass(slots=True)
class TorboxTorrent:
    id: int
    hash: str
    name: str
    size: int
    download_state: str
    cached: bool
    progress: float
    files: list[TorboxFile]

    @classmethod
    def from_api(cls, t: dict) -> "TorboxTorrent":
        return cls(
            int(t["id"]),
            (t.get("hash") or "").lower(),
            t.get("name") or "",
            int(t.get("size") or 0),
            t.get("download_state") or "",
            bool(t.get("cached")),
            float(t.get("progress") or 0),
            [TorboxFile.from_api(f) for f in (t.get("files") or [])],
        )


@dataclass(slots=True)
class CachedInfo:
    hash: str
    name: str
    size: int
    files: list[dict]  # [{"name": str, "size": int}] — no ids until added


class _RateLimiter:
    def __init__(self, rps: float):
        self.interval = 1.0 / rps if rps > 0 else 0
        self._lock = asyncio.Lock()
        self._next = 0.0

    async def wait(self) -> None:
        async with self._lock:
            now = time.monotonic()
            if self._next > now:
                await asyncio.sleep(self._next - now)
            self._next = max(now, self._next) + self.interval


class TorboxClient:
    def __init__(
        self,
        api_key: str | None = None,
        base: str | None = None,
        rps: float | None = None,
        transport: httpx.AsyncBaseTransport | None = None,
    ):
        s = get_settings()
        self._key = api_key if api_key is not None else s.torbox_api_key
        self._http = httpx.AsyncClient(
            base_url=base or s.torbox_api_base,
            headers={"Authorization": f"Bearer {self._key}", "User-Agent": "ftbtv/0.1"},
            timeout=httpx.Timeout(30, connect=10),
            transport=transport,
        )
        self._limit = _RateLimiter(rps if rps is not None else s.torbox_max_rps)

    async def aclose(self) -> None:
        await self._http.aclose()

    def _redact(self, s: str) -> str:
        return s.replace(self._key, "<torbox-key>") if self._key else s

    async def _call(self, method: str, path: str, **kw) -> Any:
        await self._limit.wait()
        try:
            r = await capped_request(self._http, method, path, max_bytes=MAX_BYTES, **kw)
        except httpx.HTTPError as e:
            raise TorboxError("HTTP_ERROR", self._redact(str(e))) from None
        try:
            body = r.json()
        except ValueError:
            raise TorboxError("BAD_RESPONSE", f"HTTP {r.status_code}", r.status_code) from None
        if r.status_code == 429:
            raise TorboxError("RATE_LIMITED", self._redact(str(body.get("detail", ""))), 429)
        if not body.get("success"):
            raise TorboxError(
                str(body.get("error") or "UNKNOWN"), self._redact(str(body.get("detail") or "")), r.status_code
            )
        return body.get("data")

    # ── reads ──────────────────────────────────────────────────────────────
    async def get_torrent(self, torbox_id: int) -> TorboxTorrent | None:
        try:
            data = await self._call("GET", "/torrents/mylist", params={"id": torbox_id, "bypass_cache": "true"})
        except TorboxError as e:
            if e.status == 404 or "NOT_FOUND" in e.code or "not found" in e.detail.lower():
                return None
            raise
        return TorboxTorrent.from_api(data) if data else None

    async def list_torrents(self) -> list[TorboxTorrent]:
        """Every torrent in the account. Paginates with offset/limit."""
        out: list[TorboxTorrent] = []
        offset, limit = 0, 1000
        while True:
            data = await self._call(
                "GET", "/torrents/mylist", params={"bypass_cache": "true", "offset": offset, "limit": limit}
            )
            batch = data or []
            out += [TorboxTorrent.from_api(t) for t in batch]
            if len(batch) < limit:
                return out
            offset += limit

    async def check_cached(self, hashes: list[str]) -> dict[str, CachedInfo]:
        """Bulk instant-availability check. Returns only the cached hashes (lowercase)."""
        out: dict[str, CachedInfo] = {}
        uniq = list(dict.fromkeys(h.lower() for h in hashes if h))
        for i in range(0, len(uniq), 50):
            chunk = uniq[i : i + 50]
            data = await self._call(
                "GET", "/torrents/checkcached", params={"hash": ",".join(chunk), "format": "list", "list_files": "true"}
            )
            for item in data or []:
                h = (item.get("hash") or "").lower()
                out[h] = CachedInfo(h, item.get("name") or "", int(item.get("size") or 0), item.get("files") or [])
        return out

    async def request_link(self, torbox_id: int, file_id: int) -> str:
        """Mint a CDN link (byte ranges work, not tied to an IP address). It contains the account's API key."""
        data = await self._call(
            "GET",
            "/torrents/requestdl",
            params={"token": self._key, "torrent_id": torbox_id, "file_id": file_id, "redirect": "false"},
        )
        if not isinstance(data, str) or not data.startswith("http"):
            raise TorboxError("BAD_LINK", "requestdl returned no URL")
        return data

    # ── writes (adds only — never delete/control) ─────────────────────────
    async def add_magnet(self, infohash: str, name: str | None = None) -> int:
        """Add by infohash. For a cached hash this is instant. Returns the account's torrent id.
        Adding a hash that's already in the account returns the existing torrent."""
        magnet = f"magnet:?xt=urn:btih:{infohash.lower()}"
        form = {"magnet": magnet, "allow_zip": "false"}
        if name:
            form["name"] = name
        data = await self._call("POST", "/torrents/createtorrent", data=form)
        tid = (data or {}).get("torrent_id")
        if tid is None:
            raise TorboxError("BAD_RESPONSE", "createtorrent returned no torrent_id")
        log.info("torbox add hash=%s id=%s", infohash[:12], tid)
        return int(tid)


_client: TorboxClient | None = None


def get_torbox() -> TorboxClient:
    """Process-wide client (one rate limiter). Tests: monkeypatch `app.clients.torbox._client`."""
    global _client
    if _client is None:
        _client = TorboxClient()
    return _client
