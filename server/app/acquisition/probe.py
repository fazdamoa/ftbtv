"""ffprobe of stored Versions over a freshly minted TorBox CDN link (range requests, no full download)."""

import asyncio
import contextlib
import json
import logging

from sqlalchemy import or_, select

from app.acquisition.service import file_id_for
from app.clients.torbox import TorboxError, get_torbox
from app.config import get_settings
from app.db import sessionmaker
from app.models import Torrent, Version
from app.playback.finish import MAX_MS

log = logging.getLogger("ftbtv.acquisition.probe")

PROBE_TIMEOUT = 30.0
PROBE_CONCURRENCY = 2
MAX_OUTPUT = 4 * 1024 * 1024
PROBE_BATCH = 2  # per loop tick; with tasks.PROBE_INTERVAL=120 s that's ≤ 60 probes (requestdl links) per hour

_AUDIO = {
    "truehd": "truehd",
    "eac3": "eac3",
    "ac3": "ac3",
    "aac": "aac",
    "flac": "flac",
    "opus": "opus",
    "mp3": "mp3",
    "dts": "dts",
}
_VIDEO = {"h264": "h264", "hevc": "hevc", "av1": "av1", "vp9": "vp9", "mpeg2video": "mpeg2", "mpeg4": "mpeg4"}
_AUDIO_RANK = ["truehd", "dtshd", "dts", "eac3", "ac3", "flac", "opus", "aac", "mp3"]


def _resolution(w: int, h: int) -> str:
    if w >= 3200 or h >= 1800:
        return "2160p"
    if w >= 1700 or h >= 1000:
        return "1080p"
    if w >= 1200 or h >= 700:
        return "720p"
    return "480p" if w or h else "unknown"


def summarize(data: dict, file_name: str = "") -> dict:
    """Map ffprobe JSON to Version fields + a compact `probe` summary."""
    streams = data.get("streams") or []
    fmt = data.get("format") or {}
    video = next(
        (s for s in streams if s.get("codec_type") == "video" and not (s.get("disposition") or {}).get("attached_pic")),
        None,
    )
    out: dict = {
        "probe": {
            "format": fmt.get("format_name"),
            "bitrate": int(fmt.get("bit_rate") or 0) or None,
            "chapters": len(data.get("chapters") or []),
            "audio": [],
            "subtitles": [],
        }
    }
    hdr: list[str] = []
    dv_profile = None
    if video:
        w, h = int(video.get("width") or 0), int(video.get("height") or 0)
        out["video_codec"] = _VIDEO.get(video.get("codec_name") or "", video.get("codec_name"))
        out["resolution"] = _resolution(w, h)
        transfer = video.get("color_transfer") or ""
        for sd in video.get("side_data_list") or []:
            t = (sd.get("side_data_type") or "").lower()
            if "dovi" in t or "dolby vision" in t:
                dv_profile = sd.get("dv_profile")
                hdr.append("dv")
                if sd.get("dv_bl_signal_compatibility_id") in (1, 6):
                    hdr.append("hdr10")
                elif sd.get("dv_bl_signal_compatibility_id") == 4:
                    hdr.append("hlg")
            if "2094-40" in t or "hdr10+" in t:
                hdr.append("hdr10plus")
        if transfer == "smpte2084":
            hdr.append("hdr10")
        elif transfer == "arib-std-b67":
            hdr.append("hlg")
        out["probe"]["video"] = {
            "codec": video.get("codec_name"),
            "profile": video.get("profile"),
            "width": w,
            "height": h,
            "pix_fmt": video.get("pix_fmt"),
            "transfer": transfer or None,
            "dv_profile": dv_profile,
        }
    out["hdr"] = list(dict.fromkeys(hdr))
    out["dv_profile"] = dv_profile
    audio: list[str] = []
    atmos = False
    for s in streams:
        tags = s.get("tags") or {}
        if s.get("codec_type") == "audio":
            name = s.get("codec_name") or ""
            profile = s.get("profile") or ""
            codec = _AUDIO.get(name, name)
            if name == "dts" and ("HD" in profile.upper() or "X" in profile.upper().split()):
                codec = "dtshd"
            if "atmos" in profile.lower() or "atmos" in (tags.get("title") or "").lower():
                atmos = True
            audio.append(codec)
            out["probe"]["audio"].append(
                {
                    "codec": codec,
                    "profile": profile or None,
                    "channels": s.get("channels"),
                    "lang": tags.get("language"),
                    "title": tags.get("title"),
                    "default": bool((s.get("disposition") or {}).get("default")),
                }
            )
        elif s.get("codec_type") == "subtitle":
            out["probe"]["subtitles"].append(
                {
                    "codec": s.get("codec_name"),
                    "lang": tags.get("language"),
                    "forced": bool((s.get("disposition") or {}).get("forced")),
                    "title": tags.get("title"),
                }
            )
    uniq = sorted(dict.fromkeys(audio), key=lambda a: _AUDIO_RANK.index(a) if a in _AUDIO_RANK else 99)
    out["audio"] = uniq + (["atmos"] if atmos else [])
    fname = (fmt.get("format_name") or "").split(",")
    if "matroska" in fname:
        out["container"] = "webm" if file_name.lower().endswith(".webm") else "mkv"
    elif "mov" in fname or "mp4" in fname:
        out["container"] = "mp4"
    elif "mpegts" in fname:
        out["container"] = "ts"
    elif "avi" in fname:
        out["container"] = "avi"
    if fmt.get("duration"):
        out["duration_ms"] = min(MAX_MS, max(0, int(float(fmt["duration"]) * 1000)))
    return out


