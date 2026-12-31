"""GET/POST /join: create an account from an invite code in the browser, without installing an app first
(e.g. for an iPad, which can't install the app). Invite links from the admin portal point here: /join?code=….

No JS. CSRF: double-submit token, as on /link. Same validation and IP rate limit as /v1/auth/register. It only
creates the account; it doesn't sign the browser in (the person then signs in on whichever app or page they use).
"""

import secrets
from html import escape

from fastapi import APIRouter, Depends, Form, Request
from fastapi.responses import HTMLResponse
from sqlalchemy.ext.asyncio import AsyncSession

from app import ratelimit
from app.auth import security, service
from app.config import get_settings
from app.db import get_db
from app.deps import ProblemError

router = APIRouter()

CSRF_COOKIE = "ftbtv_join_csrf"

_CSS = """
:root{color-scheme:dark;--bg:#0a0a0f;--fg:#ececf1;--muted:#a0a0ab;--card:#16161e;--line:#2a2a34;--accent:#ff4d7e;
--accent-fg:#1f0710;--err:#f97066;--ok:#47cd89}
@media (prefers-color-scheme:light){:root{color-scheme:light;--bg:#f6f6f8;--fg:#16161a;--muted:#5d5d66;--card:#fff;
--line:#dcdce3;--accent:#c2365e;--accent-fg:#fff;--err:#b42318;--ok:#067647}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--fg);font:16px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
main{max-width:440px;margin:0 auto;padding:28px 16px 40px}
header{margin:0 0 22px}header a{display:inline-flex;text-decoration:none;color:var(--fg)}
h1{font-size:1.5rem;margin:0 0 4px}
p.sub{color:var(--muted);margin:0 0 22px}
.card{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:20px}
label{display:block;font-weight:600;font-size:.9rem;margin:16px 0 6px}
label:first-child{margin-top:0}
.hint{display:block;color:var(--muted);font-weight:400;font-size:.85rem;margin-top:2px}
input{width:100%;font:inherit;padding:12px;border:1px solid var(--line);border-radius:10px;background:var(--bg);
color:var(--fg)}
input:focus{outline:2px solid var(--accent);outline-offset:1px}
input.code{font-family:ui-monospace,Menlo,Consolas,monospace;font-size:1.2rem;letter-spacing:.12em;
text-transform:uppercase;text-align:center}
button,.btn{display:block;width:100%;margin-top:22px;font:inherit;font-weight:600;padding:12px;border-radius:10px;
border:1px solid var(--accent);background:var(--accent);color:var(--accent-fg);cursor:pointer;text-align:center;
text-decoration:none}
.msg{padding:12px 14px;border-radius:10px;margin-bottom:16px;border:1px solid currentColor}
.err{color:var(--err)}.ok{color:var(--ok)}
.foot{color:var(--muted);font-size:.92rem;margin-top:18px}.foot a{color:inherit}
"""


def _page(body: str, status: int = 200, csrf: str | None = None) -> HTMLResponse:
    from app.install_page import FAVICON, brand  # late import: install_page pulls in playback

    html = (
        "<!doctype html><html lang=en><head><meta charset=utf-8>"
        "<meta name=viewport content='width=device-width,initial-scale=1'>"
        f"<meta name=robots content=noindex><title>Create your account · ftbtv</title>{FAVICON}"
        f"<style>{_CSS}</style></head><body><main><header><a href='/get'>{brand(40, 26)}</a></header>"
        f"{body}</main></body></html>"
    )
    r = HTMLResponse(html, status_code=status)
    r.headers["Cache-Control"] = "no-store"
    r.headers["Content-Security-Policy"] = (
        "default-src 'none'; style-src 'unsafe-inline'; img-src 'self' data:; form-action 'self'; "
        "frame-ancestors 'none'; base-uri 'none'"
    )
    r.headers["X-Frame-Options"] = "DENY"
    r.headers["Referrer-Policy"] = "no-referrer"
    r.headers["X-Content-Type-Options"] = "nosniff"
    if csrf:
        r.set_cookie(
            CSRF_COOKIE,
            csrf,
            max_age=3600,
            path="/join",
            httponly=True,
            samesite="strict",
            secure=get_settings().public_base_url.startswith("https://"),
        )
    return r


