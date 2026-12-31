"""Device-aware playability and ordering. Pure functions, no I/O."""

from dataclasses import dataclass

from app.acquisition.parsing import Attrs
from app.schemas import DeviceProfile

RES_HEIGHT = {"2160p": 2160, "1080p": 1080, "720p": 720, "480p": 480}
RES_WIDTH = {"2160p": 3840, "1080p": 1920, "720p": 1280, "480p": 854}
RES_TIER = {"2160p": 4, "1080p": 3, "720p": 2, "480p": 1, "unknown": 1}

# Chromecast with Google TV (4K): HEVC/H.264/VP9, HDR10/HDR10+/HLG/DV (5, 8), AAC/Opus/MP3/FLAC decode,
# AC3/E-AC3 passthrough. MKV only with h264/hevc + aac/ac3/eac3/opus/mp3 (checked in playability()).
CAST_PROFILE = DeviceProfile(
    model="Chromecast with Google TV",
    form_factor="tv",
    max_width=3840,
    max_height=2160,
    video_codecs=["h264", "hevc", "vp9"],
    hdr=["hdr10", "hdr10plus", "hlg", "dv"],
    dolby_vision_profiles=[5, 8],
    audio_decode=["aac", "opus", "mp3", "flac"],
    audio_passthrough=["ac3", "eac3"],
    containers=["mp4", "webm", "mkv"],
    quality="balanced",
)
CAST_MKV_AUDIO = {"aac", "ac3", "eac3", "opus", "mp3"}
CAST_MKV_VIDEO = {"h264", "hevc"}

# Default for background requests/follows: a capable 4K TV with an AVR (create_request docstring: 'tv best').
TV_BEST_PROFILE = DeviceProfile(
    model="default-tv",
    form_factor="tv",
    max_width=3840,
    max_height=2160,
    video_codecs=["h264", "hevc", "av1", "vp9", "mpeg2"],
    hdr=["hdr10", "hdr10plus", "hlg", "dv"],
    dolby_vision_profiles=[5, 8],
    audio_decode=["aac", "ac3", "eac3", "dts", "dtshd", "truehd", "flac", "opus", "mp3"],
    audio_passthrough=["ac3", "eac3", "dts", "dtshd", "truehd"],
    containers=["mkv", "mp4", "webm", "ts"],
    quality="best",
)


def effective_device(device: DeviceProfile, purpose: str) -> DeviceProfile:
    if purpose == "cast":
        return CAST_PROFILE.model_copy(update={"quality": device.quality})
    if purpose == "download":
        # Downloads: the best quality inside the limits the app sends (maxWidth/maxHeight, maxSizeBytes).
        return device.model_copy(update={"quality": "best"})
    return device


def too_big(size: int | None, d: DeviceProfile) -> str | None:
    if d.max_size_bytes and size and size > d.max_size_bytes:
        return f"larger than the {d.max_size_bytes / 1e9:g} GB download limit"
    return None


def _fits_display(res: str, d: DeviceProfile) -> bool:
    if res not in RES_HEIGHT:
        return True
    long_d, short_d = max(d.max_width, d.max_height), min(d.max_width, d.max_height)
    # 5 % slack for odd panels (e.g. 1920x1032 usable modes).
    return RES_WIDTH[res] <= long_d * 1.05 or RES_HEIGHT[res] <= short_d * 1.05


def playability(
    a: Attrs, device: DeviceProfile, purpose: str = "local", size: int | None = None
) -> tuple[bool, str | None]:
    """Can `device` (or the cast receiver) direct-play a release with these attributes (and, when the device sets
    maxSizeBytes, is the file small enough)? `size`: the item's file size, None when unknown (e.g. a season pack)."""
    d = effective_device(device, purpose)
    if big := too_big(size, d):
        return False, big
    if not _fits_display(a.resolution, d):
        return False, f"{a.resolution} is above the display ({d.max_width}x{d.max_height})"
    codec = a.video_codec or "h264"
    if codec not in d.video_codecs:
        return False, f"video codec {codec} not supported"
    # HDR / Dolby Vision
    if "dv" in a.hdr:
        prof = a.dv_profile or 8
        dv_ok = "dv" in d.hdr and prof in d.dolby_vision_profiles
        if not dv_ok:
            if prof in (7, 8):
                if "hdr10" not in d.hdr:
                    return False, f"Dolby Vision P{prof} needs an HDR10 display"
            else:
                return False, f"Dolby Vision profile {prof} has no HDR fallback on this device"
    elif ("hdr10" in a.hdr or "hdr10plus" in a.hdr) and "hdr10" not in d.hdr and "hdr10plus" not in d.hdr:
        return False, "HDR10 needs an HDR display"
    # HLG is SDR-compatible: always fine.
    # audio: at least one listed track must decode or pass through. Unknown audio ⇒ assume AC3/AAC (fine).
    codecs = a.audio_codecs
    can = set(d.audio_decode) | set(d.audio_passthrough)
    if "dts" in can:
        can.add("dtshd")  # DTS-HD/DTS:X always carries a DTS core
    if codecs and not any(c in can for c in codecs):
        return False, f"audio {'/'.join(codecs)} can't be decoded or passed through"
    # container
    cont = a.container or "mkv"
    if cont not in d.containers:
        return False, f"container {cont} not supported"
    if purpose == "cast" and cont == "mkv":
        if codec not in CAST_MKV_VIDEO:
            return False, "Chromecast plays MKV only with H.264/HEVC"
        if codecs and not all(c in CAST_MKV_AUDIO for c in codecs):
            return False, f"Chromecast plays MKV only with AAC/AC3/E-AC3/Opus audio (has {'/'.join(codecs)})"
    return True, None


