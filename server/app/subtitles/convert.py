"""Normalize downloaded subtitles to UTF-8 SubRip: decode (BOM → UTF-8 → cp1252 → latin-1), then keep SRT,
convert WebVTT and ASS/SSA, reject anything else (MicroDVD, binary formats) with ConvertError."""

import re
import zlib
from collections.abc import Iterator


class ConvertError(Exception):
    pass


# ── decoding ─────────────────────────────────────────────────────────────────
_BOMS = (
    (b"\xef\xbb\xbf", "utf-8"),
    (b"\xff\xfe\x00\x00", "utf-32-le"),
    (b"\x00\x00\xfe\xff", "utf-32-be"),
    (b"\xff\xfe", "utf-16-le"),
    (b"\xfe\xff", "utf-16-be"),
)


MAX_TEXT = 5 * 1024 * 1024  # unpacked; subtitle files are 50-200 KB


def _gunzip(raw: bytes) -> bytes:
    d = zlib.decompressobj(31)
    try:
        out = d.decompress(raw, MAX_TEXT + 1)
    except zlib.error:
        raise ConvertError("corrupt gzip") from None
    if len(out) > MAX_TEXT:
        raise ConvertError("too large")
    if not d.eof:
        raise ConvertError("corrupt gzip")
    return out


def decode(raw: bytes) -> str:
    if raw[:2] == b"\x1f\x8b":
        raw = _gunzip(raw)
    if len(raw) > MAX_TEXT:
        raise ConvertError("too large")
    for bom, enc in _BOMS:
        if raw.startswith(bom):
            try:
                return raw[len(bom) :].decode(enc)
            except UnicodeDecodeError:
                raise ConvertError(f"bad {enc} data") from None
    # BOM-less UTF-16: lots of NULs at odd/even positions
    sample = raw[:4000]
    if sample and sample.count(b"\x00") > len(sample) // 4:
        enc = "utf-16-le" if sample[1::2].count(0) > sample[0::2].count(0) else "utf-16-be"
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            raise ConvertError("binary file") from None
    try:
        return raw.decode("utf-8")
    except UnicodeDecodeError:
        pass
    try:
        return raw.decode("cp1252")
    except UnicodeDecodeError:
        return raw.decode("latin-1")


# ── formats ──────────────────────────────────────────────────────────────────
_SRT_TIME = re.compile(
    r"^[ \t]*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})[ \t]*-->[ \t]*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})", re.M
)
_VTT_TIME = re.compile(r"^\s*((?:\d{1,4}:)?\d{2}:\d{2}\.\d{3})\s+-->\s+((?:\d{1,4}:)?\d{2}:\d{2}\.\d{3})")


def _blocks(text: str) -> Iterator[list[str]]:
    """Runs of non-blank lines."""
    block: list[str] = []
    for line in text.split("\n"):
        if line.strip():
            block.append(line)
        elif block:
            yield block
            block = []
    if block:
        yield block


def _ms_to_srt(ms: int) -> str:
    ms = max(0, ms)
    h, rem = divmod(ms, 3_600_000)
    m, rem = divmod(rem, 60_000)
    s, ms = divmod(rem, 1000)
    return f"{h:02d}:{m:02d}:{s:02d},{ms:03d}"


def _cues_to_srt(cues: list[tuple[int, int, str]]) -> str:
    blocks = []
    for i, (start, end, text) in enumerate(cues, 1):
        blocks.append(f"{i}\n{_ms_to_srt(start)} --> {_ms_to_srt(end)}\n{text}\n")
    if not blocks:
        raise ConvertError("no cues")
    return "\n".join(blocks)


