"""The ftbtv web app: a single-page app at / (and its routes, e.g. /title/m603, /watch/s1399:1:3), installable to the
iPad/iPhone Home Screen. Everything is client-side (static/web/*.js) against the normal /v1 API; this module only
serves the HTML shell, the manifest and the app's files.

Files are served at /assets/<version>/<name>, where version is a hash of all of them: some proxies give static files a
long browser cache (Cloudflare: 4 hours), and the versioned path means an update is picked up at once while relative
ES-module imports (`import "./api.js"`) keep working. Video is repacked in the browser (static/web/repack.js,
Mediabunny) straight from the TorBox CDN, so the CSP allows https: for connect.
"""

import hashlib
import html
import json
import mimetypes
from pathlib import Path

from fastapi import APIRouter
from fastapi.responses import HTMLResponse, Response

from app.config import get_settings
from app.deps import ProblemError

router = APIRouter()

WEB_DIR = Path(__file__).parent / "static" / "web"
_TYPES = {
    ".js": "text/javascript; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".txt": "text/plain",
    ".ttf": "font/ttf",
}


def _scan() -> tuple[str, dict[str, Path]]:
    files = {p.name: p for p in sorted(WEB_DIR.iterdir()) if p.is_file() and p.suffix in _TYPES}
    h = hashlib.sha256()
    for name, p in files.items():
        h.update(name.encode() + b"\0" + p.read_bytes())
    return h.hexdigest()[:12], files


VERSION, _FILES = _scan()

# Client-side routes that get the app shell (a reload or a shared link lands on the right page).
APP_PATHS = ("/", "/search", "/browse", "/mylist", "/settings", "/list", "/signin")
APP_PREFIXES = ("title", "person", "watch")

CSP = (
    "default-src 'none'; script-src 'self'; worker-src 'self' blob:; style-src 'self' 'unsafe-inline'; "
    "img-src 'self' https: data: blob:; media-src 'self' blob:; connect-src 'self' https:; font-src 'self'; "
    "manifest-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"
)


def shell_html() -> str:
    a = f"/assets/{VERSION}"
    owner = html.escape(get_settings().owner_name, quote=True)
    return (
        "<!doctype html><html lang=en><head><meta charset=utf-8>"
        "<meta name=viewport content='width=device-width,initial-scale=1,viewport-fit=cover'>"
        "<meta name=theme-color content='#0a0a0f'><meta name=color-scheme content=dark>"
        "<meta name=apple-mobile-web-app-capable content=yes><meta name=mobile-web-app-capable content=yes>"
        "<meta name=apple-mobile-web-app-status-bar-style content=black-translucent>"
        "<meta name=apple-mobile-web-app-title content=ftbtv><meta name=robots content=noindex>"
        f"<meta name=ftbtv-owner content='{owner}'>"  # who to ask for help (the CSP allows no inline script)
        "<link rel=manifest href='/manifest.webmanifest'>"
        "<link rel=icon type='image/png' href='/static/brand/favicon.png'>"
        "<link rel=apple-touch-icon href='/static/brand/apple-touch-icon.png'>"
        f"<link rel=stylesheet href='{a}/app.css'>"
        f"<link rel=modulepreload href='{a}/api.js'><link rel=modulepreload href='{a}/ui.js'>"
        f"<link rel=modulepreload href='{a}/pages.js'>"
        "<title>ftbtv</title></head><body><div id=app></div>"
        "<noscript><p style='padding:24px'>ftbtv needs JavaScript. To install the apps instead, go to "
        "<a href='/get'>/get</a>.</p></noscript>"
        f"<script type=module src='{a}/app.js'></script></body></html>"
    )


def _shell() -> HTMLResponse:
    r = HTMLResponse(shell_html())
    r.headers["Cache-Control"] = "no-cache"
    r.headers["Content-Security-Policy"] = CSP
    r.headers["X-Frame-Options"] = "DENY"
    r.headers["Referrer-Policy"] = "no-referrer"
    return r


for _p in APP_PATHS:
    router.add_api_route(_p, _shell, methods=["GET", "HEAD"], response_class=HTMLResponse, include_in_schema=False)


for _p in APP_PREFIXES:
    router.add_api_route(
        f"/{_p}/{{item_id}}", _shell, methods=["GET", "HEAD"], response_class=HTMLResponse, include_in_schema=False
    )


@router.get("/assets/{version}/{name}", include_in_schema=False)
async def asset(version: str, name: str):
    p = _FILES.get(name)
    if p is None:
        raise ProblemError(404, "not_found", "Not found")
    r = Response(p.read_bytes(), media_type=_TYPES.get(p.suffix) or mimetypes.guess_type(name)[0])
    # Only the current version is immutable; an old one (a tab open across an update) gets today's file, briefly.
    r.headers["Cache-Control"] = "public, max-age=31536000, immutable" if version == VERSION else "public, max-age=60"
    return r


_MANIFEST = {
    "name": "ftbtv",
    "short_name": "ftbtv",
    "description": "Your films and shows, on every screen.",
    "id": "/",
    "start_url": "/",
    "scope": "/",
    "display": "standalone",
    "orientation": "any",
    "background_color": "#0a0a0f",
    "theme_color": "#0a0a0f",
    "icons": [
        {"src": "/static/brand/apple-touch-icon.png", "sizes": "180x180", "type": "image/png"},
        {"src": "/static/brand/emblem.png", "sizes": "256x256", "type": "image/png", "purpose": "any"},
    ],
}


@router.get("/manifest.webmanifest", include_in_schema=False)
async def manifest():
    r = Response(json.dumps(_MANIFEST), media_type="application/manifest+json")
    r.headers["Cache-Control"] = "no-cache"
    return r
