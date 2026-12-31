"""Playback helpers: mime types, resume rules, play-session map, progress/watched writes, app update scan."""

import asyncio
import hashlib
import re
import time
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Literal

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.config import get_settings
from app.ids import ItemId
from app.models import Episode, Progress, Season, Title, utcnow
from app.playback import finish

RESUME_MIN_MS = 30_000
RESUME_MAX_FRACTION = 0.95

MIME = {"mkv": "video/x-matroska", "mp4": "video/mp4", "m4v": "video/mp4", "webm": "video/webm", "ts": "video/mp2t"}

_clock = time.monotonic


def reset_state() -> None:
    _play_sessions.clear()
    _apk_hashes.clear()


def mime_for(container: str | None, file_name: str | None = None) -> str:
    c = (container or "").lower().lstrip(".")
    if not c and file_name and "." in file_name:
        c = file_name.rsplit(".", 1)[1].lower()
    return MIME.get(c, "video/x-matroska")


def resume_position(p: Progress | None) -> int:
    if p is None or p.watched or p.position_ms < RESUME_MIN_MS:
        return 0
    if p.duration_ms and p.position_ms >= RESUME_MAX_FRACTION * p.duration_ms:
        return 0
    return int(p.position_ms)


# ── playSessionId → version (TTL = stream token lifetime) ──────────────────
@dataclass(slots=True)
class PlaySession:
    user_id: int
    item_id: str
    version_id: int
    expires: float


_play_sessions: dict[str, PlaySession] = {}


def remember_play_session(play_session_id: str, user_id: int, item_id: str, version_id: int) -> None:
    now = _clock()
    if len(_play_sessions) > 10_000:
        for k in [k for k, v in _play_sessions.items() if v.expires <= now]:
            _play_sessions.pop(k, None)
    ttl = get_settings().stream_token_hours * 3600
    _play_sessions[play_session_id] = PlaySession(user_id, item_id, version_id, now + ttl)


def version_for_play_session(play_session_id: str | None, user_id: int, item_id: str) -> int | None:
    ps = _play_sessions.get(play_session_id or "")
    if ps and ps.expires > _clock() and ps.user_id == user_id and ps.item_id == item_id:
        return ps.version_id
    return None


# ── progress ────────────────────────────────────────────────────────────────
async def _get_or_new(db: AsyncSession, user_id: int, item: ItemId) -> Progress:
    p = await db.get(Progress, (user_id, str(item)))
    if p is None:
        p = Progress(user_id=user_id, item_id=str(item), position_ms=0, duration_ms=0, watched=False, play_count=0)
        db.add(p)
    if item.kind == "episode":
        p.show_tmdb_id = item.tmdb_id
    return p


async def record_progress(
    db: AsyncSession,
    user_id: int,
    item: ItemId,
    position_ms: int,
    duration_ms: int,
    event: str,
    version_id: int | None,
    credits_ms: int | None = None,
) -> Progress:
    """Upsert progress. Watched once finished (finish.py: 90 %, or only credits left) or event 'end' (sticky: a
    later partial rewatch doesn't unmark it; use DELETE /v1/watched for that). Doesn't commit."""
    p = await _get_or_new(db, user_id, item)
    if duration_ms > 0:
        p.duration_ms = duration_ms
    p.position_ms = max(0, position_ms)
    if version_id is not None:
        p.last_version_id = version_id
    done = event == "end" or finish.finished(str(item), p.position_ms, p.duration_ms, credits_ms)
    if done and not p.watched:
        p.watched = True
        p.play_count = (p.play_count or 0) + 1
    p.updated_at = utcnow()
    return p


def _today() -> str:
    return datetime.now(UTC).date().isoformat()


def aired(ep: Episode) -> bool:
    return bool(ep.air_date) and ep.air_date <= _today()


async def aired_episodes(db: AsyncSession, item: ItemId) -> list[ItemId]:
    """Aired episode ids of a show (seasons ≥ 1) or one season, in order."""
    from app.catalog import service as catalog

    title: Title = await catalog.ensure_title(db, item.show_id)
    if item.kind == "season":
        numbers = [item.season]
    else:
        q = select(Season.number).where(Season.title_id == title.id, Season.number >= 1).order_by(Season.number)
        numbers = list((await db.execute(q)).scalars())
    out: list[ItemId] = []
    for n in numbers:
        eps = await catalog.ensure_season_episodes(db, title, n)
        for ep in sorted(eps, key=lambda e: e.number):
            if aired(ep):
                out.append(ItemId("episode", item.tmdb_id, ep.season, ep.number))
    return out


