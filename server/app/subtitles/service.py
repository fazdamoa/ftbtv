"""Subtitle search/fetch (docs/api.md §Subtitles). Two sources:

- OpenSubtitles REST API when its credentials are set (hash matching, daily download quota), otherwise
- Stremio's public OpenSubtitles add-on (no key, no quota, release-name matching only; ids prefixed "st").

OpenSubtitles details:

- search: by TMDB id (movie) or parent TMDB id + season + episode, plus `moviehash` of the playing version when the
  playSessionId maps to one (hash cached in `subtitle_hashes`). Ranked hash match > release similarity > downloads;
  machine/AI-translated only when nothing else exists. Raw results cached in-process 6 h per (item, langs, hash).
- fetch: `POST /download` once per file id, normalized to UTF-8 SRT under DATA_DIR/subtitles/<file_id>.srt and
  served forever after from disk via /sub/<token>.
- `subtitleId` is opaque to the app: "<file_id>.<lang>.<flags>" (flags: h = hearing impaired, f = forced,
  m = hash match, "-" = none) so a fetch can label the file without another API call.
  Stremio: "st<file number>[_<source encoding>].<lang>.<flags>"; the file URL is rebuilt from those parts.
  Stored as DATA_DIR/subtitles/st-<n>.srt; its /sub token carries the number with bit 62 set."""

import asyncio
import logging
import math
import os
import re
import time
from dataclasses import dataclass
from pathlib import Path

from sqlalchemy.ext.asyncio import AsyncSession

from app.clients.opensubtitles import OpenSubtitlesError, get_opensubtitles
from app.clients.stremio_subs import StremioSub, StremioSubsError, get_stremio_subs
from app.config import get_settings
from app.deps import ProblemError
from app.ids import ItemId
from app.models import Version, utcnow
from app.schemas import SubtitleFile, SubtitleResult
from app.subtitles import tokens
from app.subtitles.convert import ConvertError, to_srt
from app.subtitles.models import SubtitleHash
from app.subtitles.moviehash import HashError, remote_moviehash

log = logging.getLogger("ftbtv.subtitles")

SEARCH_TTL = 6 * 3600.0
STATUS_TTL = 600.0
HASH_TIMEOUT = 12.0
MAX_LANGUAGES = 5
MAX_RESULTS = 40
MIME = "application/x-subrip"

_clock = time.monotonic
_search_cache: dict[tuple, tuple[float, list[dict]]] = {}
_fetch_locks: dict[int, asyncio.Lock] = {}
_status_checked = -math.inf


def reset_state() -> None:
    global _status_checked
    _search_cache.clear()
    _fetch_locks.clear()
    _status_checked = -math.inf


LANG_NAMES = {
    "ar": "Arabic", "bg": "Bulgarian", "ca": "Catalan", "cs": "Czech", "da": "Danish", "de": "German",
    "el": "Greek", "en": "English", "es": "Spanish", "ea": "Spanish (LatAm)", "et": "Estonian", "fa": "Persian",
    "fi": "Finnish", "fr": "French", "he": "Hebrew", "hi": "Hindi", "hr": "Croatian", "hu": "Hungarian",
    "id": "Indonesian", "is": "Icelandic", "it": "Italian", "ja": "Japanese", "ko": "Korean", "lt": "Lithuanian",
    "lv": "Latvian", "ms": "Malay", "nl": "Dutch", "no": "Norwegian", "pl": "Polish", "pt": "Portuguese",
    "pt-pt": "Portuguese", "pt-br": "Portuguese (BR)", "ro": "Romanian", "ru": "Russian", "sk": "Slovak",
    "sl": "Slovenian", "sr": "Serbian", "sv": "Swedish", "th": "Thai", "tr": "Turkish", "uk": "Ukrainian",
    "vi": "Vietnamese", "zh-cn": "Chinese (Simplified)", "zh-tw": "Chinese (Traditional)", "ze": "Chinese",
}  # fmt: skip

_LANG_RE = re.compile(r"^[a-z]{2,3}(-[a-z]{2,4})?$")

