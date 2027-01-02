"""GET /get (the web app is at /, app/webapp.py): what ftbtv is and one tile per device; GET /get/<device>: only
that device's install steps (Android phone, Google TV, Fire TV, Windows, iPad & iPhone, LG TV, signing in a TV).

Public, static apart from the current versions (newest APK / Windows installer in APK_DIR) and which tile is marked
"This device" (from the User-Agent). The downloads themselves are /install and /install/windows (302 to the newest
build). The apps aren't built for a particular server: they ask for its address on first run, so the steps show it.
Same hardening as /link: strict CSP (no scripts), no framing, no referrer.
"""

import html

from fastapi import APIRouter, Request
from fastapi.responses import HTMLResponse

from app.config import get_settings, is_loopback_url
from app.deps import ProblemError
from app.playback import service as pb

router = APIRouter()

_CSS = """
:root{color-scheme:dark;--bg:#0a0a0f;--fg:#ececf1;--muted:#a0a0ab;--card:#16161e;--line:#2a2a34;--accent:#ff7059;
--accent-fg:#240a05;--warn:#f5a524}
@media (prefers-color-scheme:light){:root{color-scheme:light;--bg:#f6f6f8;--fg:#16161a;--muted:#5d5d66;--card:#fff;
--line:#dcdce3;--accent:#bf4630;--accent-fg:#fff;--warn:#b54708}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.55 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;
overflow-x:hidden}
main{max-width:720px;margin:0 auto;padding:28px 16px 64px}
main.wide{max-width:1080px}
header{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:20px}
.brand{margin:0;line-height:0;display:flex;align-items:center;gap:12px;color:inherit;text-decoration:none}
.pill{color:var(--fg);text-decoration:none;border:1px solid var(--line);border-radius:999px;padding:6px 14px;
font-size:.95rem;white-space:nowrap}
h1{font-size:1.6rem;margin:0 0 4px;display:flex;align-items:center;gap:10px}
h1 svg{width:30px;height:30px;color:var(--accent);flex:none}
h2{font-size:1.2rem;margin:0 0 10px}
.sub{color:var(--muted);margin:0 0 20px}
.download{display:flex;flex-wrap:wrap;align-items:center;gap:12px 16px;background:var(--card);
border:1px solid var(--line);border-radius:14px;padding:16px;margin-bottom:16px}
.btn{display:inline-block;background:var(--accent);color:var(--accent-fg);font-weight:700;text-decoration:none;
padding:12px 20px;border-radius:10px}
.url{font-family:ui-monospace,Menlo,Consolas,monospace;font-size:1.02rem;background:var(--bg);
border:1px solid var(--line);border-radius:8px;padding:2px 8px;overflow-wrap:anywhere}
a{color:var(--accent)}
section{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:20px;margin-bottom:16px}
ol{margin:0;padding-left:1.3em}li{margin:6px 0}
.note{color:var(--muted);font-size:.93rem;margin:12px 0 0}
.warn{color:var(--warn)}
b{font-weight:650}
.address{border-color:var(--accent)}
.address p{margin:0}.address p.url{display:inline-block;font-size:1.35rem;font-weight:650;margin:10px 0 0;
padding:6px 14px;user-select:all}
.back{display:inline-block;margin:0 0 14px;text-decoration:none}
.hero{display:grid;gap:28px;align-items:center;margin:0 0 28px}
@media (min-width:860px){.hero{grid-template-columns:1fr 1.15fr}}
.tag{font-size:clamp(1.9rem,5vw,2.8rem);line-height:1.1;font-weight:800;margin:6px 0 12px;letter-spacing:-.02em}
.tag em{font-style:normal;color:var(--accent)}
.lede{color:var(--muted);font-size:1.08rem;margin:0}
.devices{position:relative;padding:0 0 9% 0}
.tv{border:10px solid #111;border-bottom-width:14px;border-radius:12px;background:#000;
box-shadow:0 30px 60px -20px #000c;overflow:hidden;aspect-ratio:16/9}
.tv img,.phone img,.slide img{display:block;width:100%;height:auto}
.phone{position:absolute;right:0;bottom:0;width:27%;border:6px solid #111;border-radius:22px;overflow:hidden;
background:#000;box-shadow:0 24px 50px -12px #000d;aspect-ratio:9/19.5}
.phone img{height:100%;object-fit:cover;object-position:top}
@media (min-width:860px){.phone{right:-2%}}
.tiles{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(100%,150px),1fr));gap:12px;margin:0 0 32px}
.tile{position:relative;display:grid;gap:6px;align-content:start;background:var(--card);
border:1px solid var(--line);border-radius:14px;
padding:16px;color:var(--fg);text-decoration:none}
.tile:hover,.tile:focus-visible{border-color:var(--accent)}
.tile svg{width:30px;height:30px;color:var(--accent)}
.tile b{font-size:1.02rem}.tile span{color:var(--muted);font-size:.9rem;line-height:1.35}
.tile.you{border-color:var(--accent);box-shadow:0 0 0 1px var(--accent) inset}
.tile .chip{position:absolute;top:12px;right:12px;color:var(--accent-fg);font-size:.68rem;line-height:1.5}
.chip{justify-self:start;font-size:.72rem;font-weight:700;letter-spacing:.05em;text-transform:uppercase;
background:var(--accent);color:var(--accent-fg);border-radius:999px;padding:2px 8px}
.features{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,300px),1fr));gap:12px;margin:0 0 28px}
.feature{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:14px}
.feature h3{margin:0 0 4px;font-size:1rem}
.feature p{margin:0;color:var(--muted);font-size:.93rem}
.strip{display:flex;gap:14px;overflow-x:auto;scroll-snap-type:x mandatory;padding:4px 2px 14px;margin:0 0 16px;
scrollbar-width:thin}
.slide{flex:0 0 auto;scroll-snap-align:start;margin:0}
.slide.wide{width:min(86%,560px)}.slide.tall{width:min(46%,220px)}
.slide img{border-radius:12px;border:1px solid var(--line);background:#000}
.slide figcaption{color:var(--muted);font-size:.9rem;margin-top:8px}
p.source{color:var(--muted);font-size:.9rem}p.source a{color:inherit}
footer{display:flex;flex-wrap:wrap;gap:8px 18px;border-top:1px solid var(--line);padding-top:16px;color:var(--muted);
font-size:.95rem}
code{font-family:ui-monospace,Menlo,Consolas,monospace;background:var(--bg);border:1px solid var(--line);
border-radius:6px;padding:1px 6px}
"""