async def set_watched(db: AsyncSession, user_id: int, item: ItemId, watched: bool) -> None:
    """Movie/episode directly; show/season → all aired episodes (unwatch: every stored episode). Doesn't commit."""
    if item.kind in ("movie", "episode"):
        targets = [item]
    elif watched:
        targets = await aired_episodes(db, item)
    else:
        q = select(Progress).where(Progress.user_id == user_id, Progress.show_tmdb_id == item.tmdb_id)
        prefix = f"{item}:"
        for p in (await db.execute(q)).scalars():
            if item.kind == "show" or p.item_id.startswith(prefix):
                p.watched, p.position_ms, p.updated_at = False, 0, utcnow()
        return
    now = utcnow()
    for t in targets:
        p = await _get_or_new(db, user_id, t)
        if watched and not p.watched:
            p.play_count = (p.play_count or 0) + 1
        p.watched, p.position_ms, p.updated_at = watched, 0, now


# ── app updates (Android APKs, Windows installers) ─────────────────────────
# Both live in APK_DIR. The two patterns can't overlap: "windows" isn't a number and the extensions differ.
APK_RE = re.compile(r"^ftbtv-(?P<code>\d+)-(?P<name>[A-Za-z0-9._+-]+)\.apk$")
WINDOWS_RE = re.compile(r"^ftbtv-windows-(?P<code>\d+)-(?P<name>[A-Za-z0-9._+-]+)\.exe$")
Platform = Literal["android", "windows"]
_PATTERNS: dict[str, re.Pattern[str]] = {"android": APK_RE, "windows": WINDOWS_RE}
_URL_PREFIX = {"android": "/downloads/", "windows": "/downloads/windows/"}  # windows: served with attachment headers
_apk_hashes: dict[str, tuple[int, int, str]] = {}  # path -> (mtime_ns, size, sha256), APKs and installers alike


@dataclass(frozen=True)
class Release:
    code: int
    name: str
    file_name: str
    sha256: str
    notes: str | None
    size: int
    signature: str | None = None


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(1 << 20):
            h.update(chunk)
    return h.hexdigest()


def _scan_latest(apk_dir: Path, current_code: int, pattern: re.Pattern[str] = APK_RE) -> Release | None:
    """Blocking: the newest build matching `pattern` if newer than current_code; caches sha256."""
    if not apk_dir.is_dir():
        return None
    best: tuple[int, str, Path] | None = None
    for f in apk_dir.iterdir():
        m = pattern.match(f.name)
        if m and f.is_file() and (best is None or int(m["code"]) > best[0]):
            best = (int(m["code"]), m["name"], f)
    if best is None or best[0] <= current_code:
        return None
    code, name, path = best
    st = path.stat()
    hit = _apk_hashes.get(str(path))
    if hit and hit[0] == st.st_mtime_ns and hit[1] == st.st_size:
        digest = hit[2]
    else:
        digest = _sha256_file(path)
        _apk_hashes[str(path)] = (st.st_mtime_ns, st.st_size, digest)
    notes_file = path.with_suffix(".txt")
    notes = notes_file.read_text(encoding="utf-8", errors="replace").strip()[:4000] if notes_file.is_file() else None
    return Release(code, name, path.name, digest, notes or None, st.st_size, _signature(path))


def _signature(path: Path) -> str | None:
    """`<file>.sig` next to a Windows installer: made by whoever built it and checked by the app, not here."""
    try:
        sig = path.with_name(path.name + ".sig").read_text(encoding="ascii")[:200].strip()
    except (OSError, ValueError):
        return None
    return sig if re.fullmatch(r"[A-Za-z0-9+/]{86}==", sig) else None


async def latest_release(platform: Platform, current_code: int) -> Release | None:
    s = get_settings()
    return await asyncio.to_thread(_scan_latest, Path(s.apk_dir), current_code, _PATTERNS[platform])


def update_info(platform: Platform, r: Release) -> dict:
    """The /v1/app/update `latest` object."""
    from urllib.parse import quote

    base = get_settings().public_base_url.rstrip("/")
    return {
        "versionCode": r.code,
        "versionName": r.name,
        "url": f"{base}{_URL_PREFIX[platform]}{quote(r.file_name)}",
        "sha256": r.sha256,
        "notes": r.notes,
        "signature": r.signature,
    }


async def latest_build(platform: Platform, current_code: int) -> dict | None:
    """Newest `ftbtv-<code>-<name>.apk` (android) or `ftbtv-windows-<code>-<name>.exe` (windows) in APK_DIR
    if newer than current_code; notes from the same-named .txt."""
    r = await latest_release(platform, current_code)
    return update_info(platform, r) if r else None


async def latest_apk(current_code: int) -> dict | None:
    return await latest_build("android", current_code)


def windows_installer_path(file_name: str) -> Path | None:
    """APK_DIR/<file_name> if it's a published Windows installer (the name must match WINDOWS_RE: no paths)."""
    if not WINDOWS_RE.match(file_name):
        return None
    p = Path(get_settings().apk_dir) / file_name
    return p if p.is_file() else None
