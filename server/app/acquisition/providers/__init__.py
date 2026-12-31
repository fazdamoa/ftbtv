"""Torrent search providers. A provider turns (item, title metadata) into raw releases; parsing, ranking,
device filtering and the TorBox cache check happen downstream (`app.acquisition.search`).

Comet, plus Torrentio asked directly (see torrentio.py for why); more can be added by implementing `Provider`
and listing them in `get_providers()`."""

import logging
import re
from collections.abc import Callable
from dataclasses import dataclass
from typing import Protocol, runtime_checkable

import httpx

from app.ids import ItemId

log = logging.getLogger("ftbtv.acquisition")

# What one answer may hold: providers send a few hundred results at most, about 1 KB each.
MAX_BYTES = 8 * 1024 * 1024
MAX_RESULTS = 1000
_INFOHASH = re.compile(r"[0-9a-fA-F]{40}")


@dataclass(slots=True)
class TitleMeta:
    """What providers and the ranker need to know about the requested movie/episode."""

    kind: str  # movie|show
    tmdb_id: int
    imdb_id: str | None
    title: str
    original_title: str | None = None
    year: int | None = None
    original_language: str | None = None  # ISO 639-1, from TMDB
    runtime_min: int | None = None  # movie runtime / episode runtime
    season: int | None = None
    episode: int | None = None
    # Shows: what has aired, so packs can't claim more (a film box set "SERIES 1-7" parses as S1 E1-7).
    aired_seasons: int | None = None  # highest season with an aired episode
    aired_episodes: int | None = None  # highest aired episode number in `season`


@dataclass(slots=True)
class RawResult:
    infohash: str  # lowercase hex
    raw_title: str  # torrent title as reported by the provider
    size: int | None = None  # bytes of the matched file (packs: the episode's file) if known, else torrent size
    file_idx: int | None = None
    file_name: str | None = None
    seeders: int | None = None
    provider: str = ""


@runtime_checkable
class Provider(Protocol):
    name: str

    async def search(self, item: ItemId, title_meta: TitleMeta) -> list[RawResult]: ...


def is_infohash(h: object) -> bool:
    return isinstance(h, str) and _INFOHASH.fullmatch(h) is not None


def safe_size(value: object, unit: int = 1) -> int | None:
    """A size in bytes, or None when it isn't a sensible number."""
    try:
        n = float(value) * unit  # type: ignore[arg-type]
    except (TypeError, ValueError, OverflowError):
        return None
    return int(n) if 0 < n < 2**50 else None


def parse_streams(r: httpx.Response, parse: Callable[[dict], RawResult | None]) -> list[RawResult]:
    """The results in a Stremio answer. One that can't be read is skipped, never the whole answer."""
    try:
        streams = r.json()["streams"]
    except (ValueError, KeyError, TypeError, RecursionError):
        return []
    out, bad = [], 0
    for s in streams[:MAX_RESULTS] if isinstance(streams, list) else []:
        try:
            if x := parse(s):
                out.append(x)
        except (ValueError, TypeError, AttributeError, OverflowError):
            bad += 1
    if bad:
        log.warning("skipped %d unreadable search results", bad)
    return out


def get_providers() -> list[Provider]:
    from app.acquisition.providers.comet import get_comet
    from app.acquisition.providers.torrentio import get_torrentio
    from app.config import get_settings

    providers: list[Provider] = [get_comet()]
    if get_settings().torrentio_url:
        providers.append(get_torrentio())
    return providers