# Line icons (currentColor), shared by tiles and page headings.
_ICONS = {
    "phone": '<rect x="6.5" y="2.5" width="11" height="19" rx="2.5"/><path d="M10.5 18.5h3"/>',
    "tablet": '<rect x="3.5" y="3" width="17" height="18" rx="2.5"/><path d="M11 18h2"/>',
    "tv": '<rect x="2.5" y="4" width="19" height="12.5" rx="2"/><path d="M8 20h8M12 16.5V20"/>',
    "stick": '<rect x="4" y="9" width="13" height="6" rx="1.5"/><path d="M17 12h4"/>',
    "pc": '<rect x="4" y="5" width="16" height="10.5" rx="1.5"/><path d="M2 19h20"/>',
    "cast": '<path d="M3 17a4 4 0 0 1 4 4M3 13a8 8 0 0 1 8 8"/>'
    '<path d="M3 9V6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-4"/>',
    "key": '<circle cx="8" cy="15" r="4"/><path d="M11 12l9-9M16 7l3 3"/>',
}


def _icon(name: str) -> str:
    return (
        '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" '
        f'stroke-linejoin="round" aria-hidden="true">{_ICONS[name]}</svg>'
    )


def brand(emblem_px: int, wordmark_px: int) -> str:
    """Emblem + wordmark (server/app/static/brand, from design/logo)."""
    return (
        f'<img src="/static/brand/emblem.png" alt="" width={emblem_px} height={emblem_px}>'
        '<picture><source srcset="/static/brand/wordmark-on-light.svg" media="(prefers-color-scheme: light)">'
        f'<img src="/static/brand/wordmark.svg" alt="ftbtv" height={wordmark_px} '
        f"width={round(wordmark_px * 237.9 / 75.0)}></picture>"
    )