async def run_ffprobe(url: str) -> dict:
    """`url` holds the TorBox key, and a process's arguments are visible to every user of the machine, so ffprobe reads
    it from its standard input (`-/i` loads an option's value from a file; ffprobe 7.0 and newer). Its error output can
    quote the URL and is thrown away. Only real video containers are opened: a playlist posing as a video could make
    ffprobe fetch other addresses."""
    proc = await asyncio.create_subprocess_exec(
        get_settings().ffprobe_path,
        "-v",
        "error",
        "-print_format",
        "json",
        "-show_streams",
        "-show_format",
        "-show_chapters",
        "-protocol_whitelist",
        "http,https,tcp,tls,crypto,httpproxy",
        "-format_whitelist",
        "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2,mpegts,avi",
        "-/i",
        "pipe:0",
        stdin=asyncio.subprocess.PIPE,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.DEVNULL,
    )
    out = bytearray()
    try:
        async with asyncio.timeout(PROBE_TIMEOUT):
            with contextlib.suppress(BrokenPipeError, ConnectionResetError):
                proc.stdin.write(url.encode())
                await proc.stdin.drain()
            proc.stdin.close()
            while chunk := await proc.stdout.read(65_536):
                out += chunk
                if len(out) > MAX_OUTPUT:
                    raise RuntimeError("ffprobe output too large")
            await proc.wait()
    finally:
        if proc.returncode is None:
            proc.kill()
            await proc.wait()
    if proc.returncode != 0:
        raise RuntimeError(f"ffprobe exit {proc.returncode}")
    return json.loads(out or b"{}")


async def probe_version(version_id: int) -> str:
    """Probe one Version; returns the new probe_status."""
    async with sessionmaker()() as db:
        v = await db.get(Version, version_id)
        if v is None:
            return "gone"
        t = await db.get(Torrent, v.torrent_id)
        if t is None or not t.torbox_id or t.state == "missing":
            return "skipped"  # stays pending until the torrent is healed (self-heal on play / reconcile)
        try:
            fid = await file_id_for(db, v)
            url = await get_torbox().request_link(t.torbox_id, fid)
            s = summarize(await run_ffprobe(url), v.file_name)
        except (TorboxError, RuntimeError, TimeoutError, ValueError, TypeError, OverflowError, OSError) as e:
            log.info("probe of version %s failed: %s", v.id, type(e).__name__)
            v.probe_status = "failed"
            await db.commit()
            return "failed"
        for k in ("video_codec", "resolution", "container", "duration_ms"):
            if s.get(k):
                setattr(v, k, s[k])
        if "video_codec" in s:
            v.hdr, v.dv_profile = s["hdr"], s["dv_profile"]
        if s.get("audio"):
            v.audio = s["audio"]
        v.probe = s["probe"]
        v.probe_status = "ok"
        await db.commit()
        return "ok"


async def probe_pending(limit: int = PROBE_BATCH) -> int:
    """Probe up to `limit` pending versions (newest first) whose torrent is live in the account."""
    async with sessionmaker()() as db:
        ids = list(
            (
                await db.execute(
                    select(Version.id)
                    .join(Torrent, Torrent.id == Version.torrent_id)
                    .where(Version.probe_status == "pending", Version.status == "ok")
                    .where(Torrent.torbox_id.is_not(None), or_(Torrent.state.is_(None), Torrent.state != "missing"))
                    .order_by(Version.created_at.desc())
                    .limit(limit)
                )
            ).scalars()
        )
    sem = asyncio.Semaphore(PROBE_CONCURRENCY)

    async def one(vid: int) -> None:
        async with sem:
            await probe_version(vid)

    await asyncio.gather(*(one(i) for i in ids))
    return len(ids)
