"""CDN link resolution for /s/{token}: in-process cache keyed (torbox_id, file_id), self-heal via acquisition.

Never log the returned URL (it carries a TorBox token)."""

import asyncio
import logging
import time

from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition import service as acquisition
from app.clients.torbox import TorboxError, get_torbox
from app.config import get_settings
from app.deps import ProblemError
from app.models import Torrent, Version

log = logging.getLogger("ftbtv.playback")

_clock = time.monotonic
_cache: dict[tuple[int, int], tuple[float, str]] = {}
_locks: dict[tuple[int, int], asyncio.Lock] = {}

_TRANSIENT = {"RATE_LIMITED", "HTTP_ERROR"}


def reset_state() -> None:
    _cache.clear()
    _locks.clear()


def _is_transient(e: TorboxError) -> bool:
    return e.code in _TRANSIENT or (e.status is not None and e.status >= 500 and e.code == "BAD_RESPONSE")


def _gone() -> ProblemError:
    return ProblemError(
        404, "source_gone", "Source gone", "This version is no longer available; ask /v1/play for another source."
    )


async def _mint(torbox_id: int, file_id: int) -> str:
    key = (torbox_id, file_id)
    hit = _cache.get(key)
    if hit and hit[0] > _clock():
        return hit[1]
    lock = _locks.setdefault(key, asyncio.Lock())
    async with lock:  # players open several range connections at once: mint once
        hit = _cache.get(key)
        if hit and hit[0] > _clock():
            return hit[1]
        url = await get_torbox().request_link(torbox_id, file_id)
        _cache[key] = (_clock() + get_settings().link_cache_seconds, url)
        if len(_cache) > 5000:
            now = _clock()
            for k in [k for k, (exp, _) in _cache.items() if exp <= now]:
                _cache.pop(k, None)
                _locks.pop(k, None)
        return url


def _forget(torbox_id: int | None, file_id: int) -> None:
    if torbox_id is not None:
        _cache.pop((torbox_id, file_id), None)


async def cdn_url_for(db: AsyncSession, version: Version) -> str:
    torrent = await db.get(Torrent, version.torrent_id)
    if torrent is None:
        raise _gone()
    if torrent.torbox_id is not None and version.status != "missing":
        try:
            return await _mint(torrent.torbox_id, version.file_id)
        except TorboxError as e:
            if _is_transient(e):
                log.warning("torbox requestdl transient failure: %s", e.code)
                raise ProblemError(502, "upstream_error", "TorBox unavailable", "Try again shortly.") from None
            log.info("torbox requestdl failed (%s) for version %s; healing", e.code, version.id)
            _forget(torrent.torbox_id, version.file_id)
    # self-heal once: torrent gone from the account (or never had a torbox id)
    torbox_id = await acquisition.ensure_torrent_live(db, torrent)
    if torbox_id is None:
        raise _gone()
    file_id = await acquisition.file_id_for(db, version)
    try:
        return await _mint(torbox_id, file_id)
    except TorboxError as e:
        log.warning("torbox requestdl failed after heal (%s) for version %s", e.code, version.id)
        if _is_transient(e):
            raise ProblemError(502, "upstream_error", "TorBox unavailable", "Try again shortly.") from None
        raise _gone() from None