# Stremio add-on language codes (ISO 639-2, OpenSubtitles flavour) → the codes we use (ISO 639-1 / OpenSubtitles)
LANG3 = {
    "ara": "ar", "bul": "bg", "cat": "ca", "ces": "cs", "cze": "cs", "dan": "da", "deu": "de", "ger": "de",
    "ell": "el", "gre": "el", "eng": "en", "spa": "es", "spn": "es", "spl": "ea", "est": "et", "fas": "fa",
    "per": "fa", "fin": "fi", "fra": "fr", "fre": "fr", "heb": "he", "hin": "hi", "hrv": "hr", "hun": "hu",
    "ind": "id", "isl": "is", "ice": "is", "ita": "it", "jpn": "ja", "kor": "ko", "lit": "lt", "lav": "lv",
    "msa": "ms", "may": "ms", "nld": "nl", "dut": "nl", "nor": "no", "pol": "pl", "por": "pt-pt", "pob": "pt-br",
    "ron": "ro", "rum": "ro", "rus": "ru", "slk": "sk", "slo": "sk", "slv": "sl", "srp": "sr", "scc": "sr",
    "swe": "sv", "tha": "th", "tur": "tr", "ukr": "uk", "vie": "vi", "zho": "zh-cn", "chi": "zh-cn",
    "zht": "zh-tw", "zhe": "ze", "bos": "bs", "mkd": "mk", "mac": "mk", "sqi": "sq", "alb": "sq",
}  # fmt: skip
STREMIO_NS = 1 << 62  # /sub token file ids with this bit set are Stremio file numbers
_SENC_RE = re.compile(r"^[A-Za-z0-9-]{1,24}$")
_HI_RE = re.compile(r"(?i)(\bsdh\b|[._ -]hi[._ -]|hearing)")
_FORCED_RE = re.compile(r"(?i)\bforced\b")


# ── gate & errors ────────────────────────────────────────────────────────────
def provider() -> str | None:
    """ "opensubtitles" (credentials set) > "stremio" (keyless add-on) > None."""
    if get_opensubtitles().enabled:
        return "opensubtitles"
    if get_stremio_subs().enabled:
        return "stremio"
    return None


def enabled() -> bool:
    return provider() is not None


def require_enabled() -> None:
    if not enabled():
        raise ProblemError(
            503, "subtitles_unavailable", "Subtitles unavailable", "No subtitle source is configured on this server."
        )


def _stremio_problem(e: StremioSubsError) -> ProblemError:
    log.warning("Stremio subtitles error: %s %s", e.status, e.code)
    if e.code == "RATE_LIMITED":
        return ProblemError(429, "rate_limited", "Subtitles rate limited", "Try again in a few seconds.")
    return ProblemError(502, "upstream_error", "Subtitle source unavailable", "Try again shortly.")


def _problem(e: OpenSubtitlesError) -> ProblemError:
    log.warning("OpenSubtitles error: %s %s", e.status, e.code)
    if e.code == "QUOTA":
        return ProblemError(429, "rate_limited", "Subtitle quota reached", "Daily OpenSubtitles download limit hit.")
    if e.code == "RATE_LIMITED":
        return ProblemError(429, "rate_limited", "Subtitles rate limited", "Try again in a few seconds.")
    if e.code in ("UNAUTHORIZED", "FORBIDDEN", "DISABLED"):
        return ProblemError(503, "subtitles_unavailable", "Subtitles unavailable", "OpenSubtitles login failed.")
    return ProblemError(502, "upstream_error", "OpenSubtitles unavailable", "Try again shortly.")


# ── ids & labels ─────────────────────────────────────────────────────────────
@dataclass(frozen=True, slots=True)
class SubRef:
    file_id: int
    language: str
    hearing_impaired: bool = False
    forced: bool = False
    hash_match: bool = False
    stremio: bool = False
    senc: str | None = None

    def encode(self) -> str:
        flags = "".join(c for c, on in (("h", self.hearing_impaired), ("f", self.forced), ("m", self.hash_match)) if on)
        head = f"st{self.file_id}" + (f"_{self.senc}" if self.senc else "") if self.stremio else str(self.file_id)
        return f"{head}.{self.language}.{flags or '-'}"

    @property
    def store_id(self) -> int:
        """The id in the /sub token and the cache file name (Stremio numbers live in their own namespace)."""
        return STREMIO_NS | self.file_id if self.stremio else self.file_id


def parse_subtitle_id(raw: str) -> SubRef:
    parts = (raw or "").strip().split(".")
    head, stremio, senc = parts[0], False, None
    if head.startswith("st"):
        stremio = True
        head, _, senc = head[2:].partition("_")
        if senc and not _SENC_RE.match(senc):
            raise ProblemError(400, "validation", "Invalid subtitleId", raw[:80])
    limit = STREMIO_NS  # numbers from here up are Stremio's in /sub tokens (see store_id)
    if not re.fullmatch(r"[0-9]{1,19}", head) or not 0 < int(head) < limit:
        raise ProblemError(400, "validation", "Invalid subtitleId", raw[:80] if raw else None)
    lang = parts[1].lower() if len(parts) > 1 and _LANG_RE.match(parts[1].lower()) else "und"
    flags = parts[2] if len(parts) > 2 else ""
    return SubRef(int(head), lang, "h" in flags, "f" in flags, "m" in flags, stremio, senc or None)