FAVICON = (
    '<link rel=icon type="image/png" href="/static/brand/favicon.png">'
    '<link rel=apple-touch-icon href="/static/brand/apple-touch-icon.png">'
)

# ── device pages ────────────────────────────────────────────────────────────
# slug -> (tile title, tile line, icon, page title)
DEVICES = {
    "android": ("Android phone", "Download the app", "phone", "Android phone or tablet"),
    "googletv": ("Google TV", "Install with Downloader", "tv", "Google TV / Android TV"),
    "firetv": ("Fire TV Stick", "Install with Downloader", "stick", "Amazon Fire TV Stick"),
    "windows": ("Windows PC", "Download the installer", "pc", "Windows PC"),
    "ipad": ("iPad &amp; iPhone", "Add to Home Screen", "tablet", "iPad &amp; iPhone"),
    "lg": ("LG TV", "Use a stick or cast", "cast", "LG TV"),
}

# On the page of every app that asks which server to use.
_ADDRESS = """
<section class=address><p>When ftbtv opens for the first time, it asks for your <b>server address</b>. Type:</p>
<p class=url>{host}</p></section>
"""

# Instead of the box above and of the steps that need the address, when that address is localhost.
_LOOPBACK = """
<section class=address><p><b>Only the computer that runs this server can use it right now.</b> Its address is
  <span class=url>{host}</span>, which phones, TVs and other computers can't open.</p>
<p style=margin-top:10px>To use ftbtv on them, {owner} gives the server an address they can reach:
  <code>PUBLIC_BASE_URL</code> in <code>.env</code>.</p></section>
"""

_SIGNIN_LINK = (
    "<li>Open ftbtv, enter the server address <span class=url>{host}</span>, then sign in: see "
    "<a href='/get/tv-signin'>Signing in a TV</a>.</li>"
)

_UPDATES_APP = "<p class=note>The app tells you when there's a new version (<b>Settings → Check for updates</b>).</p>"
_UPDATES_TV = (
    "<p class=note>The app tells you when there's a new version (<b>Settings → Check for updates</b>). You can also "
    "repeat the Downloader steps: it installs over the old version and keeps you signed in.</p>"
)

_ANDROID = """
<div class=download><a class=btn href="/install">Download the app{version}</a>
  <div>or type this on the phone: <span class=url>{host}/install</span></div></div>
<section><ol>
  <li>On the phone, open <span class=url>{host}/install</span> in Chrome, or tap the button above.</li>
  <li>Chrome may warn that the file could be harmful: tap <b>Download anyway</b>.</li>
  <li>Tap <b>Open</b> when it finishes. The first time, Android asks to allow installs from Chrome: tap
    <b>Settings</b>, turn on <b>Allow from this source</b>, then go back.</li>
  <li>Tap <b>Install</b>. If Play Protect says the app is from an unknown developer, tap <b>More details</b> →
    <b>Install anyway</b>.</li>
  <li>Open ftbtv, type the server address <span class=url>{host}</span>, then sign in. New here? Tap
    <b>Register</b>, enter your invite code, pick a username and password, then <b>Create account</b>.</li>
</ol>
<p class=note><b>Samsung:</b> if the install is blocked or step 3 never appears, turn off Auto Blocker while you
  install: <b>Settings → Security and privacy → Auto Blocker → off</b>. You can turn it back on afterwards.</p>
{updates}</section>
<div class=strip>
  <figure class="slide tall"><img loading=lazy src="/static/demo/phone-movie.webp" width=540 height=1171
    alt="Movie page on a phone"><figcaption>Play, or pick a version yourself.</figcaption></figure>
  <figure class="slide tall"><img loading=lazy src="/static/demo/phone-download.webp" width=540 height=1171
    alt="Download options"><figcaption>Download in the quality you choose.</figcaption></figure>
  <figure class="slide tall"><img loading=lazy src="/static/demo/phone-downloads.webp" width=540 height=1171
    alt="Downloads"><figcaption>Your downloads, ready offline.</figcaption></figure>
  <figure class="slide tall"><img loading=lazy src="/static/demo/phone-cast.webp" width=540 height=1171
    alt="Casting to a TV"><figcaption>Cast to the TV and control it from here.</figcaption></figure>
</div>
"""

