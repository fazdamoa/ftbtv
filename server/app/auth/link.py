"""GET/POST /link: server-rendered page to approve a TV sign-in code without the phone app.

No JS. CSRF: double-submit token (random value in an HttpOnly SameSite=Strict cookie, echoed in a hidden field).
Credentials go through the same rate limiter as /v1/auth/login."""

import secrets
from html import escape

from fastapi import APIRouter, Depends, Form, Request
from fastapi.responses import HTMLResponse
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth import security, service
from app.config import get_settings
from app.db import get_db
from app.deps import ProblemError

router = APIRouter()

CSRF_COOKIE = "ftbtv_link_csrf"

_CSS = """
:root{color-scheme:light dark;--bg:#f6f6f8;--fg:#16161a;--muted:#5d5d66;--card:#fff;--line:#d9d9e0;
--accent:#bf4630;--accent-fg:#fff;--err:#b42318;--ok:#067647}
@media (prefers-color-scheme:dark){:root{--bg:#0f0f13;--fg:#ececf1;--muted:#a0a0ab;--card:#1a1a21;
--line:#2e2e38;--accent:#ff7059;--accent-fg:#240a05;--err:#ff5468;--ok:#47cd89}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
main{max-width:420px;margin:0 auto;padding:32px 16px}
h1{font-size:1.5rem;margin:0 0 4px}
p.sub{color:var(--muted);margin:0 0 24px}
.card{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:20px}
label{display:block;font-weight:600;font-size:.9rem;margin:14px 0 6px}
label:first-child{margin-top:0}
input{width:100%;font:inherit;padding:12px;border:1px solid var(--line);border-radius:10px;background:var(--bg);
color:var(--fg)}
input:focus{outline:2px solid var(--accent);outline-offset:1px}
input.code{font-family:ui-monospace,Menlo,Consolas,monospace;font-size:1.3rem;letter-spacing:.15em;
text-transform:uppercase;text-align:center}
.row{display:flex;gap:10px;margin-top:20px}
button{flex:1;font:inherit;font-weight:600;padding:12px;border-radius:10px;border:1px solid var(--line);
background:transparent;color:var(--fg);cursor:pointer}
button.primary{background:var(--accent);border-color:var(--accent);color:var(--accent-fg);flex:2}
.msg{padding:12px 14px;border-radius:10px;margin-bottom:16px;border:1px solid currentColor}
.err{color:var(--err)}.ok{color:var(--ok)}
"""


def _page(body: str, status: int = 200, csrf: str | None = None) -> HTMLResponse:
    html = (
        "<!doctype html><html lang=en><head><meta charset=utf-8>"
        "<meta name=viewport content='width=device-width,initial-scale=1'>"
        "<meta name=robots content=noindex><title>Link a TV · ftbtv</title>"
        f"<style>{_CSS}</style></head><body><main>{body}</main></body></html>"
    )
    r = HTMLResponse(html, status_code=status)
    r.headers["Cache-Control"] = "no-store"
    r.headers["Content-Security-Policy"] = (
        "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"
    )
    r.headers["X-Frame-Options"] = "DENY"
    r.headers["Referrer-Policy"] = "no-referrer"
    r.headers["X-Content-Type-Options"] = "nosniff"
    if csrf:
        r.set_cookie(
            CSRF_COOKIE,
            csrf,
            max_age=3600,
            path="/link",
            httponly=True,
            samesite="strict",
            secure=get_settings().public_base_url.startswith("https://"),
        )
    return r


def _form(code: str, csrf: str, username: str = "", msg: str | None = None, ok: bool = False) -> str:
    note = f"<div class='msg {'ok' if ok else 'err'}' role=alert>{escape(msg)}</div>" if msg else ""
    return (
        "<h1>Link a TV</h1><p class=sub>Sign in and enter the code shown on your TV.</p>"
        f"{note}<form class=card method=post action=/link autocomplete=on>"
        f"<input type=hidden name=csrf value='{escape(csrf, quote=True)}'>"
        "<label for=code>TV code</label>"
        f"<input id=code class=code name=code required maxlength=12 placeholder=ABCD-2345 "
        f"autocapitalize=characters autocomplete=off value='{escape(code, quote=True)}'>"
        "<label for=username>Username</label>"
        f"<input id=username name=username required maxlength=64 autocapitalize=none autocomplete=username "
        f"value='{escape(username, quote=True)}'>"
        "<label for=password>Password</label>"
        "<input id=password name=password type=password required maxlength=1024 autocomplete=current-password>"
        "<div class=row><button name=action value=deny type=submit>Deny</button>"
        "<button class=primary name=action value=approve type=submit>Approve</button></div></form>"
    )


@router.get("/link", response_class=HTMLResponse, include_in_schema=False)
async def link_get(request: Request, code: str = ""):
    csrf = request.cookies.get(CSRF_COOKIE) or secrets.token_urlsafe(24)
    return _page(_form(security.normalize_user_code(code[:32]), csrf), csrf=csrf)


@router.post("/link", response_class=HTMLResponse, include_in_schema=False)
async def link_post(
    request: Request,
    csrf: str = Form(default="", max_length=128),
    code: str = Form(default="", max_length=32),
    username: str = Form(default="", max_length=64),
    password: str = Form(default="", max_length=1024),
    action: str = Form(default="approve", max_length=16),
    db: AsyncSession = Depends(get_db),
):
    code = security.normalize_user_code(code)
    cookie = request.cookies.get(CSRF_COOKIE) or ""
    if not cookie or not csrf or not secrets.compare_digest(cookie.encode(), csrf.encode()):
        fresh = secrets.token_urlsafe(24)
        return _page(_form(code, fresh, username, "Your session expired. Please try again."), 403, csrf=fresh)
    try:
        user = await service.authenticate(db, username, password, service.client_ip(request))
        if action == "deny":
            await service.device_deny(db, code)
        else:
            row = await service.device_approve(db, user, code)
    except ProblemError as e:
        status = 429 if e.status == 429 else 400 if e.status == 404 else e.status
        msg = {
            "invalid_credentials": "Wrong username or password.",
            "rate_limited": e.detail or e.title,
            "not_found": "That code is unknown or has expired. Check the TV.",
        }.get(e.type, e.title)
        resp = _page(_form(code, csrf, username, msg.strip()), status)
        if e.headers:
            resp.headers.update(e.headers)
        return resp
    if action == "deny":
        return _page("<h1>Denied</h1><div class='msg ok'>The TV sign-in request was denied.</div>")
    return _page(
        "<h1>TV linked</h1>"
        f"<div class='msg ok'>Signed in as <b>{escape(user.username)}</b> on "
        f"<b>{escape(row.device_name)}</b>. The TV will continue in a few seconds.</div>"
    )
