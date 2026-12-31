"""Public install pages: /get with one tile per device, /get/<device> with that device's steps."""

import re

import pytest

from app import install_page

PAGES = ("android", "googletv", "firetv", "windows", "ipad", "lg", "tv-signin")


@pytest.fixture
def apks(tmp_path, monkeypatch):
    from app import config

    d = tmp_path / "apks"
    d.mkdir()
    (d / "ftbtv-7-0.3.2.apk").write_bytes(b"x")
    monkeypatch.setenv("APK_DIR", str(d))
    config.get_settings.cache_clear()
    yield d
    config.get_settings.cache_clear()


def _locked_down(r):
    assert r.status_code == 200 and r.headers["content-type"].startswith("text/html")
    assert "<script" not in r.text
    csp = r.headers["content-security-policy"]
    assert "default-src 'none'" in csp and "frame-ancestors 'none'" in csp and "img-src 'self'" in csp


async def test_get_lists_every_device(client, apks):
    for path in ("/get",):
        r = await client.get(path)  # no auth
        _locked_down(r)
        for slug in PAGES[:-1]:
            assert f"href='/get/{slug}'" in r.text
        for name in ("Android phone", "Google TV", "Fire TV Stick", "Windows PC", "iPad &amp; iPhone", "LG TV"):
            assert name in r.text
        assert 'href="/get/tv-signin"' in r.text and "/static/demo/tv-home.webp" in r.text
    assert (await client.head("/get")).status_code == 200


async def test_device_pages(client, apks):
    for slug in PAGES:
        r = await client.get(f"/get/{slug}")
        _locked_down(r)
        assert "All devices" in r.text
    android = (await client.get("/get/android")).text
    assert 'href="/install"' in android and "v0.3.2" in android and "test/install" in android
    assert "Auto Blocker" in android and "Register" in android
    for tv in ("googletv", "firetv"):
        body = (await client.get(f"/get/{tv}")).text
        assert "Downloader" in body and "test/install" in body and "/get/tv-signin" in body
    assert "Settings → Sign in a TV" in (await client.get("/get/tv-signin")).text
    assert "webOS" in (await client.get("/get/lg")).text
    assert (await client.get("/get/nope")).status_code == 404


async def test_ipad_page_uses_the_web_app(client):
    body = (await client.get("/get/ipad")).text
    assert "Add to Home Screen" in body and "Safari" in body and "server address" not in body
    assert "Open the web app" in (await client.get("/get")).text


async def test_server_address_is_shown_as_the_apps_expect_it(client, apks, set_env):
    (apks / "ftbtv-windows-2-1.0.1.exe").write_bytes(b"w")
    for url, shown in (
        ("https://media.example.com/", "media.example.com"),
        ("http://192.168.1.20:8000", "http://192.168.1.20:8000"),  # without a scheme the apps try https
    ):
        set_env(PUBLIC_BASE_URL=url)
        assert f"<p class=url>{shown}</p>" in (await client.get("/get")).text
        for slug in ("android", "googletv", "firetv", "windows"):
            body = (await client.get(f"/get/{slug}")).text
            assert f"<p class=url>{shown}</p>" in body and "server address" in body, slug
            assert body.count(shown) >= 2, slug
        assert shown in (await client.get("/get/tv-signin")).text


async def test_missing_builds_say_so(client, set_env):
    set_env(APPS_REPO="")
    home = (await client.get("/get")).text
    assert home.count("Not on this server yet") == 4
    for slug, what in (("android", "Android"), ("googletv", "Android"), ("firetv", "Android"), ("windows", "Windows")):
        body = (await client.get(f"/get/{slug}")).text
        assert f"This server doesn't have the {what} app yet." in body and "releases page" not in body
        assert 'href="/install' not in body and "server address" in body
    set_env(APPS_REPO="example/ftbtv", SERVER_OWNER="<i>Alex")
    r = await client.get("/get/firetv")
    _locked_down(r)
    assert 'href="https://github.com/example/ftbtv/releases"' in r.text and "ask &lt;i&gt;Alex" in r.text


async def test_home_page_wording(client, set_env):
    text = (await client.get("/get")).text
    assert "ask the person who runs this server for an invite" in text
    assert "This product uses the TMDB API but is not endorsed or certified by TMDB." in text
    set_env(SERVER_OWNER="Alex & <b>")
    assert "ask Alex &amp; &lt;b&gt; for an invite" in (await client.get("/get")).text


async def test_windows_page(client, apks):
    with (apks / "ftbtv-windows-2-1.0.1.exe").open("wb") as f:
        f.truncate(85_000_000)  # sparse
    (apks / "ftbtv-windows-1-1.0.0.exe").write_bytes(b"w")
    body = (await client.get("/get/windows")).text
    assert 'href="/install/windows"' in body and "Download for Windows · v1.0.1" in body and "85 MB" in body
    assert "More info" in body and "Run anyway" in body and "Windows protected your PC" in body
    assert "Settings → Update" in body and "username and password" in body
    assert "Installer, 85 MB" in (await client.get("/get")).text