_TV_STRIP = """
<div class=strip>
  <figure class="slide wide"><img loading=lazy src="/static/demo/tv-movie.webp" width=1280 height=720
    alt="Movie page"><figcaption>Every title: age rating, cast, versions, resume.</figcaption></figure>
  <figure class="slide wide"><img loading=lazy src="/static/demo/tv-episodes.webp" width=1280 height=720
    alt="Show page with episodes"><figcaption>Seasons and episodes, with what's up next.</figcaption></figure>
  <figure class="slide wide"><img loading=lazy src="/static/demo/tv-player.webp" width=1280 height=720
    alt="Player"><figcaption>The player: audio, subtitles, versions, next episode.</figcaption></figure>
</div>
"""

_GOOGLETV = (
    """
<p class=sub>Google TV Streamer, Chromecast with Google TV, Nvidia Shield, and Sony, TCL, Hisense or Philips TVs
  running Google TV.</p>
<section><ol>
  <li>On the TV, open the <b>Google Play Store</b>, search for <b>Downloader</b> (by AFTVnews) and install it.</li>
  <li>Allow it to install apps: <b>Settings → Apps → Security &amp; restrictions → Unknown sources →
    Downloader: on</b>.<br><span class=note>Don't see it? Turn on developer mode first: <b>Settings → System →
    About</b>, then press OK on <b>Android TV OS build</b> 7 times.</span></li>
  <li>Open Downloader, select the address box and type <span class=url>{host}/install</span>, then <b>Go</b>.</li>
  <li>When it has downloaded, choose <b>Install</b>, then <b>Open</b>. You can delete the downloaded file
    afterwards when Downloader asks.</li>
  {signin}
</ol>{updates}</section>
"""
    + _TV_STRIP
)

_FIRETV = (
    """
<section><ol>
  <li>From the Fire TV home screen, search for <b>Downloader</b> and install it (it's free).</li>
  <li>Turn on developer options: <b>Settings → My Fire TV → About</b>, then press OK on your device name
    (e.g. <i>Fire TV Stick 4K</i>) 7 times until it says you're a developer.</li>
  <li>Go back to <b>Settings → My Fire TV → Developer options → Install unknown apps</b> and turn
    <b>Downloader</b> on.</li>
  <li>Open Downloader, type <span class=url>{host}/install</span> and press <b>Go</b>.</li>
  <li>Choose <b>Install</b>, then <b>Open</b>. Find it later under <b>Your Apps &amp; Channels</b>.</li>
  {signin}
</ol>{updates}</section>
"""
    + _TV_STRIP
)

_WINDOWS = """
<div class=download><a class=btn href="/install/windows">Download for Windows · v{name}</a>
  <div class=note style=margin:0>{size}</div></div>
<section><ol>
  <li>Run the downloaded <b>ftbtv-windows-….exe</b>. It installs just for you, so it doesn't need an
    administrator password.</li>
  <li>If Windows says <b>Windows protected your PC</b>, click <b>More info</b> → <b>Run anyway</b>. (The
    installer isn't code-signed, so SmartScreen doesn't recognise it.)</li>
  <li>Open ftbtv, type the server address <span class=url>{host}</span>, then sign in with your ftbtv
    username and password. New here? Choose <b>I have an invite</b> and enter your invite code.</li>
</ol>
<p class=note>It updates itself: <b>Settings → Update</b>.</p></section>
"""

# Instead of the steps, when the downloads folder has no build for this platform.
_MISSING = """
<section><p style=margin:0><b>This server doesn't have the {what} yet.</b> It downloads the apps when it
  starts, so try again in a few minutes. If that doesn't help, ask {owner}.</p>{releases}</section>
"""
_RELEASES = """
<p style="margin:12px 0 0">Or download it yourself from the
  <a href="{url}" rel="noopener noreferrer">releases page</a>: the newest file called <b>{file}</b>.</p>
"""
_APP_FILES = {
    "android": ("Android app", "ftbtv-…apk"),
    "windows": ("Windows app", "ftbtv-windows-…exe"),
}

