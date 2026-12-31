"""TMDB client with a DB-backed response cache (`tmdb_cache`). Accepts a v3 API key or a v4 read token.

Callers pass raw TMDB paths: `await tmdb.get("/movie/603", append_to_response="credits,videos")`.
Image URL helpers live here so every module builds URLs the same way (docs/api.md §Conventions)."""

import hashlib
import json
import logging
from datetime import timedelta
from typing import Any

import httpx
from sqlalchemy import delete

from app.clients.capped import capped_request
from app.config import get_settings
from app.db import sessionmaker
from app.deps import ProblemError
from app.models import TmdbCache, utcnow

log = logging.getLogger("ftbtv.tmdb")
IMG = "https://image.tmdb.org/t/p"
MAX_BYTES = 8 * 1024 * 1024  # the largest answers (long-running shows with everything appended) are under 2 MB
SIZES = {"poster": "w500", "backdrop": "w1280", "logo": "w500", "still": "w300", "profile": "w185", "headshot": "h632"}


def image_url(path: str | None, kind: str) -> str | None:
    return f"{IMG}/{SIZES[kind]}{path}" if path else None


class TmdbError(Exception):
    def __init__(self, status: int, detail: str = ""):
        super().__init__(f"TMDB {status}: {detail}")
        self.status = status


def tmdb_problem(e: Exception) -> ProblemError:
    """The API error for a failed TMDB request. People see `detail`, so it says what to do; the caller logs the rest."""
    if getattr(e, "status", None) == 401:
        detail = "TMDB refused this server's key. Whoever runs the server can put a new one in .env."
    else:
        detail = "The server can't get titles from TMDB right now. Try again in a minute."
    return ProblemError(502, "upstream_error", "TMDB unavailable", detail)


class TmdbClient:
    def __init__(self, api_key: str | None = None, transport: httpx.AsyncBaseTransport | None = None):
        s = get_settings()
        key = api_key if api_key is not None else s.tmdb_api_key
        self._params: dict[str, str] = {}
        headers = {"Accept": "application/json", "User-Agent": "ftbtv/0.1"}
        if len(key) > 40:  # v4 read access token (JWT)
            headers["Authorization"] = f"Bearer {key}"
        else:
            self._params["api_key"] = key
        self.language, self.region = s.tmdb_language, s.tmdb_region
        self._http = httpx.AsyncClient(
            base_url="https://api.themoviedb.org/3",
            headers=headers,
            timeout=httpx.Timeout(20, connect=10),
            transport=transport,
        )

    async def aclose(self) -> None:
        await self._http.aclose()

    async def get(
        self, path: str, *, ttl: timedelta = timedelta(hours=12), use_cache: bool = True, **params: Any
    ) -> dict:
        params = {"language": self.language, **{k: v for k, v in params.items() if v is not None}}
        key = path + "?" + json.dumps(params, sort_keys=True, default=str)
        key = key if len(key) <= 500 else hashlib.sha256(key.encode()).hexdigest()
        if use_cache:
            async with sessionmaker()() as db:
                row = await db.get(TmdbCache, key)
                if row and row.expires_at > utcnow():
                    return row.body
        r = await capped_request(self._http, "GET", path, max_bytes=MAX_BYTES, params={**self._params, **params})
        if r.status_code != 200:
            raise TmdbError(r.status_code, r.text[:200])
        body = r.json()
        if use_cache:
            async with sessionmaker()() as db:
                await db.merge(TmdbCache(key=key, body=body, expires_at=utcnow() + ttl))
                await db.commit()
        return body

    async def find_by_external(self, external_id: str, source: str) -> dict:
        """source: imdb_id | tvdb_id"""
        return await self.get(f"/find/{external_id}", external_source=source, ttl=timedelta(days=7))

    async def purge_expired(self) -> int:
        async with sessionmaker()() as db:
            res = await db.execute(delete(TmdbCache).where(TmdbCache.expires_at < utcnow()))
            await db.commit()
            return res.rowcount or 0


_client: TmdbClient | None = None


def get_tmdb() -> TmdbClient:
    global _client
    if _client is None:
        _client = TmdbClient()
    return _client


__all__ = ["TmdbClient", "TmdbError", "get_tmdb", "image_url", "tmdb_problem"]