def language_name(code: str) -> str:
    return LANG_NAMES.get(code.lower()) or LANG_NAMES.get(code.lower().split("-")[0]) or code.upper()


def label(ref: SubRef) -> str:
    s = language_name(ref.language)
    tags = [t for t, on in (("SDH", ref.hearing_impaired), ("Forced", ref.forced)) if on]
    if tags:
        s += f" ({', '.join(tags)})"
    if ref.hash_match:
        s += " · hash match"
    return s


def normalize_languages(langs: list[str] | None) -> list[str]:
    out: list[str] = []
    for raw in langs or []:
        code = (raw or "").strip().lower().replace("_", "-")
        if not _LANG_RE.match(code):
            raise ProblemError(400, "validation", "Invalid language", f"{raw[:20]!r} is not an ISO 639-1 code")
        if code not in out:
            out.append(code)
    if len(out) > MAX_LANGUAGES:
        raise ProblemError(400, "validation", "Too many languages", f"At most {MAX_LANGUAGES}")
    return sorted(out) or ["en"]


# ── moviehash of the playing version ─────────────────────────────────────────
async def version_hash(db: AsyncSession, version: Version) -> str | None:
    row = await db.get(SubtitleHash, version.id)
    if row is not None:
        return row.moviehash
    from app.playback import links  # lazy: playback imports acquisition

    try:
        url = await links.cdn_url_for(db, version)
        h, size = await remote_moviehash(url, version.size, timeout=HASH_TIMEOUT)
    except (ProblemError, HashError) as e:
        log.info("moviehash unavailable for version %s: %s", version.id, getattr(e, "type", None) or e)
        return None
    except Exception as e:  # noqa: BLE001  (never fail a search over the hash)
        log.warning("moviehash failed for version %s: %s", version.id, type(e).__name__)
        return None
    await db.merge(SubtitleHash(version_id=version.id, size=size, moviehash=h, computed_at=utcnow()))
    return h


# ── ranking ──────────────────────────────────────────────────────────────────
_VIDEO_EXT = re.compile(r"\.(mkv|mp4|m4v|avi|webm|ts|srt|ass|ssa|vtt|sub)$", re.I)
_NOISE = {"the", "a", "and", "of", "x264", "h264", "x265", "h265", "hevc", "aac", "web", "dl"}


def _tokens(name: str | None) -> set[str]:
    if not name:
        return set()
    name = _VIDEO_EXT.sub("", name.strip())
    return {t for t in re.split(r"[^a-z0-9]+", name.lower()) if t and t not in _NOISE}


def release_similarity(sub_release: str | None, ours: list[str]) -> float:
    a = _tokens(sub_release)
    if not a:
        return 0.0
    best = 0.0
    for name in ours:
        b = _tokens(name)
        if b:
            best = max(best, len(a & b) / len(a | b))
    return best


def _attrs(d: dict) -> dict:
    return d.get("attributes") or {}


def rank(raw: list[dict], our_names: list[str]) -> list[tuple[SubtitleResult, float]]:
    """Map OpenSubtitles results, drop multi-file and (unless nothing else) machine/AI translations, sort."""
    usable = []
    for d in raw:
        a = _attrs(d)
        files = a.get("files") or []
        if len(files) != 1 or not files[0].get("file_id"):
            continue
        usable.append(d)
    human = [d for d in usable if not (_attrs(d).get("machine_translated") or _attrs(d).get("ai_translated"))]
    pool = human or usable
    scored = []
    for d in pool:
        a = _attrs(d)
        ref = SubRef(
            file_id=int(a["files"][0]["file_id"]),
            language=str(a.get("language") or "und").lower(),
            hearing_impaired=bool(a.get("hearing_impaired")),
            forced=bool(a.get("foreign_parts_only")),
            hash_match=bool(a.get("moviehash_match")),
        )
        release = a.get("release") or a["files"][0].get("file_name")
        sim = release_similarity(release, our_names)
        downloads = int(a.get("download_count") or 0)
        uploaded = a.get("upload_date")
        res = SubtitleResult(
            subtitle_id=ref.encode(),
            language=ref.language,
            label=label(ref),
            release=release,
            hash_match=ref.hash_match,
            hearing_impaired=ref.hearing_impaired,
            forced=ref.forced,
            downloads=downloads,
            uploaded_at=uploaded,
        )
        # similarity in 0.1 buckets so near-identical names tie and download count decides
        key = (ref.hash_match, round(sim, 1) if sim >= 0.3 else 0.0, downloads)
        scored.append((res, key))
    scored.sort(key=lambda x: x[1], reverse=True)
    seen: set[str] = set()
    out = []
    for res, key in scored:
        if res.subtitle_id not in seen:
            seen.add(res.subtitle_id)
            out.append((res, key[1]))
    return out[:MAX_RESULTS]