_IPAD = """
<section><ol>
  <li>Open <span class=url>{host}</span> in <b>Safari</b>.</li>
  <li>Tap the <b>Share</b> button, then <b>Add to Home Screen</b>, then <b>Add</b>.</li>
  <li>Open <b>ftbtv</b> from the Home Screen and sign in. New here? Tap <b>Have an invite code? Create
    an account</b> and enter the code.</li>
</ol>
<p class=note>It opens full screen like an app and keeps itself up to date, with nothing to download. On a Mac,
  use it in Safari or Chrome.</p></section>
"""

_LG = """
<section><p style=margin-top:0>LG TVs run webOS, which can't install Android apps, so ftbtv can't be installed on the
  TV itself. Either:</p>
<ol>
  <li><b>Plug in a streaming stick</b> (easiest): a <b>Fire TV Stick</b> or a <b>Google TV Streamer</b> /
    Chromecast with Google TV in a spare HDMI port, then follow the steps for
    <a href="/get/firetv">Fire TV</a> or <a href="/get/googletv">Google TV</a>.</li>
  <li><b>Cast from your phone</b> if the TV has a Chromecast plugged in: play something in the phone app and
    tap the Cast icon. (Most LG TVs don't have Chromecast built in.)</li>
</ol></section>
"""

_TV_SIGNIN = """
<section><ol>
  <li>Open ftbtv on the TV. The first time, it asks for the server address: enter
    <span class=url>{host}</span>. Then it shows a short code and a QR code.</li>
  <li>On a phone that's signed in to ftbtv: <b>Settings → Sign in a TV</b> and enter the code, or just scan the
    QR code with the phone's camera.</li>
  <li>The TV signs in by itself a few seconds later.</li>
</ol>
<p class=note>No phone with ftbtv? Go to <span class=url>{host}/link</span> on any phone or computer, sign in
  there and enter the code. New to ftbtv? First <a href="/join">create your account</a> with
  your invite code.</p></section>
"""

# With an MDBList key the server has these scores for most titles; without one only TMDB's own.
_RATINGS_MDBLIST = "Rotten Tomatoes, IMDb and Metacritic scores, plus reviews from TMDB."
_RATINGS_TMDB = "Scores and reviews from TMDB."

# ── /get ────────────────────────────────────────────────────────────────────
_HOME = """
<div class=hero>
  <div>
    <p class=tag>Everything you watch, <em>on every screen.</em></p>
    <p class=lede>Browse any film or show on TMDB, press play, and ftbtv picks the best version it can find for your
      screen. You need an account: ask {owner} for an invite, then
      <a href="/join">create your account</a> and pick your device below.</p>
  </div>
  <div class=devices>
    <div class=tv><img src="/static/demo/tv-home.webp" width=1280 height=720
      alt="ftbtv on a TV: the home screen"></div>
    <div class=phone><img src="/static/demo/phone-home.webp" width=540 height=1171 alt="ftbtv on a phone"></div>
  </div>
</div>
<h2>Get ftbtv</h2>
<nav class=tiles aria-label="Devices">{tiles}</nav>
{address}
<div class=features>
  <div class=feature><h3>No waiting for downloads</h3>
    <p>Plays versions TorBox already has, straight from TorBox to your screen.</p></div>
  <div class=feature><h3>Best version for each screen</h3>
    <p>4K, Dolby Vision and surround sound where your TV and the version have them, lighter files on phones.</p></div>
  <div class=feature><h3>Ratings &amp; reviews</h3>
    <p>{ratings}</p></div>
  <div class=feature><h3>Download for the plane</h3>
    <p>Save films and episodes to your phone and watch offline.</p></div>
  <div class=feature><h3>Cast &amp; continue</h3>
    <p>Throw it to the Chromecast, pick up where you left off on any device, up next for episodes.</p></div>
  <div class=feature><h3>Anything on TMDB</h3>
    <p>Search every film and show. If TorBox doesn't have it ready, request it and the server looks for a version
      to download.</p></div>
</div>
<footer><a href="/join">Create an account with an invite code</a><a href="/get/tv-signin">Signing in a TV</a>
<a href="/">Already have an account? Open the web app</a>
<span>This product uses the TMDB API but is not endorsed or certified by TMDB.</span></footer>
"""


