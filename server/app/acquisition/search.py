"""Search → parse/filter → device order → TorBox cache check → file choice.

`Candidate`s are search results for one item. A short in-memory TTL cache keeps them so a `sourceId`
returned by list_sources can be played right after without searching again."""

import asyncio
import logging
import time
from dataclasses import dataclass, field

from RTN import title_match

from app.acquisition import device as dev
from app.acquisition.files import FileRef, episode_map, is_executable, pick_movie_file, to_refs
from app.acquisition.parsing import Attrs, junk_reason, lang_bonus, off_loop, parse_release, too_small
from app.acquisition.providers import RawResult, TitleMeta, get_providers
from app.clients.torbox import get_torbox
from app.ids import ItemId
from app.schemas import DeviceProfile, SourceInfo

log = logging.getLogger("ftbtv.acquisition")

SEARCH_TTL_SECONDS = 1800
PARSE_SECONDS = 10.0  # normally well under a second for a whole search
CACHE_CHECK_BATCH = 50  # one TorBox checkcached call


@dataclass(slots=True)
class Candidate:
    raw: RawResult
    attrs: Attrs
    rank: int
    cached: bool = False
    checked: bool = False
    files: list[FileRef] | None = None  # from checkcached
    file: FileRef | None = None  # chosen file for this item
    playable: bool = True
    reason: str | None = None
    dead: bool = False  # cached torrent that doesn't contain this item
    extra: dict = field(default_factory=dict)

    @property
    def source_id(self) -> str:
        return f"h{self.raw.infohash}"

    @property
    def size(self) -> int | None:
        return self.file.size if self.file else self.raw.size

    def orderable(self) -> dev.Orderable:
        return dev.Orderable(self.attrs, self.rank, self.size, self.cached, False, self.playable, self.raw.seeders)

    def source_info(self) -> SourceInfo:
        a = self.attrs
        return SourceInfo(
            source_id=self.source_id,
            label=dev.label(a),
            release_name=self.raw.raw_title,
            size_bytes=self.size,
            resolution=a.resolution if a.resolution in ("2160p", "1080p", "720p", "480p") else "unknown",
            video_codec=a.video_codec,
            hdr=list(a.hdr),
            audio=list(a.audio),
            container=a.container,
            cached=self.cached,
            in_library=False,
            playable=self.playable,
            reason=self.reason,
            rank=self.rank,
        )


# ── filtering ────────────────────────────────────────────────────────────────
def accept(
    a: Attrs, meta: TitleMeta, rank: int = 1, raw_title: str = "", size: int | None = None
) -> tuple[bool, str | None]:
    """`size`: the item's own file size when known (movies: the torrent; packs: None until the cache check)."""
    if why := junk_reason(a, rank, raw_title, meta.original_language, size, meta.runtime_min):
        return False, why
    if meta.kind == "movie":
        if a.seasons or a.episodes:
            return False, "episode release"
        if meta.year and a.year and abs(a.year - meta.year) > 1:
            return False, f"year {a.year}"
    else:
        if a.seasons and meta.season not in a.seasons:
            return False, "other season"
        if a.episodes and len(a.seasons) <= 1 and meta.episode not in a.episodes:
            return False, "other episode"
        # A pack can't hold what hasn't aired: catches film box sets like "SERIES 1-7" (parsed as S1 E1-7).
        if meta.aired_seasons and a.seasons and max(a.seasons) > meta.aired_seasons:
            return False, "season not aired yet"
        if meta.aired_episodes and a.episodes and len(a.seasons) <= 1 and max(a.episodes) > meta.aired_episodes:
            return False, "episode not aired yet"
    return True, None


def title_matches(parsed_title: str, meta: TitleMeta) -> bool:
    """The release is for this title (RTN's fuzzy match against the TMDB title or the original title)."""
    if not parsed_title:
        return False
    return any(t and title_match(t, parsed_title) for t in (meta.title, meta.original_title))


def build_candidates(raws: list[RawResult], meta: TitleMeta) -> list[Candidate]:
    seen: set[str] = set()
    out: list[Candidate] = []
    deadline = time.monotonic() + PARSE_SECONDS
    for r in raws:
        if time.monotonic() > deadline:
            log.warning("parsing results took too long: %d of %d looked at", len(seen), len(raws))
            break
        if r.infohash in seen:
            continue
        seen.add(r.infohash)
        try:
            a, rank = parse_release(r.raw_title, r.file_name)
        except Exception:  # noqa: BLE001 — a weird title must never break a search
            continue
        if r.provider != "comet" and not title_matches(a.title, meta):
            continue  # Comet matches titles itself (with aliases); direct Torrentio results need it here
        size = r.size if meta.kind == "movie" else None
        ok, _why = accept(a, meta, rank, r.raw_title, size)
        if not ok:
            continue
        out.append(Candidate(r, a, rank + lang_bonus(a, meta.original_language)))
    return out


# ── TTL cache of recent searches ─────────────────────────────────────────────
_cache: dict[str, tuple[float, list[Candidate]]] = {}
_locks: dict[str, asyncio.Lock] = {}


def clear_cache() -> None:
    _cache.clear()


def cached_candidates(item: ItemId) -> list[Candidate] | None:
    hit = _cache.get(str(item))
    if hit and hit[0] > time.monotonic():
        return hit[1]
    return None


def find_cached_source(item: ItemId, source_id: str) -> Candidate | None:
    for c in cached_candidates(item) or []:
        if c.source_id == source_id:
            return c
    return None