def _form(code: str, csrf: str, username: str = "", msg: str | None = None) -> str:
    note = f"<div class='msg err' role=alert>{escape(msg)}</div>" if msg else ""
    owner = escape(get_settings().owner_name)
    return (
        f"<h1>Create your account</h1><p class=sub>You need the invite code {owner} sent you.</p>"
        f"{note}<form class=card method=post action=/join autocomplete=on>"
        f"<input type=hidden name=csrf value='{escape(csrf, quote=True)}'>"
        "<label for=code>Invite code</label>"
        "<input id=code class=code name=code required maxlength=20 placeholder=ABCD-EFGH-JKLM "
        f"autocapitalize=characters autocomplete=off value='{escape(code, quote=True)}'>"
        "<label for=username>Username<span class=hint>3–32 letters, digits, dots, dashes or underscores. "
        "Not case-sensitive.</span></label>"
        "<input id=username name=username required minlength=3 maxlength=32 autocapitalize=none "
        f"autocorrect=off spellcheck=false autocomplete=username value='{escape(username, quote=True)}'>"
        "<label for=password>Password<span class=hint>At least 10 characters. A few random words works well."
        "</span></label>"
        "<input id=password name=password type=password required minlength=10 maxlength=1024 "
        "autocomplete=new-password>"
        "<label for=password2>Password again</label>"
        "<input id=password2 name=password2 type=password required minlength=10 maxlength=1024 "
        "autocomplete=new-password>"
        "<button type=submit>Create account</button></form>"
        "<p class=foot>Already have an account? <a href='/signin'>Sign in</a> or <a href='/get'>get the apps</a>.</p>"
    )


def _bad_code() -> str:
    return f"That invite code is unknown, already used or expired. Ask {get_settings().owner_name} for a new one."


@router.get("/join", response_class=HTMLResponse, include_in_schema=False)
async def join_get(request: Request, code: str = "", db: AsyncSession = Depends(get_db)):
    """A link with a code that can't be used says so at once. Looking at a bad code counts towards the same limit as
    submitting one, so this doesn't give anybody more guesses."""
    csrf = request.cookies.get(CSRF_COOKIE) or secrets.token_urlsafe(24)
    code = security.normalize_invite_code(code[:32])
    if not code:
        return _page(_form("", csrf), csrf=csrf)
    ip = service.client_ip(request)
    try:
        ratelimit.hit("register", ip, limit=10, window=3600)
    except ProblemError as e:
        resp = _page(_form(code, csrf, msg=e.detail), 429, csrf=csrf)
        resp.headers.update(e.headers or {})
        return resp
    if await service.usable_invite(db, code) is None:
        return _page(_form(code, csrf, msg=_bad_code()), csrf=csrf)
    ratelimit.refund("register", ip)
    return _page(_form(code, csrf), csrf=csrf)


@router.post("/join", response_class=HTMLResponse, include_in_schema=False)
async def join_post(
    request: Request,
    csrf: str = Form(default="", max_length=128),
    code: str = Form(default="", max_length=64),
    username: str = Form(default="", max_length=64),
    password: str = Form(default="", max_length=1024),
    password2: str = Form(default="", max_length=1024),
    db: AsyncSession = Depends(get_db),
):
    code = security.normalize_invite_code(code)
    username = username.strip()
    cookie = request.cookies.get(CSRF_COOKIE) or ""
    if not cookie or not csrf or not secrets.compare_digest(cookie.encode(), csrf.encode()):
        fresh = secrets.token_urlsafe(24)
        return _page(_form(code, fresh, username, "Your session expired. Please try again."), 403, csrf=fresh)
    if password != password2:
        return _page(_form(code, csrf, username, "The two passwords don't match."), 400)
    try:
        ratelimit.hit("register", service.client_ip(request), limit=10, window=3600)
        user = await service.redeem_invite(db, code, username, password)
        await db.commit()
    except ProblemError as e:
        await db.rollback()
        msg = {
            "invite_invalid": _bad_code(),
        }.get(e.type, e.detail or e.title)
        resp = _page(_form(code, csrf, username, msg.strip()), 429 if e.status == 429 else 400)
        if e.headers:
            resp.headers.update(e.headers)
        return resp
    return _page(
        "<h1>You're in</h1>"
        f"<div class='msg ok'>Your account <b>{escape(user.username)}</b> is ready.</div>"
        "<p>Sign in with this username and password in the web app, or on any ftbtv app.</p>"
        "<a class=btn href='/signin'>Open the web app</a>"
        "<p class=foot>On a phone, TV or PC? <a href='/get'>Get the apps</a>.</p>"
    )