def detect_device(user_agent: str) -> str | None:
    """Best guess at which /get page fits the visitor. iPadOS Safari reports itself as a Mac, so Macs map to the
    iPad & iPhone page too (both use the web app)."""
    ua = (user_agent or "").lower()
    if "aft" in ua and ("silk" in ua or "amazon" in ua or "fire tv" in ua):
        return "firetv"
    if "android tv" in ua or "googletv" in ua or "google tv" in ua or "bravia" in ua or "shield android" in ua:
        return "googletv"
    if "web0s" in ua or "webos" in ua or "netcast" in ua:
        return "lg"
    if "android" in ua:
        return "android"
    if "iphone" in ua or "ipad" in ua or "macintosh" in ua:
        return "ipad"
    if "windows" in ua:
        return "windows"
    return None


def _size(n: int) -> str:
    return f"{n / 1e9:.1f} GB" if n >= 1e9 else f"{max(1, round(n / 1e6))} MB"


def _headers(r: HTMLResponse) -> HTMLResponse:
    r.headers["Cache-Control"] = "no-cache"
    r.headers["Vary"] = "User-Agent"
    r.headers["Content-Security-Policy"] = (
        "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; frame-ancestors 'none'; base-uri 'none'; "
        "form-action 'none'"
    )
    r.headers["X-Frame-Options"] = "DENY"
    r.headers["Referrer-Policy"] = "no-referrer"
    r.headers["X-Content-Type-Options"] = "nosniff"
    return r


def display_address() -> str:
    """The address people type into the apps. They assume https, so only an http:// server shows its scheme."""
    return get_settings().public_base_url.strip().rstrip("/").removeprefix("https://")


def _host() -> str:
    return html.escape(display_address())


def _address() -> str:
    """The box that says which server address to type, or why there's nothing useful to type."""
    box = _LOOPBACK if is_loopback_url(get_settings().public_base_url) else _ADDRESS
    return box.replace("{host}", _host()).replace("{owner}", html.escape(get_settings().owner_name))


def _missing(platform: str) -> str:
    s = get_settings()
    what, file = _APP_FILES[platform]
    releases = ""
    if s.releases_url.startswith("https://"):
        releases = _RELEASES.replace("{url}", html.escape(s.releases_url, quote=True)).replace("{file}", file)
    page = _MISSING.replace("{what}", what).replace("{releases}", releases)
    return page.replace("{owner}", html.escape(s.owner_name))


def _page(title: str, body: str, wide: bool = False) -> HTMLResponse:
    page = (
        "<!doctype html><html lang=en><head><meta charset=utf-8>"
        "<meta name=viewport content='width=device-width,initial-scale=1'>"
        f"<meta name=robots content=noindex><title>{title}</title>{FAVICON}"
        f"<style>{_CSS}</style></head><body><main{' class=wide' if wide else ''}>"
        f"<header><a class=brand href='/get'>{brand(48, 30)}</a>"
        "<a class=pill href='/'>Open the web app →</a></header>"
        f"{body}{_source_link()}</main></body></html>"
    )
    return _headers(HTMLResponse(page))


def _source_link() -> str:
    """The apps on offer are GPL-3.0: people who get them here can get the source code too."""
    url = get_settings().releases_url
    if not url.startswith("https://"):
        return ""
    repo = html.escape(url.removesuffix("/").removesuffix("/releases"), quote=True)
    return f'<p class=source>Free software, GPL-3.0. <a href="{repo}" rel="noopener noreferrer">Source code</a></p>'


