"""MDBList client (ratings aggregator: Rotten Tomatoes, IMDb, Metacritic). Free tier: 1,000 requests/day.

`GET https://api.mdblist.com/tmdb/{movie|show}/{tmdbId}?apikey=…` → `{..., "ratings": [{"source": "imdb",
"value": 8.7, "score": 87, "votes": …}, {"source": "tomatoes", …}, {"source": "popcorn", …}, …]}`.
The API key travels as a query parameter: never log request URLs or exceptions that carry them."""

import asyncio
import logging
import re
from datetime import UTC, datetime

import httpx

from app.clients.capped import capped_request
from app.config import get_settings

BASE = "https://api.mdblist.com"
BUSY_WAITS = (1.0, 2.0, 4.0)  # MDBList answers 503 to a burst of requests, and is fine a moment later
DAILY_CAP = 900  # stop well before the 1,000/day free limit
LISTS_RESERVE = 300  # lists and list searches leave this much of it for ratings


_QUERY = re.compile(r"\?[^\s\"']*")


class _RedactQuery(logging.Filter):
    """httpx logs every request URL at INFO; strip query strings (API keys, CDN tokens) from those lines."""

    def filter(self, record: logging.LogRecord) -> bool:
        if record.args:
            record.args = tuple(_QUERY.sub("?…", a) if isinstance(a, str) else _redact_obj(a) for a in record.args)
        if isinstance(record.msg, str):
            record.msg = _QUERY.sub("?…", record.msg)
        return True


def _redact_obj(a):
    s = str(a)
    return _QUERY.sub("?…", s) if "?" in s else a


def install_httpx_redaction() -> None:
    lg = logging.getLogger("httpx")
    if not any(isinstance(f, _RedactQuery) for f in lg.filters):
        lg.addFilter(_RedactQuery())


install_httpx_redaction()


class MdblistError(Exception):
    def __init__(self, status: int | None, code: str):
        super().__init__(f"MDBList {status or ''} {code}".strip())
        self.status, self.code = status, code


class MdblistClient:
    def __init__(self, api_key: str | None = None, transport: httpx.AsyncBaseTransport | None = None):
        self._key = api_key if api_key is not None else get_settings().mdblist_api_key
        self._http = httpx.AsyncClient(
            base_url=BASE,
            headers={"Accept": "application/json", "User-Agent": "ftbtv/0.1"},
            timeout=httpx.Timeout(10, connect=5),
            transport=transport,
        )
        self._day = ""
        self.calls_today = 0

    @property
    def enabled(self) -> bool:
        return bool(self._key)

    def _roll(self) -> None:
        today = datetime.now(UTC).date().isoformat()
        if today != self._day:
            self._day, self.calls_today = today, 0

    def budget_left(self) -> int:
        self._roll()
        return max(0, DAILY_CAP - self.calls_today)

    async def aclose(self) -> None:
        await self._http.aclose()

    async def get_title(self, kind: str, tmdb_id: int) -> dict | None:
        """Raw MDBList body, or None when MDBList doesn't know the title. Raises MdblistError (incl. budget)."""
        path = f"/tmdb/{'movie' if kind == 'movie' else 'show'}/{tmdb_id}"
        for wait in (*BUSY_WAITS, None):
            try:
                body = await self._get(path)
                break
            except MdblistError as e:
                if e.status != 503 or wait is None:
                    raise
                await asyncio.sleep(wait)
        if not isinstance(body, dict) or (body.get("response") is False and not body.get("ratings")):
            return None  # {"response": false, "error": "…not found"}
        return body

    async def _get(self, path: str, *, reserve: int = 0, **params):
        """Parsed answer, or None for 404. `reserve`: calls of today's budget to leave for others (ratings)."""
        if not self.enabled:
            raise MdblistError(None, "DISABLED")
        if self.budget_left() <= reserve:
            raise MdblistError(None, "DAILY_CAP")
        self.calls_today += 1
        try:
            r = await capped_request(
                self._http, "GET", path, max_bytes=1024 * 1024, seconds=20, params={**params, "apikey": self._key}
            )
        except httpx.HTTPError as e:
            raise MdblistError(None, type(e).__name__) from None  # drop the cause: it holds the URL
        if r.status_code == 404:
            return None
        if r.status_code == 429:
            self.calls_today = DAILY_CAP  # they say we're out: stop for today
            raise MdblistError(429, "RATE_LIMITED")
        if r.status_code != 200:
            raise MdblistError(r.status_code, "HTTP_ERROR")
        try:
            return r.json()
        except ValueError:
            raise MdblistError(r.status_code, "BAD_RESPONSE") from None

    # ── lists (app/lists) ────────────────────────────────────────────────────
    async def search_lists(self, query: str) -> list[dict]:
        return _dicts(await self._get("/lists/search", reserve=LISTS_RESERVE, query=query))

    async def top_lists(self) -> list[dict]:
        return _dicts(await self._get("/lists/top", reserve=LISTS_RESERVE))

    async def get_list(self, ref: str) -> dict | None:
        """`ref`: a list id, or "user/slug" (both already checked by the caller)."""
        found = _dicts(await self._get(f"/lists/{ref}", reserve=LISTS_RESERVE))
        return found[0] if found else None

    async def list_items(self, list_id: int, limit: int) -> list[dict] | None:
        """Movies and shows in the list's own order, None when the list is gone."""
        body = await self._get(f"/lists/{list_id}/items", reserve=LISTS_RESERVE, limit=limit, unified="true")
        return None if body is None else _dicts(body)


def _dicts(body) -> list[dict]:
    if isinstance(body, dict):
        body = [body]
    return [x for x in body if isinstance(x, dict)] if isinstance(body, list) else []


_client: MdblistClient | None = None


def get_mdblist() -> MdblistClient:
    global _client
    if _client is None:
        _client = MdblistClient()
    return _client


__all__ = ["DAILY_CAP", "MdblistClient", "MdblistError", "get_mdblist"]
