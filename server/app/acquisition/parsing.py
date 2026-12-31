"""Release-name parsing and RTN ranking, mapped onto our Version fields.

PTT (via RTN) does the heavy lifting; a few regexes fill the gaps we care about for direct play
(DTS-HD vs DTS core, Opus, HLG, explicit DV profiles, MP4 hints). Except for off_loop, all functions here are pure."""

import asyncio
import re
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field

from RTN import DefaultRanking, ParsedData, SettingsModel, get_rank, parse
from RTN.fetch import check_fetch
from RTN.models import CustomRank

VIDEO_EXTS = {"mkv", "mp4", "m4v", "webm", "ts", "m2ts", "avi"}
CONTAINER_OF_EXT = {"mkv": "mkv", "mp4": "mp4", "m4v": "mp4", "webm": "webm", "ts": "ts", "m2ts": "ts", "avi": "avi"}

_CODEC = {"avc": "h264", "hevc": "hevc", "av1": "av1", "xvid": "mpeg4", "mpeg": "mpeg2"}
_AUDIO = {
    "TrueHD": "truehd",
    "Atmos": "atmos",
    "DTS Lossless": "dtshd",
    "DTS Lossy": "dts",
    "Dolby Digital Plus": "eac3",
    "Dolby Digital": "ac3",
    "AAC": "aac",
    "FLAC": "flac",
    "MP3": "mp3",
}
AUDIO_ORDER = ["truehd", "dtshd", "dts", "eac3", "ac3", "flac", "opus", "aac", "mp3"]  # best first

_RE_DTSHD = re.compile(r"dts[\s.\-_]?(?:hd|x\b|:x)|\bdts[\s.\-_]?ma\b|\bhd[\s.\-_]?ma\b", re.I)
_RE_TRUEHD = re.compile(r"true[\s.\-_]?hd", re.I)
_RE_OPUS = re.compile(r"\bopus\b", re.I)
_RE_HLG = re.compile(r"\bhlg\b", re.I)
_RE_DVP = re.compile(r"\b(?:dv|dovi|dolby[\s.\-_]?vision)[\s.\-_]?p(?:rofile)?[\s.\-_]?([578])\b|\bp([578])\b", re.I)
_RE_HDR10P = re.compile(r"hdr10(?:\+|plus|p\b)", re.I)
_RE_YTS = re.compile(r"\b(?:yts|yify)\b", re.I)
_RE_MP4 = re.compile(r"\bmp4\b", re.I)
_RE_MULTI = re.compile(r"\b(?:multi|dual[\s.\-_]?audio|dual)\b", re.I)
_RE_ENGLISH = re.compile(r"\b(?:eng|english|original[\s.\-_]?eng)\b", re.I)
_RE_3D = re.compile(r"\b(?:3D|H?SBS|H-?OU|Half-?(?:SBS|OU))\b")
_RE_HARDSUB = re.compile(r"\b(?:HC|hard[\s.\-_]?(?:coded|subs?|subbed))\b", re.I)
_RE_10BIT = re.compile(r"\b10[\s.\-_]?bits?\b", re.I)
_RE_EXT = re.compile(r"\.([A-Za-z0-9]{2,4})$")


@dataclass(slots=True)
class Attrs:
    resolution: str = "unknown"  # 2160p|1080p|720p|480p|unknown
    video_codec: str | None = None  # h264|hevc|av1|vp9|mpeg2|mpeg4
    hdr: list[str] = field(default_factory=list)  # dv|hdr10|hdr10plus|hlg
    dv_profile: int | None = None
    audio: list[str] = field(default_factory=list)  # codecs best-first, plus "atmos" flag
    channels: str | None = None  # "7.1"
    container: str | None = None  # mkv|mp4|webm|ts|avi
    quality: str | None = None  # PTT quality: "BluRay REMUX", "WEB-DL", ...
    languages: list[str] = field(default_factory=list)
    multi: bool = False
    dubbed: bool = False
    seasons: list[int] = field(default_factory=list)
    episodes: list[int] = field(default_factory=list)
    complete: bool = False
    year: int | None = None
    title: str = ""
    trash: list[str] = field(default_factory=list)  # reasons it was rejected by RTN (CAM/TS/…)
    sample: bool = False
    container_guessed: bool = False

    @property
    def remux(self) -> bool:
        return bool(self.quality and "REMUX" in self.quality.upper())

    @property
    def atmos(self) -> bool:
        return "atmos" in self.audio

    @property
    def audio_codecs(self) -> list[str]:
        return [a for a in self.audio if a != "atmos"]


