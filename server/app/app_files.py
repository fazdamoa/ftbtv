"""Fetches the ready-made Android and Windows apps, so that /get can offer them and installed apps can update.

Runs when the server starts, and again every hour until it has worked once: new apps arrive together with a new server.
The release is untrusted input. Only expected names, only from the release GitHub marks as the latest one of APPS_REPO,
only if the checksum in its SHA256SUMS matches, and a file appears complete or not at all. The apps check for themselves
who made an update before they install it."""

import asyncio
import hashlib
import logging
import os
import re
from pathlib import Path

import httpx

from app.config import get_settings
from app.playback.service import APK_RE, WINDOWS_RE

log = logging.getLogger("ftbtv.apps")

API = "https://api.github.com"
FILE_RE = re.compile(r"ftbtv-(windows-)?[0-9]{1,9}-[0-9A-Za-z][0-9A-Za-z.]{0,31}\.(apk|exe|exe\.sig|txt)")
MAX_JSON = 5_000_000
MAX_SUMS = 100_000
MAX_FILE = 500_000_000
RETRY_SECONDS = 3600
PART = ".download.part"


class Unusable(Exception):
    """The release can't be used; the message says why."""


async def _https_only(request: httpx.Request) -> None:
    if request.url.scheme != "https":  # also after redirects
        raise Unusable("a download address isn't https")


async def _get(http: httpx.AsyncClient, url: str, limit: int) -> bytes:
    out = bytearray()
    async with http.stream("GET", url) as r:
        r.raise_for_status()
        async for chunk in r.aiter_bytes():
            out += chunk
            if len(out) > limit:
                raise Unusable(f"{url.rsplit('/', 1)[-1]} is too large")
    return bytes(out)


async def _save(http: httpx.AsyncClient, url: str, target: Path, sha256: str) -> None:
    part = target.with_name(PART)
    digest, size = hashlib.sha256(), 0
    try:
        with part.open("wb") as f:
            async with http.stream("GET", url) as r:
                r.raise_for_status()
                async for chunk in r.aiter_bytes(1 << 20):
                    size += len(chunk)
                    if size > MAX_FILE:
                        raise Unusable(f"{target.name} is too large")
                    digest.update(chunk)
                    await asyncio.to_thread(f.write, chunk)
        if digest.hexdigest() != sha256:
            raise Unusable(f"{target.name} doesn't match its checksum")
        os.replace(part, target)
    finally:
        part.unlink(missing_ok=True)


def _sha256(path: Path) -> str:
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def _checksums(text: str) -> dict[str, str]:
    out = {}
    for line in text.splitlines():
        if m := re.fullmatch(r"([0-9a-fA-F]{64}) [ *](\S+)", line.strip()):
            out[m[2]] = m[1].lower()
    return out


def _remove_older(folder: Path) -> None:
    """Only the newest build of each app is ever offered; the ones before it just take up space."""
    for pattern in (APK_RE, WINDOWS_RE):
        found = [(int(m["code"]), f) for f in folder.iterdir() if (m := pattern.match(f.name))]
        newest = max((code for code, _ in found), default=0)
        for code, f in found:
            if code < newest:
                for old in (f, f.with_suffix(".txt"), f.with_name(f.name + ".sig")):
                    old.unlink(missing_ok=True)


async def fetch_latest(repo: str, folder: Path, http: httpx.AsyncClient) -> int:
    """Downloads what's missing from the latest release of `repo` (owner/name). Returns how many files are new."""
    release = httpx.Response(200, content=await _get(http, f"{API}/repos/{repo}/releases/latest", MAX_JSON)).json()
    base = f"https://github.com/{repo}/releases/download/".lower()
    assets = release.get("assets") if isinstance(release, dict) else None
    urls = {}
    for a in assets if isinstance(assets, list) else []:
        url = a.get("browser_download_url") if isinstance(a, dict) else None
        if isinstance(url, str) and url.lower().startswith(base):
            urls[url.rsplit("/", 1)[-1]] = url
    if "SHA256SUMS" not in urls:
        raise Unusable("the latest release has no SHA256SUMS file, so its apps can't be checked")
    sums = _checksums((await _get(http, urls["SHA256SUMS"], MAX_SUMS)).decode("utf-8", "replace"))
    names = [n for n in urls if FILE_RE.fullmatch(n) and n in sums]
    if not names:
        raise Unusable("the latest release has no app files")
    new = 0
    # Notes and signatures first: an app is offered as soon as it's there.
    for name in sorted(names, key=lambda n: n.endswith((".apk", ".exe"))):
        target = folder / name
        if target.is_file() and await asyncio.to_thread(_sha256, target) == sums[name]:
            continue
        log.info("Downloading %s", name)
        await _save(http, urls[name], target, sums[name])
        new += 1
    await asyncio.to_thread(_remove_older, folder)
    return new


def client() -> httpx.AsyncClient:
    return httpx.AsyncClient(
        follow_redirects=True,
        timeout=httpx.Timeout(60, connect=15),
        headers={"User-Agent": "ftbtv-server"},
        event_hooks={"request": [_https_only]},
    )


async def _run() -> None:
    s = get_settings()
    while True:
        try:
            async with client() as http:
                new = await fetch_latest(s.apps_repo, s.apk_dir, http)
            log.info("Apps from github.com/%s are ready on /get (%d new files)", s.apps_repo, new)
            return
        except asyncio.CancelledError:
            raise
        except Exception as e:  # noqa: BLE001  never a reason for the server to stop
            why = f"HTTP {e.response.status_code}" if isinstance(e, httpx.HTTPStatusError) else str(e) or repr(e)
            log.warning("No apps from github.com/%s: %s. Next try in an hour.", s.apps_repo, why)
        await asyncio.sleep(RETRY_SECONDS)


def start() -> asyncio.Task | None:
    s = get_settings()
    return asyncio.create_task(_run()) if s.ftbtv_loops and s.apps_download and s.apps_repo else None
