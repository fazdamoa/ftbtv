"""Choosing files inside a torrent (from TorBox `checkcached`/`mylist` file lists). Pure functions."""

import re
from dataclasses import dataclass

from PTT import parse_title

from app.acquisition.parsing import VIDEO_EXTS, short_name

_EXTRA_DIR = re.compile(
    r"(?:^|/)(?:extras?|featurettes?|bonus|behind[ .\-_]the[ .\-_]scenes|deleted[ .\-_]scenes|interviews?|"
    r"trailers?|samples?|specials?[ .\-_]features?|other|shorts?)(?:/|$)",
    re.I,
)
_SAMPLE = re.compile(r"(?:^|[\W_])sample(?:[\W_]|$)", re.I)
_EXTRA_NAME = re.compile(
    r"(?:^|[\W_])(?:trailer|featurette|behind[ .\-_]the[ .\-_]scenes|deleted[ .\-_]scenes?)(?:[\W_]|$)", re.I
)
_SEASON_DIR = re.compile(r"(?:^|/)(?:season|s)[ .\-_]?(\d{1,2})(?:[^\d/][^/]*)?/", re.I)


@dataclass(slots=True)
class FileRef:
    name: str  # full path inside the torrent
    short_name: str
    size: int
    id: int | None = None  # TorBox file id (present after the torrent is added; checkcached often has it too)


MAX_FILES = 5000  # looked at per torrent; complete series with extras have a few hundred


def to_refs(files: list[dict]) -> list[FileRef]:
    out = []
    for f in (files or [])[:MAX_FILES]:
        name = f.get("name") or f.get("short_name") or ""
        short = f.get("short_name") or name.rsplit("/", 1)[-1]
        fid = f.get("id")
        out.append(FileRef(name, short, int(f.get("size") or 0), int(fid) if isinstance(fid, int) else None))
    return out


# Fake "movie" torrents often ship a launcher/installer instead of (or next to) the video.
EXECUTABLE_EXTS = {"exe", "scr", "lnk", "bat", "cmd", "com", "msi", "vbs", "js", "jar", "ps1", "apk", "dmg"}


def is_executable(name: str) -> bool:
    return "." in name and name.rsplit(".", 1)[-1].lower() in EXECUTABLE_EXTS


def is_video(name: str) -> bool:
    return "." in name and name.rsplit(".", 1)[-1].lower() in VIDEO_EXTS


def is_extra(f: FileRef) -> bool:
    return bool(_EXTRA_DIR.search(f.name) or _SAMPLE.search(f.short_name) or _EXTRA_NAME.search(f.short_name))


def pick_movie_file(files: list[FileRef]) -> FileRef | None:
    """Largest video file that isn't a sample/extra."""
    vids = [f for f in files if is_video(f.short_name) and not is_extra(f)]
    return max(vids, key=lambda f: f.size, default=None)


def episodes_of(f: FileRef, default_season: int | None = None) -> list[tuple[int, int]]:
    """(season, episode) pairs a video file holds; [] if they don't parse."""
    p = parse_title(short_name(f.short_name))
    eps = p.get("episodes") or []
    seasons = p.get("seasons") or []
    if not eps:
        return []
    if not seasons:
        m = _SEASON_DIR.search(f.name)
        if m:
            seasons = [int(m.group(1))]
        elif default_season is not None:
            seasons = [default_season]
        else:
            return []
    if len(seasons) != 1:
        return []  # ambiguous (S01-S02 in a file name)
    return [(seasons[0], e) for e in eps]


def episode_map(files: list[FileRef], default_season: int | None = None) -> dict[tuple[int, int], FileRef]:
    """Map (season, episode) → file for every parseable episode video in a torrent (season packs,
    multi-episode files map several keys to the same file). Larger file wins on duplicates."""
    out: dict[tuple[int, int], FileRef] = {}
    for f in files:
        if not is_video(f.short_name) or is_extra(f):
            continue
        for key in episodes_of(f, default_season):
            if key not in out or f.size > out[key].size:
                out[key] = f
    return out


def match_file(files: list[FileRef], wanted: FileRef | str) -> FileRef | None:
    """Find `wanted` (by path, then short name, then size) among `files` — file ids change after re-adds."""
    name = wanted if isinstance(wanted, str) else wanted.name
    short = name.rsplit("/", 1)[-1] if isinstance(wanted, str) else wanted.short_name
    for f in files:
        if f.name == name:
            return f
    for f in files:
        if f.short_name == short or f.name.endswith("/" + short):
            return f
    if not isinstance(wanted, str) and wanted.size:
        same = [f for f in files if f.size == wanted.size]
        if len(same) == 1:
            return same[0]
    return None
