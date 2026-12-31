"""Downloading the ready-made apps: only expected, checked files from the latest release of the right repository."""

import hashlib

import httpx
import pytest

from app import app_files

REPO = "example/ftbtv"
BASE = f"https://github.com/{REPO}/releases/download/apps-1"
APK, EXE = "ftbtv-2-1.1.0.apk", "ftbtv-windows-2-1.1.0.exe"
FILES = {APK: b"apk", "ftbtv-2-1.1.0.txt": b"notes", EXE: b"exe", EXE + ".sig": b"sig"}


def sums(files: dict[str, bytes]) -> bytes:
    return "".join(f"{hashlib.sha256(v).hexdigest()}  {k}\n" for k, v in files.items()).encode()


def release(served: dict[str, bytes], base: str = BASE, asked: list | None = None, cdn: str = "https://cdn.example"):
    """An HTTP client that sees a release with these files; GitHub redirects downloads to another host."""

    async def answer(r: httpx.Request) -> httpx.Response:
        if asked is not None:
            asked.append(r.url.path)
        if r.url.host == "api.github.com":
            assert r.url.path == f"/repos/{REPO}/releases/latest"
            return httpx.Response(200, json={"assets": [{"browser_download_url": f"{base}/{n}"} for n in served]})
        if r.url.host == "github.com":
            return httpx.Response(302, headers={"location": f"{cdn}/{r.url.path.rsplit('/', 1)[-1]}"})
        return httpx.Response(200, content=served[r.url.path[1:]])

    http = app_files.client()
    http._transport = httpx.MockTransport(answer)
    http._mounts = {}
    return http


@pytest.fixture
def folder(tmp_path):
    f = tmp_path / "downloads"
    f.mkdir()
    return f


def names(folder) -> set[str]:
    return {f.name for f in folder.iterdir()}


async def test_downloads_once_and_removes_older_builds(folder):
    for old in ("ftbtv-1-1.0.0.apk", "ftbtv-1-1.0.0.txt", "ftbtv-windows-1-1.0.0.exe", "ftbtv-windows-1-1.0.0.exe.sig"):
        (folder / old).write_bytes(b"old")
    (folder / "mine.txt").write_bytes(b"kept")
    asked = []
    http = release(FILES | {"SHA256SUMS": sums(FILES)}, asked=asked)
    assert await app_files.fetch_latest(REPO, folder, http) == 4
    assert names(folder) == {*FILES, "mine.txt"}
    assert all((folder / n).read_bytes() == v for n, v in FILES.items())
    order = [p.rsplit("/", 1)[-1] for p in asked if p.startswith("/example")]
    assert order.index(EXE) > order.index(EXE + ".sig") and order.index(APK) > order.index("ftbtv-2-1.1.0.txt")
    assert await app_files.fetch_latest(REPO, folder, http) == 0


async def test_wrong_checksum_leaves_nothing_behind(folder):
    http = release({APK: b"tampered", "SHA256SUMS": sums({APK: b"apk"})})
    with pytest.raises(app_files.Unusable, match="checksum"):
        await app_files.fetch_latest(REPO, folder, http)
    assert names(folder) == set()


async def test_unexpected_files_are_ignored(folder):
    odd = {"evil.sh": b"x", "ftbtv-3-..%2F..%2Fx.apk": b"x", "ftbtv-1-a.exe.sh": b"x"}
    unlisted = {"ftbtv-9-9.0.0.apk": b"x"}
    http = release(FILES | odd | unlisted | {"SHA256SUMS": sums(FILES | odd)})
    await app_files.fetch_latest(REPO, folder, http)
    assert names(folder) == set(FILES)


async def test_refuses_other_places_and_plain_http(folder):
    served = {APK: b"apk", "SHA256SUMS": sums({APK: b"apk"})}
    for base in ("https://github.com/other/repo/releases/download/apps-1", "https://evil.example/x"):
        with pytest.raises(app_files.Unusable, match="SHA256SUMS"):
            await app_files.fetch_latest(REPO, folder, release(served, base=base))
    with pytest.raises(app_files.Unusable, match="https"):
        await app_files.fetch_latest(REPO, folder, release(served, cdn="http://cdn.example"))
    assert names(folder) == set()


async def test_size_limits(folder, monkeypatch):
    monkeypatch.setattr(app_files, "MAX_FILE", 2)
    http = release({APK: b"apk", "SHA256SUMS": sums({APK: b"apk"})})
    with pytest.raises(app_files.Unusable, match="too large"):
        await app_files.fetch_latest(REPO, folder, http)
    monkeypatch.setattr(app_files, "MAX_SUMS", 2)
    with pytest.raises(app_files.Unusable, match="too large"):
        await app_files.fetch_latest(REPO, folder, http)
    assert names(folder) == set()


async def test_only_starts_on_a_real_server(set_env):
    assert app_files.start() is None  # FTBTV_LOOPS is off
    set_env(FTBTV_LOOPS="1", APPS_DOWNLOAD="false")
    assert app_files.start() is None
    set_env(APPS_DOWNLOAD="true", APPS_REPO="")
    assert app_files.start() is None