def _lang_wanted(code: str, langs: list[str]) -> bool:
    return code in langs or code.split("-")[0] in langs


def rank_stremio(raw: list[StremioSub], langs: list[str], our_names: list[str]) -> list[SubtitleResult]:
    """Keep requested languages, sort by release similarity (0.1 buckets), then the add-on's own order."""
    scored = []
    for i, s in enumerate(raw):
        code = LANG3.get(s.lang3)
        if code is None or not _lang_wanted(code, langs):
            continue
        name = s.file_name or ""
        ref = SubRef(
            file_id=s.file_num,
            language=code,
            hearing_impaired=bool(_HI_RE.search(name)),
            forced=bool(_FORCED_RE.search(name)),
            stremio=True,
            senc=s.senc if s.senc and _SENC_RE.match(s.senc) else None,
        )
        release = s.release or s.file_name
        sim = max(release_similarity(s.release, our_names), release_similarity(s.file_name, our_names))
        res = SubtitleResult(
            subtitle_id=ref.encode(),
            language=ref.language,
            label=label(ref),
            release=release,
            hash_match=False,
            hearing_impaired=ref.hearing_impaired,
            forced=ref.forced,
            downloads=0,
            uploaded_at=None,
        )
        scored.append((res, (round(sim, 1) if sim >= 0.3 else 0.0, -i)))
    scored.sort(key=lambda x: x[1], reverse=True)
    seen: set[str] = set()
    out = []
    for res, _ in scored:
        if res.subtitle_id not in seen:
            seen.add(res.subtitle_id)
            out.append(res)
    return out[:MAX_RESULTS]


# ── search ───────────────────────────────────────────────────────────────────
def _query(item: ItemId, langs: list[str], mhash: str | None) -> dict:
    q: dict = {"languages": ",".join(langs), "order_by": "download_count"}
    if item.kind == "movie":
        q["tmdb_id"] = item.tmdb_id
    else:
        q.update(parent_tmdb_id=item.tmdb_id, season_number=item.season, episode_number=item.episode)
    if mhash:
        q["moviehash"] = mhash
    return q


async def search(
    db: AsyncSession, user_id: int, item: ItemId, play_session_id: str | None, languages: list[str] | None
) -> list[SubtitleResult]:
    require_enabled()
    if item.kind not in ("movie", "episode"):
        raise ProblemError(400, "validation", "Subtitles need a movie or episode id", str(item))
    langs = normalize_languages(languages)

    source = provider()
    mhash: str | None = None
    names: list[str] = []
    if play_session_id:
        from app.playback import service as pb

        vid = pb.version_for_play_session(play_session_id, user_id, str(item))
        version = await db.get(Version, vid) if vid is not None else None
        if version is not None:
            names = [n for n in (version.release_name, version.file_name) if n]
            if source == "opensubtitles":  # the add-on ignores hashes: skip the two CDN range requests
                mhash = await version_hash(db, version)

    if source == "stremio":
        return rank_stremio(await _stremio_raw(db, item), langs, names)

    key = (str(item), tuple(langs), mhash)
    hit = _search_cache.get(key)
    if hit and hit[0] > _clock():
        raw = hit[1]
    else:
        try:
            raw = await get_opensubtitles().search(**_query(item, langs, mhash))
        except OpenSubtitlesError as e:
            raise _problem(e) from None
        if len(_search_cache) > 2000:
            now = _clock()
            for k in [k for k, (exp, _) in _search_cache.items() if exp <= now]:
                _search_cache.pop(k, None)
        _search_cache[key] = (_clock() + SEARCH_TTL, raw)
    return [r for r, _ in rank(raw, names)]