def _normalize_srt(text: str) -> str:
    cues = []
    for lines in _blocks(text):
        idx = next((i for i, ln in enumerate(lines) if _SRT_TIME.match(ln)), None)
        if idx is None:
            continue
        m = _SRT_TIME.match(lines[idx])
        h1, m1, s1, f1, h2, m2, s2, f2 = m.groups()
        start = ((int(h1) * 60 + int(m1)) * 60 + int(s1)) * 1000 + int(f1.ljust(3, "0"))
        end = ((int(h2) * 60 + int(m2)) * 60 + int(s2)) * 1000 + int(f2.ljust(3, "0"))
        body = "\n".join(ln.rstrip() for ln in lines[idx + 1 :]).strip("\n")
        if body.strip():
            cues.append((start, end, body))
    return _cues_to_srt(cues)


def _vtt_ms(t: str) -> int:
    parts = t.split(":")
    if len(parts) == 2:
        parts.insert(0, "0")
    h, m, rest = parts
    s, ms = rest.split(".")
    return ((int(h) * 60 + int(m)) * 60 + int(s)) * 1000 + int(ms)


_VTT_TAG = re.compile(r"</?(?:c|v|lang|ruby|rt)(?:[.\s][^<>]*)?>|<\d{2}:[\d:.]+>")


def vtt_to_srt(text: str) -> str:
    cues = []
    for lines in _blocks(text):
        if lines[0].startswith(("WEBVTT", "NOTE", "STYLE", "REGION")):
            continue
        idx = next((i for i, ln in enumerate(lines) if _VTT_TIME.match(ln)), None)
        if idx is None:
            continue
        m = _VTT_TIME.match(lines[idx])
        body = _VTT_TAG.sub("", "\n".join(lines[idx + 1 :])).strip()
        if body:
            cues.append((_vtt_ms(m[1]), _vtt_ms(m[2]), body))
    return _cues_to_srt(cues)


_ASS_TIME = re.compile(r"^(\d{1,4}):(\d{2}):(\d{2})[.:](\d{1,3})$")
_ASS_OVERRIDE = re.compile(r"\{[^{}]*\}")


def _ass_ms(t: str) -> int:
    m = _ASS_TIME.match(t.strip())
    if not m:
        raise ValueError(t)
    h, mi, s, frac = m.groups()
    return ((int(h) * 60 + int(mi)) * 60 + int(s)) * 1000 + int(frac.ljust(3, "0")[:3])


def ass_to_srt(text: str) -> str:
    fmt: list[str] | None = None
    in_events = False
    cues = []
    for line in text.split("\n"):
        stripped = line.strip()
        if stripped.startswith("["):
            in_events = stripped.lower() == "[events]"
            continue
        if not in_events:
            continue
        if stripped.lower().startswith("format:"):
            fmt = [f.strip().lower() for f in stripped.split(":", 1)[1].split(",")]
            continue
        if not stripped.lower().startswith("dialogue:") or not fmt:
            continue
        values = stripped.split(":", 1)[1].split(",", len(fmt) - 1)
        if len(values) != len(fmt):
            continue
        row = dict(zip(fmt, values, strict=True))
        try:
            start, end = _ass_ms(row["start"]), _ass_ms(row["end"])
        except (KeyError, ValueError):
            continue
        body = _ASS_OVERRIDE.sub("", row.get("text", ""))
        body = body.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ").strip()
        if body:
            cues.append((start, end, body))
    cues.sort(key=lambda c: (c[0], c[1]))
    return _cues_to_srt(cues)


def to_srt(raw: bytes, file_name: str | None = None) -> str:
    """Raw downloaded bytes → normalized SubRip text (LF line endings, renumbered, trailing newline)."""
    text = decode(raw).replace("\r\n", "\n").replace("\r", "\n").lstrip("﻿")
    if "\x00" in text:
        raise ConvertError("binary file")
    ext = (file_name or "").lower().rsplit(".", 1)[-1] if file_name and "." in file_name else ""
    head = text.lstrip()[:2000]
    if head.startswith("WEBVTT") or ext == "vtt":
        return vtt_to_srt(text)
    if "[script info]" in head.lower() or "[events]" in text.lower() or ext in ("ass", "ssa"):
        return ass_to_srt(text)
    if _SRT_TIME.search(text):
        return _normalize_srt(text)
    raise ConvertError(f"unsupported subtitle format{f' (.{ext})' if ext else ''}")