def _res(r: str | None) -> str:
    r = (r or "").lower()
    if r in ("2160p", "4k"):
        return "2160p"
    return {
        "1440p": "1080p",
        "1080p": "1080p",
        "1080i": "1080p",
        "720p": "720p",
        "576p": "480p",
        "480p": "480p",
        "360p": "480p",
        "240p": "480p",
    }.get(r, "unknown")


def ext_container(name: str | None) -> str | None:
    if not name:
        return None
    m = _RE_EXT.search(name.strip())
    return CONTAINER_OF_EXT.get(m.group(1).lower()) if m else None


def _settings() -> SettingsModel:
    s = SettingsModel(name="ftbtv")
    s.resolutions.r2160p = s.resolutions.r480p = s.resolutions.r360p = True
    # Defaults refuse remux/DV/AV1/BDRip etc. We want them; device filtering decides playability.
    for cat, keys in {
        "quality": ["av1", "remux", "dvd", "mpeg"],
        "rips": ["bdrip", "dvdrip", "uhdrip", "webdlrip", "tvrip", "satrip"],
        "hdr": ["dolby_vision"],
        "audio": ["mp3", "mono"],
        "extras": ["documentary", "converted", "site"],
    }.items():
        group = getattr(s.custom_ranks, cat)
        for k in keys:
            setattr(group, k, CustomRank(fetch=True))
    # Keep refusing: CAM/TS/TC/SCR/R5/PDTV (trash), 3D, upscaled, adult.
    s.options.remove_ranks_under = -10_000_000
    s.options.title_similarity = 0.0
    return s


SETTINGS = _settings()


class Ranking(DefaultRanking):
    """RTN's default model tuned for direct play: lossless audio/remux still win for `best`, but
    language/dub penalties matter and HEVC/AVC don't dominate."""

    dubbed: int = -3000
    hevc: int = 200
    avc: int = 200
    av1: int = 100
    webrip: int = -500
    bdrip: int = -1000
    uhdrip: int = -1000
    dvdrip: int = -6000
    hdtv: int = -2000


RANKING = Ranking()


def _merge(a: Attrs, b: Attrs) -> Attrs:
    """Fill gaps in `a` (from the torrent title) with what the file name says."""
    if a.resolution == "unknown":
        a.resolution = b.resolution
    a.video_codec = a.video_codec or b.video_codec
    for h in b.hdr:
        if h not in a.hdr:
            a.hdr.append(h)
    a.dv_profile = a.dv_profile or b.dv_profile
    for x in b.audio:
        if x not in a.audio:
            a.audio.append(x)
    a.audio.sort(key=lambda x: AUDIO_ORDER.index(x) if x in AUDIO_ORDER else 99)  # "atmos" sorts last
    a.channels = a.channels or b.channels
    a.quality = a.quality or b.quality
    a.sample = a.sample or b.sample
    if b.container and not b.container_guessed:
        a.container, a.container_guessed = b.container, False
    return a