async def search(item: ItemId, meta: TitleMeta, *, fresh: bool = False) -> list[Candidate]:
    key = str(item)
    lock = _locks.setdefault(key, asyncio.Lock())
    async with lock:
        if not fresh and (hit := cached_candidates(item)) is not None:
            return hit
        t0 = time.monotonic()
        raws: list[RawResult] = []
        results = await asyncio.gather(*(p.search(item, meta) for p in get_providers()), return_exceptions=True)
        for res in results:
            if isinstance(res, BaseException):
                log.warning("provider failed: %s", type(res).__name__)
                continue
            raws += res
        cands = await off_loop(build_candidates, raws, meta)
        log.info("search %s: %d raw → %d candidates in %.2fs", item, len(raws), len(cands), time.monotonic() - t0)
        if raws:  # don't cache provider outages
            now = time.monotonic()
            for k in [k for k, (exp, _) in _cache.items() if exp <= now]:
                _cache.pop(k, None)
            _cache[key] = (now + SEARCH_TTL_SECONDS, cands)
        return cands


# ── device evaluation + cache check ──────────────────────────────────────────
def evaluate(cands: list[Candidate], device: DeviceProfile, purpose: str) -> None:
    for c in cands:
        if c.dead:
            c.playable = False
            continue
        c.playable, c.reason = dev.playability(c.attrs, device, purpose, _item_size(c))


def _item_size(c: Candidate) -> int | None:
    """The size of the item's own file when known; a pack's total size says nothing about one episode."""
    if c.file is not None:
        return c.file.size
    pack = bool(c.attrs.seasons) and len(c.attrs.episodes) != 1
    return None if pack else c.raw.size


def ordered(cands: list[Candidate], device: DeviceProfile, purpose: str, runtime_min: int | None) -> list[Candidate]:
    return dev.order(cands, lambda c: c.orderable(), device, purpose, runtime_min)


def choose_file(c: Candidate, files: list[FileRef], meta: TitleMeta) -> FileRef | None:
    if meta.kind == "movie":
        return pick_movie_file(files)
    default_season = c.attrs.seasons[0] if len(c.attrs.seasons) == 1 else None
    return episode_map(files, default_season).get((meta.season, meta.episode))


def look_inside(c: Candidate, files: list[FileRef], meta: TitleMeta) -> tuple[FileRef | None, Attrs | None]:
    """The item's file in this torrent, and attrs re-parsed with its name (container, packs). Only reads `c`."""
    f = choose_file(c, files, meta)
    if f is None:
        return None, None
    a, _ = parse_release(c.raw.raw_title, f.short_name)
    a.seasons, a.episodes = c.attrs.seasons or a.seasons, c.attrs.episodes or a.episodes
    return f, a


def refine(c: Candidate, meta: TitleMeta, f: FileRef | None, a: Attrs | None) -> None:
    """After the cache check: take over what look_inside found."""
    c.file = f
    if f is None or a is None:
        c.cached = False  # torrent is cached but doesn't hold this item (or only samples)
        c.reason = "file not found in torrent"
        c.playable, c.dead = False, True
        return
    c.attrs = a
    if junk := too_small(a, c.raw.raw_title, c.file.size, meta.runtime_min):
        c.reason, c.playable, c.dead = junk, False, True
        return
    if any(is_executable(f.short_name) for f in c.files or []):
        c.reason, c.playable, c.dead = "contains a program (fake)", False, True


async def check_cached(cands: list[Candidate], meta: TitleMeta) -> int:
    """Check every not-yet-checked candidate in `cands` (≤50 per TorBox call). Returns #cached found."""
    todo = [c for c in cands if not c.checked]
    if not todo:
        return 0
    info = await get_torbox().check_cached([c.raw.infohash for c in todo])
    found = [(c, to_refs(info[c.raw.infohash].files)) for c in todo if c.raw.infohash in info]
    inside = await off_loop(lambda: [look_inside(c, files, meta) for c, files in found])
    for c in todo:
        c.checked = True
    n = 0
    for (c, files), (f, a) in zip(found, inside, strict=True):
        c.cached = True
        c.files = files
        refine(c, meta, f, a)
        n += c.cached
    return n


async def pick_cached(
    cands: list[Candidate],
    meta: TitleMeta,
    device: DeviceProfile,
    purpose: str,
    exclude: set[str],
    max_checks: int = 150,
    timings: dict | None = None,
) -> Candidate | None:
    """Best cached + playable candidate, checking the cache in device order, 50 at a time."""
    t0 = time.monotonic()
    checked = 0
    while True:
        evaluate(cands, device, purpose)
        order = [c for c in ordered(cands, device, purpose, meta.runtime_min) if c.source_id not in exclude]
        best = next((c for c in order if c.playable and c.cached and c.file), None)
        pending = [c for c in order if c.playable and not c.checked]
        # Stop when the best cached is ahead of every unchecked playable one (or nothing left to check).
        if best is not None and (not pending or order.index(best) < order.index(pending[0])):
            break
        if not pending or checked >= max_checks:
            break
        batch = pending[:CACHE_CHECK_BATCH]
        await check_cached(batch, meta)
        checked += len(batch)
    if timings is not None:
        timings["cache_check_s"] = round(time.monotonic() - t0, 3)
        timings["hashes_checked"] = checked
    if best is None:
        return None
    # re-evaluate the chosen one with its real file name
    best.playable, best.reason = dev.playability(best.attrs, device, purpose, _item_size(best))
    return best if best.playable else None