@router.api_route("/get", methods=["GET", "HEAD"], response_class=HTMLResponse, include_in_schema=False)
async def get_page(request: Request) -> HTMLResponse:
    apk, win = await pb.latest_release("android", 0), await pb.latest_release("windows", 0)
    lines = {"windows": f"Installer, {_size(win.size)}" if win else "Not on this server yet"}
    if apk is None:
        lines |= dict.fromkeys(("android", "googletv", "firetv"), "Not on this server yet")
    here = detect_device(request.headers.get("user-agent", ""))
    tiles = []
    for slug, (name, line, icon, _title) in DEVICES.items():
        you = slug == here
        tiles.append(
            f"<a id={slug} class='tile{' you' if you else ''}' href='/get/{slug}'>"
            + ("<span class=chip>This device</span>" if you else "")
            + f"{_icon(icon)}<b>{name}</b><span>{lines.get(slug, line)}</span></a>"
        )
    s = get_settings()
    body = (
        _HOME.replace("{tiles}", "".join(tiles))
        .replace("{address}", _address())
        .replace("{ratings}", _RATINGS_MDBLIST if s.mdblist_api_key else _RATINGS_TMDB)
        .replace("{owner}", html.escape(s.owner_name))
    )
    return _page("ftbtv", body, wide=True)


def missing_app_page(platform: str) -> HTMLResponse:
    """For /install links without a build: 404, but readable (people type them into a TV)."""
    title = _APP_FILES[platform][0]
    r = _page(f"{title} · ftbtv", f"<h1>{title}</h1>{_missing(platform)}<p><a href='/get'>All devices</a></p>")
    r.status_code = 404
    return r


def wants_page(request: Request) -> bool:
    """A person opening an address in a browser, rather than an app or a script: those get JSON errors."""
    return (
        request.method in ("GET", "HEAD")
        and "text/html" in request.headers.get("accept", "")
        and not request.url.path.startswith(("/v1/", "/s/", "/sub/", "/assets/", "/static/"))
    )


def message_page(title: str, text: str, status: int, links: str = "") -> HTMLResponse:
    """A short page for people whose browser asked for something that can't be served. `links` is HTML."""
    r = _page(
        f"{html.escape(title)} · ftbtv",
        f"<h1>{html.escape(title)}</h1><section><p style=margin:0>{html.escape(text)}{links}</p></section>",
    )
    r.status_code = status
    r.headers["Vary"] = "Accept"
    return r


def not_found_page() -> HTMLResponse:
    links = " Go to the <a href='/'>web app</a>, or see how to <a href='/get'>get the apps</a>."
    return message_page("Page not found", "There's nothing at this address.", 404, links)


@router.api_route("/get/{device}", methods=["GET", "HEAD"], response_class=HTMLResponse, include_in_schema=False)
async def device_page(device: str) -> HTMLResponse:
    # Only the Windows app can use a localhost address: on the server's own machine.
    unreachable = is_loopback_url(get_settings().public_base_url)
    if device == "tv-signin":
        title, icon, content = "Signing in a TV", "key", _TV_SIGNIN
    elif device in DEVICES:
        _name, _line, icon, title = DEVICES[device]
        if device in ("android", "googletv", "firetv"):
            apk = await pb.latest_release("android", 0)
            if apk is None:
                content = _missing("android") + _address()
            elif device == "android":
                steps = _ANDROID.replace("{version}", f" · v{html.escape(apk.name)}").replace("{updates}", _UPDATES_APP)
                content = _address() + steps
            else:
                steps = _GOOGLETV if device == "googletv" else _FIRETV
                content = _address() + steps.replace("{signin}", _SIGNIN_LINK).replace("{updates}", _UPDATES_TV)
        elif device == "windows":
            win = await pb.latest_release("windows", 0)
            if win is None:
                content = _missing("windows") + _address()
            else:
                steps = _WINDOWS.replace("{name}", html.escape(win.name)).replace("{size}", _size(win.size))
                content = _address() + steps
        elif device == "ipad":
            content = _IPAD
        else:
            content = _LG
    else:
        raise ProblemError(404, "not_found", "No such page")
    if unreachable and device not in ("windows", "lg"):
        content = _address()
    content = content.replace("{host}", _host())
    return _page(
        f"{title} · ftbtv", f"<a class=back href='/get'>← All devices</a><h1>{_icon(icon)}{title}</h1>{content}"
    )