def attrs_from(p: ParsedData) -> Attrs:
    raw = p.raw_title
    a = Attrs(
        resolution=_res(p.resolution),
        video_codec=_CODEC.get((p.codec or "").lower()),
        quality=p.quality,
        languages=list(p.languages),
        dubbed=bool(p.dubbed),
        seasons=list(p.seasons),
        episodes=list(p.episodes),
        complete=bool(p.complete),
        year=p.year,
        title=p.parsed_title or "",
        sample="Sample" in (p.extras or []),
        multi=bool(_RE_MULTI.search(raw)),
    )
    if a.languages and "en" not in a.languages and _RE_ENGLISH.search(raw):
        a.languages.append("en")  # e.g. "… + Original Eng + Sub Rus"
    if a.resolution == "unknown" and re.search(r"\b(?:4k|uhd)\b", raw, re.I):
        a.resolution = "2160p"
    # HDR
    hdr: list[str] = []
    if "DV" in p.hdr:
        hdr.append("dv")
    if "HDR10+" in p.hdr or _RE_HDR10P.search(raw):
        hdr += ["hdr10plus", "hdr10"]
    elif "HDR" in p.hdr:
        hdr.append("hdr10")
    if _RE_HLG.search(raw):
        hdr.append("hlg")
    a.hdr = list(dict.fromkeys(hdr))
    if "dv" in a.hdr:
        m = _RE_DVP.search(raw)
        a.dv_profile = int(m.group(1) or m.group(2)) if m else None
    # audio
    audio = {_AUDIO[x] for x in p.audio if x in _AUDIO}
    if _RE_DTSHD.search(raw):
        audio.discard("dts")
        audio.add("dtshd")
    if _RE_TRUEHD.search(raw):
        audio.add("truehd")
    if _RE_OPUS.search(raw):
        audio.add("opus")
    a.audio = sorted(audio - {"atmos"}, key=lambda x: AUDIO_ORDER.index(x) if x in AUDIO_ORDER else 99)
    if "atmos" in audio:
        a.audio.append("atmos")  # a flag, always last
    a.channels = p.channels[0] if p.channels else None
    # container
    a.container = CONTAINER_OF_EXT.get((p.extension or p.container or "").lower()) or ext_container(raw)
    if a.container is None:
        a.container_guessed = True
        a.container = "mp4" if (_RE_YTS.search(raw) or _RE_MP4.search(raw)) else "mkv"
    # "Atmos" alone: TrueHD on discs, E-AC3 on streaming releases
    if a.audio == ["atmos"]:
        q = (a.quality or "").upper()
        a.audio = ["truehd", "atmos"] if ("REMUX" in q or "BLURAY" in q) else ["eac3", "atmos"]
    # implied codec
    if a.video_codec is None and (a.hdr or a.resolution == "2160p"):
        a.video_codec = "hevc"
    # trash (RTN): CAM, TS, TC, screeners, 3D, upscaled, adult …
    ok, failed = check_fetch(p, SETTINGS, speed_mode=False)
    trash = set(failed) if not ok else set()
    if _RE_3D.search(raw):
        trash.add("3d")
    if _RE_HARDSUB.search(raw):
        trash.add("hardcoded subs")
    a.trash = sorted(trash)
    return a


def infer_dv_profile(a: Attrs) -> int | None:
    """Explicit profile if named; else BluRay/remux DV → 7 (HDR10 base), WEB DV with HDR10 → 8, WEB DV alone → 5."""
    if "dv" not in a.hdr:
        return None
    if a.dv_profile:
        return a.dv_profile
    q = (a.quality or "").upper()
    if "REMUX" in q or "BLURAY" in q or "UHD" in q:
        return 7
    if "hdr10" in a.hdr:
        return 8
    return 5


MAX_NAME = 300


def short_name(name: str) -> str:
    """At most MAX_NAME characters. The parsers' regexes take time quadratic in the length: 2 ms for a normal name, 10 s
    for 1500 characters. File names can't be longer than 255; the few longer torrent titles have the title at the start
    and the tags (and extension) at the end, with cast and genre lists in between, so the middle is what goes."""
    return name if len(name) <= MAX_NAME else f"{name[:199]} {name[-100:]}"


_pool = ThreadPoolExecutor(1, thread_name_prefix="ftbtv-parse")


async def off_loop[T](fn: Callable[..., T], *args) -> T:
    """Run parsing work for many names without blocking other requests. One worker: it's CPU work."""
    return await asyncio.get_running_loop().run_in_executor(_pool, fn, *args)