async def _stremio_raw(db: AsyncSession, item: ItemId) -> list[StremioSub]:
    """All languages for the item, one add-on call per item per SEARCH_TTL."""
    key = ("stremio", str(item))
    hit = _search_cache.get(key)
    if hit and hit[0] > _clock():
        return hit[1]  # type: ignore[return-value]
    from app.catalog import service as catalog

    title = await catalog.ensure_title(db, item)
    if not title.imdb_id:
        return []
    try:
        raw = await get_stremio_subs().search(
            title.imdb_id, item.season if item.kind == "episode" else None, item.episode
        )
    except StremioSubsError as e:
        raise _stremio_problem(e) from None
    _search_cache[key] = (_clock() + SEARCH_TTL, raw)  # type: ignore[assignment]
    return raw


# ── fetch & serve ────────────────────────────────────────────────────────────
def subtitles_dir() -> Path:
    return get_settings().data_dir / "subtitles"


def file_path(store_id: int) -> Path:
    """store_id: an OpenSubtitles file id, or STREMIO_NS | add-on file number (see SubRef.store_id)."""
    store_id = int(store_id)
    if store_id & STREMIO_NS:
        return subtitles_dir() / f"st-{store_id & ~STREMIO_NS}.srt"
    return subtitles_dir() / f"{store_id}.srt"


def _file_out(ref: SubRef, user_id: int) -> SubtitleFile:
    token, _ = tokens.sign(ref.store_id, user_id)
    return SubtitleFile(
        url=f"{get_settings().public_base_url.rstrip('/')}/sub/{token}",
        mime_type=MIME,
        language=ref.language,
        label=label(ref),
    )


def _write_atomic(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(f".tmp{os.getpid()}")
    tmp.write_text(text, encoding="utf-8", newline="\n")
    tmp.replace(path)


async def fetch(user_id: int, subtitle_id: str) -> SubtitleFile:
    require_enabled()
    ref = parse_subtitle_id(subtitle_id)
    path = file_path(ref.store_id)
    if path.is_file():
        return _file_out(ref, user_id)
    lock = _fetch_locks.setdefault(ref.store_id, asyncio.Lock())
    async with lock:
        if path.is_file():
            return _file_out(ref, user_id)
        if ref.stremio:
            await _fetch_stremio(ref, path)
            _fetch_locks.pop(ref.store_id, None)
            return _file_out(ref, user_id)
        if provider() != "opensubtitles":
            raise ProblemError(
                404, "not_found", "Subtitle not available", "Search again: the subtitle source has changed."
            )
        client = get_opensubtitles()
        try:
            info = await client.download(ref.file_id)
            raw = await client.fetch_file(info["link"])
        except OpenSubtitlesError as e:
            raise _problem(e) from None
        try:
            text = await asyncio.to_thread(to_srt, raw, info.get("file_name"))
        except ConvertError as e:
            log.warning("subtitle %s rejected: %s", ref.file_id, e)
            raise ProblemError(
                502, "upstream_error", "Unusable subtitle file", f"Couldn't convert this subtitle: {e}"
            ) from None
        await asyncio.to_thread(_write_atomic, path, text)
        log.info(
            "subtitle %s stored (%d bytes); downloads remaining: %s", ref.file_id, len(text), client.downloads_remaining
        )
    _fetch_locks.pop(ref.store_id, None)
    return _file_out(ref, user_id)


async def _fetch_stremio(ref: SubRef, path: Path) -> None:
    try:
        raw = await get_stremio_subs().fetch(ref.file_id, ref.senc)
    except StremioSubsError as e:
        raise _stremio_problem(e) from None
    try:
        text = await asyncio.to_thread(to_srt, raw, "subtitle.srt")
    except ConvertError as e:
        log.warning("subtitle st-%s rejected: %s", ref.file_id, e)
        raise ProblemError(
            502, "upstream_error", "Unusable subtitle file", f"Couldn't convert this subtitle: {e}"
        ) from None
    await asyncio.to_thread(_write_atomic, path, text)
    log.info("subtitle st-%s stored (%d bytes)", ref.file_id, len(text))


async def status() -> dict:
    global _status_checked
    client = get_opensubtitles()
    if not client.enabled:
        return {"enabled": get_stremio_subs().enabled, "downloadsRemaining": None}
    if _status_checked + STATUS_TTL < _clock():  # quota resets daily: re-read at most every 10 min
        _status_checked = _clock()
        try:
            await asyncio.wait_for(client.user_info(), 5)
        except Exception as e:  # noqa: BLE001
            log.info("OpenSubtitles user info unavailable: %s", type(e).__name__)
    return {"enabled": True, "downloadsRemaining": client.downloads_remaining}