@pytest.mark.parametrize(
    ("ua", "slug"),
    [
        ("Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36", "android"),
        ("Mozilla/5.0 (Linux; Android 9; AFTKA Build/PS7633) AppleWebKit/537.36 Silk/131 like Chrome", "firetv"),
        ("Mozilla/5.0 (Linux; Android 12; Chromecast Build/STTL) Chrome/120 Safari/537.36 GoogleTV", "googletv"),
        ("Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 Chrome/94 Safari/537.36", "lg"),
        ("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Version/18.2 Safari/605.1.15", "ipad"),
        ("Mozilla/5.0 (iPhone; CPU iPhone OS 18_2 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148", "ipad"),
        ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131 Safari/537.36", "windows"),
        ("curl/8.5", None),
    ],
)
def test_detect_device(ua, slug):
    assert install_page.detect_device(ua) == slug


async def test_this_device_tile(client, apks):
    ua = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/131"}
    r = await client.get("/get", headers=ua)
    assert "class='tile you' href='/get/windows'" in r.text and "This device" in r.text
    assert r.headers["vary"] == "User-Agent"
    assert "This device" not in (await client.get("/get", headers={"User-Agent": "curl/8"})).text


async def test_images_on_the_pages_exist(client, apks):
    for path in ("/get", "/get/android", "/get/googletv", "/get/tv-signin"):
        for src in set(re.findall(r'(?:src|srcset|href)="?(/static/[^" >]+)', (await client.get(path)).text)):
            assert (await client.get(src)).status_code == 200, src


async def test_demo_images_are_served(client):
    img = await client.get("/static/demo/tv-home.webp")
    assert img.status_code == 200 and img.headers["content-type"] == "image/webp"
    assert (await client.get("/static/../main.py")).status_code == 404


@pytest.mark.parametrize(
    "url", ["http://localhost:8000", "http://127.0.0.1:8000", "https://localhost", "http://[::1]:80"]
)
async def test_localhost_isnt_offered_to_other_devices(client, apks, set_env, url):
    set_env(PUBLIC_BASE_URL=url, SERVER_OWNER="Alex")
    for path in ("/get", "/get/android", "/get/googletv", "/get/firetv", "/get/ipad", "/get/tv-signin"):
        body = (await client.get(path)).text
        assert "Only the computer that runs this server can use it right now." in body, path
        assert "PUBLIC_BASE_URL" in body and "Type:" not in body and "/install</span>" not in body, path
    set_env(PUBLIC_BASE_URL="http://192.168.1.20")
    assert "Only the computer" not in (await client.get("/get")).text


async def test_claims_match_what_the_server_has(client, set_env):
    set_env(MDBLIST_API_KEY="")
    body = (await client.get("/get")).text
    assert "Rotten Tomatoes" not in body and "Scores and reviews from TMDB." in body
    set_env(MDBLIST_API_KEY="k")
    assert "Rotten Tomatoes, IMDb and Metacritic scores" in (await client.get("/get")).text
    for promise in ("buffering", "in seconds", "every title"):
        assert promise not in body


async def test_wording_matches_the_apps(client, apks):
    assert "Have an invite code? Create\n    an account" in (await client.get("/get/ipad")).text
    (apks / "ftbtv-windows-2-1.0.1.exe").write_bytes(b"w")
    assert "I have an invite" in (await client.get("/get/windows")).text


async def test_install_links_without_a_build_are_readable(client, set_env):
    set_env(APPS_REPO="example/ftbtv")
    for path, what in (("/install", "Android app"), ("/install/windows", "Windows app")):
        for accept in ("*/*", "text/html"):  # TV download apps don't say they want a page
            r = await client.get(path, headers={"accept": accept})
            assert r.status_code == 404 and r.headers["content-type"].startswith("text/html")
            assert f"This server doesn't have the {what} yet." in r.text and "releases page" in r.text


async def test_unknown_addresses(client):
    browser = {"accept": "text/html,application/xhtml+xml"}
    for path in ("/nope", "/get/nope", "/downloads/nope.apk", "/nope/deeper"):
        r = await client.get(path, headers=browser)
        assert r.status_code == 404 and "Page not found" in r.text, path
        assert "default-src 'none'" in r.headers["content-security-policy"] and "<script" not in r.text
    for path, headers in (("/nope", {}), ("/v1/nope", browser), ("/s/nope", browser), ("/assets/x/nope.js", browser)):
        r = await client.get(path, headers=headers)
        assert r.status_code in (401, 404) and "json" in r.headers["content-type"], path
    r = await client.get("/admin/?x=1", headers=browser)
    assert r.status_code == 307 and r.headers["location"] == "/admin?x=1"