def parse_release(raw_title: str, file_name: str | None = None) -> tuple[Attrs, int]:
    """Parse a torrent title (and optionally the chosen file name). Returns (attrs, RTN rank)."""
    p = parse(short_name(raw_title))
    a = attrs_from(p)
    rank = get_rank(p, SETTINGS, RANKING)
    if file_name:
        fp = parse(short_name(file_name))
        fa = attrs_from(fp)
        _merge(a, fa)
        if fa.sample:
            a.sample = True
        if not a.seasons and fa.seasons:
            a.seasons = fa.seasons
        if not a.episodes and fa.episodes:
            a.episodes = fa.episodes
        rank = max(rank, get_rank(fp, SETTINGS, RANKING)) if rank == 0 else rank
    a.dv_profile = infer_dv_profile(a)
    return a, rank


def language_ok(a: Attrs, original_language: str | None) -> tuple[bool, str | None]:
    """Keep releases with English or the title's original-language audio.

    No language tag ⇒ assumed original/English (scene convention). MULTi/dual-audio ⇒ assumed to keep the
    original track. A foreign-only tag (e.g. FRENCH for an English film) or DUBBED-only ⇒ rejected."""
    langs = set(a.languages)
    orig = (original_language or "en").lower()
    if not langs:
        return True, None
    if "en" in langs or orig in langs or a.multi:
        return True, None
    return False, "audio language: " + "/".join(sorted(langs))


def lang_bonus(a: Attrs, original_language: str | None) -> int:
    """Small preference for releases explicitly carrying English/original audio and no dub penalty."""
    orig = (original_language or "en").lower()
    if not a.languages:
        return 0
    if orig in a.languages or "en" in a.languages:
        return 200
    return -500


# ── junk ─────────────────────────────────────────────────────────────────────
# Scene "WEB" releases (untouched streams, "Title.Year.1080p.WEB.h264-GROUP") are never this small. Fakes for new
# films copy that naming and real group tags ("Dune.Part.Three.2026.1080p.WEB.h264-ETHEL", 1.5 GB for 151 min =
# 1.3 Mbps) and rank like the real thing, so size per minute is the tell. Only the scene "WEB" label is checked: P2P
# "WEB-DL" names and re-encodes (YTS, x265/HEVC, 10-bit, WEBRip) can legitimately be small.
MIN_WEB_MBPS = {"1080p": 2.5, "2160p": 6.0}


def too_small(a: Attrs, raw_title: str, size: int | None, runtime_min: int | None) -> str | None:
    floor = MIN_WEB_MBPS.get(a.resolution)
    if floor is None or not size or not runtime_min or runtime_min < 20:
        return None
    if a.quality != "WEB" or a.video_codec not in (None, "h264"):
        return None
    if _RE_YTS.search(raw_title) or _RE_10BIT.search(raw_title):
        return None
    mbps = size * 8 / (runtime_min * 60) / 1e6
    if mbps < floor:
        return f"too small for a {a.resolution} {a.quality} release ({mbps:.1f} Mbps), likely fake"
    return None


LIBRARY_TRASH = {"hardcoded subs", "3d"}


def junk_reason(
    a: Attrs,
    rank: int,
    raw_title: str,
    original_language: str | None,
    size: int | None,
    runtime_min: int | None,
    *,
    library: bool = False,
) -> str | None:
    """Why a release should never be offered, or None.

    Rank ≤ 0 alone isn't junk (old titles may only have DVDRips/BDRips; they're offered only when nothing ranks
    positive), but rank ≤ 0 with no identifiable source ("Dune: Part Three (2026) (1080P)") is: real releases name
    their source. Library versions (chosen earlier) get a narrower check: Russian-tracker remuxes
    usually carry English audio and an old DVDRip may be a title's only copy, so language and most RTN trash flags
    don't hide them; hiding one just means the next play searches again."""
    trash = [t for t in a.trash if t in LIBRARY_TRASH] if library else a.trash
    if trash:
        return "trash: " + ",".join(trash)
    if not library:
        if a.sample:
            return "sample"
        ok, why = language_ok(a, original_language)
        if not ok:
            return why
    if rank <= 0 and not a.quality:
        return "unlabelled low-rank release"
    return too_small(a, raw_title, size, runtime_min)
