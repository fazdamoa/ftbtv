"""OpenSubtitles REST API v1 client (https://opensubtitles.stoplight.io/).

Login once (`POST /login` → JWT + `base_url`), reuse the token ~23 h and the returned host for every later call,
re-login once on 401. Our own limiter keeps calls at ≤ 1 req/s (their limit is ~5 req/s).
Never log the API key, the password, the JWT or download links."""

import asyncio
import contextlib
import logging
import time
from typing import Any

import httpx

from app.clients.capped import TooLarge, capped_request
from app.clients.mdblist import install_httpx_redaction
from app.config import get_settings

log = logging.getLogger("ftbtv.opensubtitles")

DEFAULT_HOST = "api.opensubtitles.com"
TOKEN_TTL = 23 * 3600
MIN_INTERVAL = 1.0

install_httpx_redaction()


MAX_BYTES = 5 * 1024 * 1024


class OpenSubtitlesError(Exception):
    def __init__(self, status: int | None, code: str, detail: str = ""):
        super().__init__(f"OpenSubtitles {status or ''} {code} {detail}".strip())
        self.status, self.code, self.detail = status, code, detail


def _api_base(host: str | None) -> str:
    host = (host or DEFAULT_HOST).strip().rstrip("/")
    for prefix in ("https://", "http://"):
        if host.startswith(prefix):
            host = host[len(prefix) :]
    host = host.split("/", 1)[0] or DEFAULT_HOST
    return f"https://{host}/api/v1"


class OpenSubtitlesClient:
    def __init__(
        self,
        api_key: str | None = None,
        username: str | None = None,
        password: str | None = None,
        user_agent: str | None = None,
        transport: httpx.AsyncBaseTransport | None = None,
    ):
        s = get_settings()
        self._key = api_key if api_key is not None else s.opensubtitles_api_key
        self._user = username if username is not None else s.opensubtitles_username
        self._password = password if password is not None else s.opensubtitles_password
        ua = user_agent or s.opensubtitles_user_agent or "ftbtv v0.1"
        self._http = httpx.AsyncClient(
            headers={"Accept": "application/json", "User-Agent": ua},
            timeout=httpx.Timeout(15, connect=8),
            transport=transport,
            follow_redirects=True,
        )
        self._token: str | None = None
        self._token_exp = 0.0
        self._base = _api_base(None)
        self._login_lock = asyncio.Lock()
        self._rate_lock = asyncio.Lock()
        self._last = 0.0
        self.downloads_remaining: int | None = None
        self.logins = 0

    @property
    def enabled(self) -> bool:
        return bool(self._key and self._user and self._password)

    async def aclose(self) -> None:
        await self._http.aclose()

    async def _throttle(self) -> None:
        async with self._rate_lock:
            wait = self._last + MIN_INTERVAL - time.monotonic()
            if wait > 0:
                await asyncio.sleep(wait)
            self._last = time.monotonic()

    async def _send(self, method: str, url: str, headers: dict | None = None, **kw) -> httpx.Response:
        await self._throttle()
        try:
            return await capped_request(
                self._http, method, url, max_bytes=MAX_BYTES, headers={"Api-Key": self._key, **(headers or {})}, **kw
            )
        except httpx.HTTPError as e:
            raise OpenSubtitlesError(None, type(e).__name__) from None

    @staticmethod
    def _error(r: httpx.Response) -> OpenSubtitlesError:
        detail = ""
        try:
            body = r.json()
            detail = str(body.get("message") or body.get("errors") or "")[:200]
        except ValueError:
            pass
        code = {401: "UNAUTHORIZED", 403: "FORBIDDEN", 406: "QUOTA", 429: "RATE_LIMITED"}.get(r.status_code, "HTTP")
        return OpenSubtitlesError(r.status_code, code, detail)

    # ── auth ────────────────────────────────────────────────────────────────
    def invalidate(self) -> None:
        self._token, self._token_exp = None, 0.0

    async def _ensure_login(self) -> str:
        if self._token and self._token_exp > time.monotonic():
            return self._token
        async with self._login_lock:
            if self._token and self._token_exp > time.monotonic():
                return self._token
            if not self.enabled:
                raise OpenSubtitlesError(None, "DISABLED")
            r = await self._send(
                "POST", f"{_api_base(None)}/login", json={"username": self._user, "password": self._password}
            )
            if r.status_code != 200:
                raise self._error(r)
            body = r.json()
            token = body.get("token")
            if not token:
                raise OpenSubtitlesError(r.status_code, "BAD_RESPONSE", "no token")
            self.logins += 1
            self._token, self._token_exp = token, time.monotonic() + TOKEN_TTL
            self._base = _api_base(body.get("base_url"))
            log.info("OpenSubtitles login ok (level=%s)", (body.get("user") or {}).get("level"))
            return token

    async def _authed(self, method: str, path: str, **kw) -> httpx.Response:
        for attempt in (1, 2):
            token = await self._ensure_login()
            r = await self._send(method, f"{self._base}{path}", headers={"Authorization": f"Bearer {token}"}, **kw)
            if r.status_code == 401 and attempt == 1:
                self.invalidate()
                continue
            return r
        raise AssertionError("unreachable")

    # ── endpoints ───────────────────────────────────────────────────────────
    async def search(self, **params: Any) -> list[dict]:
        """GET /subtitles. Params are sent sorted and lower-cased as the API asks (avoids a redirect)."""
        clean = {k: str(v).lower() for k, v in sorted(params.items()) if v is not None and v != ""}
        r = await self._authed("GET", "/subtitles", params=clean)
        if r.status_code != 200:
            raise self._error(r)
        data = r.json().get("data")
        return data if isinstance(data, list) else []

    async def download(self, file_id: int) -> dict:
        """POST /download → {link, file_name, requests, remaining, reset_time_utc, …}. Counts against the quota."""
        r = await self._authed("POST", "/download", json={"file_id": int(file_id)})
        body: dict = {}
        with contextlib.suppress(ValueError):
            body = r.json()
        if not isinstance(body, dict):
            body = {}
        if isinstance(body.get("remaining"), int):
            self.downloads_remaining = body["remaining"]
        if r.status_code != 200:
            if r.status_code == 406:
                self.downloads_remaining = 0
            raise self._error(r)
        if not body.get("link"):
            raise OpenSubtitlesError(r.status_code, "BAD_RESPONSE", "no link")
        return body

    async def user_info(self) -> dict:
        r = await self._authed("GET", "/infos/user")
        if r.status_code != 200:
            raise self._error(r)
        data = r.json().get("data") or {}
        if isinstance(data.get("remaining_downloads"), int):
            self.downloads_remaining = data["remaining_downloads"]
        return data

    async def fetch_file(self, link: str, max_bytes: int = MAX_BYTES) -> bytes:
        """Download the subtitle file behind a /download link (no API headers needed; no rate limit of ours)."""
        try:
            r = await capped_request(self._http, "GET", link, max_bytes=max_bytes)
        except TooLarge:
            raise OpenSubtitlesError(None, "TOO_LARGE") from None
        except httpx.HTTPError as e:
            raise OpenSubtitlesError(None, type(e).__name__) from None
        if r.status_code != 200:
            raise OpenSubtitlesError(r.status_code, "FILE_HTTP")
        return r.content


_client: OpenSubtitlesClient | None = None


def get_opensubtitles() -> OpenSubtitlesClient:
    global _client
    if _client is None:
        _client = OpenSubtitlesClient()
    return _client


__all__ = ["OpenSubtitlesClient", "OpenSubtitlesError", "get_opensubtitles"]