def wants_upgrade(a: Attrs, device: DeviceProfile, purpose: str) -> bool:
    """A library version below what the display can show (e.g. 1080p on a 4K TV) is worth a quick search
    for something better before playing it. dataSaver never upgrades."""
    d = effective_device(device, purpose)
    if d.quality == "dataSaver":
        return False
    target = next((RES_TIER[r] for r in ("2160p", "1080p", "720p") if _fits_display(r, d)), 1)
    return RES_TIER.get(a.resolution, 1) < target


def size_cap_bytes(runtime_min: int | None) -> int:
    """quality=balanced cap: ~25 GB per 2 h, scaled by runtime (episodes ~45 min ⇒ ~9.4 GB)."""
    minutes = runtime_min or 120
    return int(25e9 * max(minutes, 20) / 120)


_QUALITY_TIER = {"BluRay REMUX": 5, "REMUX": 5, "BluRay": 4, "WEB-DL": 3, "WEB": 3, "WEBMux": 2, "WEBRip": 2}


@dataclass(slots=True)
class Orderable:
    """What order() needs per candidate (library version or search result)."""

    attrs: Attrs
    rank: int
    size: int | None
    cached: bool
    in_library: bool
    playable: bool
    seeders: int | None = None


LIBRARY_BONUS = 1500


def sort_key(o: Orderable, device: DeviceProfile, purpose: str, runtime_min: int | None = None) -> tuple:
    """Higher is better (use with reverse=True). Right after playability comes `good` (RTN rank > 0): a release
    ranking ≤ 0 (WEBRip/BDRip/foreign/dual-language…) is only chosen when nothing positive is playable."""
    d = effective_device(device, purpose)
    a = o.attrs
    good = o.rank > 0
    res = RES_TIER.get(a.resolution, 1)
    size = o.size or 0
    rank = o.rank + (LIBRARY_BONUS if o.in_library else 0)
    qt = _QUALITY_TIER.get(a.quality or "", 1)
    sane = not (a.resolution in ("1080p", "2160p") and 0 < size < 300e6)  # 1080p in 200 MB is junk
    if purpose == "download":
        # Size is already capped by the profile, so within a resolution a bigger file means a higher bitrate:
        # prefer it in 2 GB steps (a 2 GB YTS encode loses to a 7 GB WEB-DL), then rank.
        return (o.playable, good, sane, res, int(size // 2e9), rank, o.cached, size)
    if d.quality == "best":
        return (o.playable, good, sane, res, qt >= 4, rank, o.cached, size)
    if d.quality == "dataSaver":
        within = RES_TIER.get(a.resolution, 1) <= 3
        reasonable = size == 0 or size >= 250e6
        mid = res if res <= 3 else 0
        # Data saver asked for the smallest sensible file; junk is already filtered, so rank only breaks ties.
        return (o.playable, within, reasonable, mid >= 2, o.cached, -size if size else -(10**13), good, rank)
    # balanced
    cap = size_cap_bytes(runtime_min)
    within = size == 0 or size <= cap
    if d.form_factor == "phone":
        # Phones: WEB-DL 1080p sweet spot; lossless audio and remux buy nothing on a phone speaker.
        bal = rank - (10000 if a.remux else 0) - (2000 if {"truehd", "dtshd"} & set(a.audio) else 0)
        bal += 6000 if a.quality in ("WEB-DL", "WEB") else 0
        return (o.playable, good, within, sane, res, bal, o.cached, -size)
    return (o.playable, good, within, sane, res, rank, o.cached, size)


def order[T](items: list[T], key_of, device: DeviceProfile, purpose: str, runtime_min: int | None = None) -> list[T]:
    """Stable sort of arbitrary items, `key_of(item) -> Orderable`, best first."""
    return sorted(items, key=lambda it: sort_key(key_of(it), device, purpose, runtime_min), reverse=True)


_AUDIO_LABEL = {
    "truehd": "TrueHD",
    "dtshd": "DTS-HD",
    "dts": "DTS",
    "eac3": "DD+",
    "ac3": "DD",
    "aac": "AAC",
    "flac": "FLAC",
    "opus": "Opus",
    "mp3": "MP3",
}
_HDR_LABEL = {"dv": "DV", "hdr10plus": "HDR10+", "hdr10": "HDR10", "hlg": "HLG"}
_Q_LABEL = {
    "BluRay REMUX": "Remux",
    "REMUX": "Remux",
    "BluRay": "BluRay",
    "WEB-DL": "WEB-DL",
    "WEB": "WEB",
    "WEBRip": "WEBRip",
    "HDTV": "HDTV",
}


def label(a: Attrs) -> str:
    """'2160p · Remux · DV · HDR10 · TrueHD Atmos 7.1'"""
    parts = [a.resolution if a.resolution != "unknown" else "SD/unknown"]
    if q := _Q_LABEL.get(a.quality or ""):
        parts.append(q)
    hdr = [h for h in ("dv", "hdr10plus", "hdr10", "hlg") if h in a.hdr]
    if "hdr10plus" in hdr and "hdr10" in hdr:
        hdr.remove("hdr10")
    parts += [_HDR_LABEL[h] for h in hdr]
    codecs = a.audio_codecs
    if codecs or a.channels or a.atmos:
        au = _AUDIO_LABEL.get(codecs[0], codecs[0].upper()) if codecs else ""
        if a.atmos:
            au = (au + " Atmos").strip()
        if a.channels:
            au = (au + " " + a.channels).strip()
        parts.append(au)
    return " · ".join(parts)
