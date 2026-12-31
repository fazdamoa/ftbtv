"""Admin portal plumbing: cookie sign-in (admins only), CSRF, the page shell, and formatting/markup helpers.

Sign-in creates a normal `sessions` row (device "Admin portal", kind "web", 12 h), so it shows in the account's
device list and can be revoked like any other. The cookie holds an opaque token; the row's refresh_hash is a
hash of it in its own namespace (`cookie_hash`), so the cookie can't be swapped at /v1/auth/refresh for a 90-day
app session, and an app refresh token can't be used as an admin cookie. The cookie is HttpOnly, SameSite=Strict
and scoped to /admin. POST forms carry a CSRF token derived from the session (plus an Origin check). Pages are
server-rendered with no scripts (strict CSP), like /link and /."""

import hashlib
import hmac
import math
import secrets
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from functools import lru_cache
from html import escape
from urllib.parse import urlsplit
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import Depends, HTTPException, Request
from fastapi.responses import HTMLResponse
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth import security
from app.config import get_settings
from app.db import get_db
from app.install_page import FAVICON, brand
from app.models import Session, User, utcnow

BRAND = brand(32, 21)

COOKIE = "ftbtv_admin"
LOGIN_CSRF_COOKIE = "ftbtv_admin_login"
SESSION_HOURS = 12
DEVICE_NAME = "Admin portal"
POSTER = "https://image.tmdb.org/t/p/w92"


# ── auth ────────────────────────────────────────────────────────────────────
@dataclass(slots=True)
class Admin:
    user: User
    session: Session
    csrf: str


def _secure() -> bool:
    return get_settings().public_base_url.startswith("https://")


def cookie_hash(token: str) -> str:
    """Stored in sessions.refresh_hash for portal sessions. Never equal to an app refresh token's sha256."""
    return security.sha256_hex("admin-portal|" + token)


def csrf_for(session_id: str) -> str:
    key = get_settings().secret_key.encode()
    return hmac.new(key, f"admin-csrf|{session_id}".encode(), hashlib.sha256).hexdigest()[:40]


def _to_login() -> HTTPException:
    return HTTPException(status_code=303, headers={"Location": "/admin/login"})


async def current_admin(request: Request, db: AsyncSession = Depends(get_db)) -> Admin:
    token = request.cookies.get(COOKIE) or ""
    if not token or len(token) > 128:
        raise _to_login()
    sess = (await db.execute(select(Session).where(Session.refresh_hash == cookie_hash(token)))).scalar_one_or_none()
    now = utcnow()
    if sess is None or sess.revoked_at is not None or sess.expires_at <= now or sess.device_kind != "web":
        raise _to_login()
    user = await db.get(User, sess.user_id)
    if user is None or user.disabled or not user.is_admin:
        raise _to_login()
    if (now - sess.last_seen_at).total_seconds() > 60:
        sess.last_seen_at = now
        await db.commit()
    return Admin(user=user, session=sess, csrf=csrf_for(sess.id))


def check_form(request: Request, admin: Admin, csrf: str) -> None:
    """Every state-changing POST: the session's CSRF token, and (when the browser sends one) a same-site Origin."""
    if not csrf or not secrets.compare_digest(csrf.encode(), admin.csrf.encode()):
        raise HTTPException(status_code=403, detail="Form expired. Reload the page and try again.")
    check_origin(request)


def check_origin(request: Request) -> None:
    origin = request.headers.get("origin")
    if origin and origin != "null":
        base = urlsplit(get_settings().public_base_url)
        if origin.rstrip("/") != f"{base.scheme}://{base.netloc}":
            raise HTTPException(status_code=403, detail="Cross-site request refused.")


async def start_session(db: AsyncSession, user: User) -> str:
    token = security.new_refresh_token()
    now = utcnow()
    db.add(
        Session(
            id=security.new_session_id(),
            user_id=user.id,
            device_name=DEVICE_NAME,
            device_kind="web",
            refresh_hash=cookie_hash(token),
            created_at=now,
            last_seen_at=now,
            expires_at=now + timedelta(hours=SESSION_HOURS),
        )
    )
    await db.commit()
    return token


def set_session_cookie(resp, token: str) -> None:
    resp.set_cookie(
        COOKIE,
        token,
        max_age=SESSION_HOURS * 3600,
        path="/admin",
        httponly=True,
        samesite="strict",
        secure=_secure(),
    )


def set_login_csrf(resp, value: str) -> None:
    resp.set_cookie(
        LOGIN_CSRF_COOKIE, value, max_age=3600, path="/admin", httponly=True, samesite="strict", secure=_secure()
    )


# ── time & number formatting ────────────────────────────────────────────────
@lru_cache(maxsize=4)
def _zone(name: str):
    try:
        return ZoneInfo(name)
    except (ZoneInfoNotFoundError, ValueError):
        return ZoneInfo("UTC")


def tz():
    return _zone(get_settings().display_timezone)


def local(dt: datetime) -> datetime:
    return dt.replace(tzinfo=ZoneInfo("UTC")).astimezone(tz())


def today() -> date:
    return local(utcnow()).date()


def when(dt: datetime | None) -> str:
    """'Today 21:14' · 'Yesterday 18:02' · 'Mon 21:14' (this week) · '23 Dec 21:14' · '23 Dec 2025'."""
    if dt is None:
        return "—"
    d = local(dt)
    days = (today() - d.date()).days
    hm = d.strftime("%H:%M")
    if days == 0:
        return f"Today {hm}"
    if days == 1:
        return f"Yesterday {hm}"
    if 1 < days < 7:
        return f"{d.strftime('%a')} {hm}"
    if d.year == today().year:
        return f"{d.day} {d.strftime('%b')} {hm}"
    return f"{d.day} {d.strftime('%b %Y')}"


def ago(dt: datetime | None) -> str:
    if dt is None:
        return "never"
    s = max(0, int((utcnow() - dt).total_seconds()))
    if s < 90:
        return "just now"
    if s < 3600:
        return f"{s // 60} min ago"
    if s < 86400:
        return f"{s // 3600} h ago"
    if s < 86400 * 14:
        return f"{s // 86400} d ago"
    return when(dt)


def dur(ms: int | None) -> str:
    m = min(int((ms or 0) // 60000), 99_999 * 60)
    if m < 1:
        return "<1 min" if ms else "0"
    h, m = divmod(m, 60)
    return f"{h} h {m:02d} min" if h else f"{m} min"


def hours(ms: int) -> str:
    h = (ms or 0) / 3_600_000
    return f"{h:.1f} h" if h < 10 else f"{h:.0f} h"


def day_label(d: date) -> str:
    return f"{d.strftime('%a')} {d.day} {d.strftime('%b')}"


e = escape


def attr(v) -> str:
    return escape(str(v), quote=True)


# ── markup helpers ──────────────────────────────────────────────────────────
DEVICE_ICONS = {"tv": "TV", "phone": "Phone", "tablet": "Tablet", "web": "Web"}
PURPOSE_LABELS = {"local": "Streamed", "cast": "Cast", "download": "Downloaded", "offline": "Offline"}


def badge(text: str, kind: str = "") -> str:
    return f"<span class='badge {kind}'>{e(text)}</span>"


def poster(url: str | None, alt: str = "") -> str:
    if not url:
        return "<span class='poster none' aria-hidden=true></span>"
    return f"<img class=poster src='{attr(url)}' alt='{attr(alt)}' loading=lazy width=32 height=48>"


def meter(fraction: float | None) -> str:
    if fraction is None:
        return ""
    pct = max(0, min(100, round(fraction * 100)))
    return f"<span class=meter title='{pct}%'><span style='width:{pct}%'></span></span>"


def csrf_field(admin: Admin) -> str:
    return f"<input type=hidden name=csrf value='{attr(admin.csrf)}'>"


def post_button(admin: Admin, action: str, label: str, kind: str = "", confirm_note: str = "") -> str:
    note = f"<input type=hidden name=note value='{attr(confirm_note)}'>" if confirm_note else ""
    return (
        f"<form method=post action='{attr(action)}' class=inline>{csrf_field(admin)}{note}"
        f"<button type=submit class='btn {kind}'>{e(label)}</button></form>"
    )


def tiles(items: list[tuple[str, str, str]]) -> str:
    """[(label, value, hint)]"""
    cells = "".join(
        f"<div class=tile><div class=tl>{e(lbl)}</div><div class=tv>{e(val)}</div><div class=th>{e(hint)}</div></div>"
        for lbl, val, hint in items
    )
    return f"<div class=tiles>{cells}</div>"


def empty(msg: str) -> str:
    return f"<p class=empty>{e(msg)}</p>"


# ── usage chart (stacked bars by user, inline SVG, native tooltips) ─────────
SERIES = 4  # categorical slots; a 5th+ user folds into "Others"


def _nice_step(max_h: float) -> float:
    for step in (0.25, 0.5, 1, 2, 3, 4, 6, 8, 12, 24, 48):
        if max_h / step <= 4:
            return step
    return 24 * math.ceil(max_h / 96)  # whole days; never more than four steps


def _bars_svg(days: list[date], shown, caption: str, width: int, height: int, font: int) -> str:
    left, bottom, top, right = 10 + font * 3, font + 14, 10, 6
    plot_w, plot_h = width - left - right, height - top - bottom
    totals = [sum(s[2][i] for s in shown) for i in range(len(days))]
    max_h = max(totals) / 3_600_000 or 1
    step = _nice_step(max_h)
    y_max = step * max(1, -(-max_h // step))
    scale = plot_h / (y_max * 3_600_000)
    slot_w = plot_w / len(days)
    bar_w = max(4.0, slot_w * 0.68)
    out = [
        f"<svg class=chart viewBox='0 0 {width} {height}' role=img aria-label='{attr(caption)}' "
        f"style='font-size:{font}px'>",
    ]
    t = 0.0
    while t <= y_max + 1e-9:
        y = top + plot_h - t * 3_600_000 * scale
        out.append(f"<line class=grid x1={left} x2={width - right} y1={y:.1f} y2={y:.1f} />")
        out.append(f"<text class=ax x={left - 6} y={y + font / 3:.1f} text-anchor=end>{t:g} h</text>")
        t += step
    n = len(days)
    ticks = {0, n - 1} | ({n // 3, 2 * n // 3} if n > 20 else {n // 2})
    for i, d in enumerate(days):
        x = left + i * slot_w + (slot_w - bar_w) / 2
        base = top + plot_h
        parts = [(name, slot, vals[i]) for name, slot, vals in shown if vals[i] > 0]
        tip = day_label(d) + (" — " + ", ".join(f"{nm} {dur(v)}" for nm, _s, v in parts) if parts else " — nothing")
        out.append(f"<g><title>{e(tip)}</title>")
        out.append(f"<rect class=hit x={left + i * slot_w:.1f} y={top} width={slot_w:.1f} height={plot_h} />")
        for j, (_nm, slot, v) in enumerate(parts):
            h = max(1.5, v * scale)
            last = j == len(parts) - 1
            seg = h if last else max(0.5, h - 2)  # 2px surface gap between stacked segments
            y = base - h
            if last:
                r = min(3.0, seg / 2, bar_w / 2)
                out.append(
                    f"<path class={slot} d='M{x:.1f},{base:.1f}V{y + r:.1f}Q{x:.1f},{y:.1f} {x + r:.1f},{y:.1f}"
                    f"H{x + bar_w - r:.1f}Q{x + bar_w:.1f},{y:.1f} {x + bar_w:.1f},{y + r:.1f}V{base:.1f}Z' />"
                )
            else:
                out.append(f"<rect class={slot} x={x:.1f} y={y + (h - seg):.1f} width={bar_w:.1f} height={seg:.1f} />")
            base -= h
        out.append("</g>")
        if i in ticks:
            lbl = "Today" if i == n - 1 and d == today() else f"{d.day} {d.strftime('%b')}"
            anchor = "end" if i == n - 1 else "middle" if i else "start"
            tx = left + i * slot_w + (slot_w if i == n - 1 else slot_w / 2 if i else 0)
            out.append(f"<text class=ax x={tx:.1f} y={height - 5} text-anchor={anchor}>{lbl}</text>")
    out.append(f"<line class=base x1={left} x2={width - right} y1={top + plot_h} y2={top + plot_h} /></svg>")
    return "".join(out)


def usage_chart(days: list[date], series: list[tuple[str, str, list[int]]], caption: str) -> str:
    """series: [(name, css slot class e.g. 's1' / 'so', per-day watched ms)]. A legend, the bars (the last 14 days
    on phones), and a table view."""
    shown = [s for s in series if sum(s[2]) > 0]
    if not shown:
        return empty("No watching in this period yet.")
    totals = [sum(s[2][i] for s in shown) for i in range(len(days))]
    recent = [(nm, slot, v[-14:]) for nm, slot, v in shown]
    big = _bars_svg(days, shown, caption, 960, 250, 12)
    small = (
        _bars_svg(days[-14:], recent, caption + " (last 14 days)", 420, 220, 13)
        if any(sum(v) for _n, _s, v in recent)
        else empty("Nothing in the last 14 days.")
    )
    legend = "".join(
        f"<span class=lg><i class='sw {slot}'></i>{e(nm)} <b>{hours(sum(v))}</b></span>" for nm, slot, v in shown
    )
    head = "".join(f"<th>{e(nm)}</th>" for nm, _s, _v in shown)
    rows = "".join(
        f"<tr><td>{e(day_label(d))}</td>" + "".join(f"<td>{dur(v[i])}</td>" for _n, _s, v in shown) + "</tr>"
        for i, d in reversed(list(enumerate(days)))
        if totals[i]
    )
    table = (
        "<details class=tableview><summary>Show as table</summary><div class=scroll><table class=t>"
        f"<thead><tr><th>Day</th>{head}</tr></thead><tbody>{rows}</tbody></table></div></details>"
    )
    return f"<div class=legend>{legend}</div><div class=lg-only>{big}</div><div class=sm-only>{small}</div>{table}"


# ── page shell ──────────────────────────────────────────────────────────────
CSS = """
:root{color-scheme:dark;--bg:#0a0a0f;--fg:#ececf1;--muted:#a0a0ab;--faint:#6c6c78;--card:#16161e;--line:#2a2a34;
--hover:#1d1d27;--accent:#ff4d7e;--accent-fg:#1f0710;--ok:#47cd89;--warn:#f5a524;--err:#f97066;
--series-1:#3987e5;--series-2:#d95926;--series-3:#199e70;--series-4:#c98500;--series-o:#6c6c78}
@media (prefers-color-scheme:light){:root{color-scheme:light;--bg:#f6f6f8;--fg:#16161a;--muted:#5d5d66;
--faint:#8b8b95;--card:#fff;--line:#e0e0e6;--hover:#f3f3f6;--accent:#c2365e;--accent-fg:#fff;--ok:#067647;
--warn:#b54708;--err:#b42318;--series-1:#2a78d6;--series-2:#eb6834;--series-3:#1baf7a;--series-4:#eda100;
--series-o:#9a9aa5}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--fg);font:15px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
a{color:inherit}
.top{position:sticky;top:0;z-index:2;background:color-mix(in srgb,var(--bg) 88%,transparent);
backdrop-filter:blur(8px);border-bottom:1px solid var(--line)}
.bar{max-width:1180px;margin:0 auto;padding:10px 16px;display:flex;align-items:center;gap:8px 18px;flex-wrap:wrap}
.brand{display:flex;align-items:center;gap:10px;font-weight:750;text-decoration:none}
.brand img{display:block}
.brand small{color:var(--muted);font-weight:500}
nav{display:flex;gap:4px;order:3;flex-basis:100%;overflow-x:auto;margin:0 -4px}
.who{margin-left:auto}
@media (min-width:760px){nav{order:0;flex:1;flex-basis:auto;margin:0}.who{margin-left:0}}
nav a{white-space:nowrap}
nav a{text-decoration:none;color:var(--muted);padding:6px 12px;border-radius:999px;font-weight:550}
nav a:hover{color:var(--fg);background:var(--hover)}
nav a[aria-current=page]{color:var(--fg);background:var(--card);box-shadow:inset 0 0 0 1px var(--line)}
.who{display:flex;align-items:center;gap:10px;color:var(--muted);font-size:.9rem}
main{max-width:1180px;margin:0 auto;padding:24px 16px 64px}
h1{font-size:1.6rem;margin:0 0 4px;letter-spacing:-.01em}
h2{font-size:1.02rem;margin:0 0 12px;display:flex;align-items:baseline;flex-wrap:wrap;gap:2px 10px}
.sm-only{display:none}
@media (max-width:640px){.sm-hide,.lg-only{display:none}.sm-only{display:block}span.sm-only{display:inline}}
.period::before{content:'last 30 days'}
@media (max-width:640px){.period::before{content:'last 14 days'}}
.how .s{display:block;color:var(--muted);font-size:.83rem;margin-top:2px}
.pw input{flex:1;min-width:220px}
h2 .hint{font-weight:500;font-size:.85rem;color:var(--muted)}
.t a{text-decoration:none;font-weight:600}.t a:hover{text-decoration:underline}
h2 .more{margin-left:auto;font-size:.85rem;font-weight:500;color:var(--accent);text-decoration:none}
.sub{color:var(--muted);margin:0 0 20px}
.grid{display:grid;gap:16px;grid-template-columns:minmax(0,1fr)}
@media (min-width:980px){.grid.two{grid-template-columns:minmax(0,1.5fr) minmax(0,1fr)}
.grid.halves{grid-template-columns:minmax(0,1fr) minmax(0,1fr)}}
.panel{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:18px;min-width:0}
.tiles{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,150px),1fr));gap:12px;margin:0 0 16px}
.tile{background:var(--card);border:1px solid var(--line);border-radius:14px;padding:14px 16px}
.tl{color:var(--muted);font-size:.82rem;font-weight:600}
.tv{font-size:1.7rem;font-weight:780;letter-spacing:-.02em;line-height:1.25;font-variant-numeric:tabular-nums}
.th{color:var(--faint);font-size:.8rem;min-height:1.2em}
.scroll{overflow-x:auto;margin:0 -4px}
table.t{width:100%;border-collapse:collapse;font-size:.92rem}
.t th{text-align:left;color:var(--muted);font-weight:600;font-size:.8rem;padding:6px 8px;
border-bottom:1px solid var(--line);white-space:nowrap}
.t td{padding:8px;border-bottom:1px solid var(--line);vertical-align:middle}
.t tr:last-child td{border-bottom:0}
.t td.num,.t th.num{text-align:right;font-variant-numeric:tabular-nums;white-space:nowrap}
.t td.nw{white-space:nowrap}
.t tbody tr:hover{background:var(--hover)}
.item{display:flex;align-items:center;gap:10px;min-width:180px}
.item a{text-decoration:none;font-weight:600}.item a:hover{text-decoration:underline}
.item .s{color:var(--muted);font-size:.83rem;display:block;font-weight:400}
.poster{width:32px;height:48px;border-radius:4px;object-fit:cover;flex:none;background:var(--line);display:block}
.muted{color:var(--muted)}.faint{color:var(--faint)}
.badge{display:inline-block;font-size:.74rem;font-weight:650;padding:1px 8px;border-radius:999px;
border:1px solid var(--line);color:var(--muted);white-space:nowrap}
.badge.ok{color:var(--ok);border-color:currentColor}.badge.warn{color:var(--warn);border-color:currentColor}
.badge.err{color:var(--err);border-color:currentColor}.badge.acc{color:var(--accent);border-color:currentColor}
.meter{display:inline-block;width:64px;height:5px;border-radius:3px;background:var(--line);vertical-align:middle;
overflow:hidden}
.meter span{display:block;height:100%;background:var(--accent);border-radius:3px}
.empty{color:var(--muted);margin:4px 0}
.btn{font:inherit;font-size:.88rem;font-weight:600;padding:7px 14px;border-radius:9px;border:1px solid var(--line);
background:transparent;color:var(--fg);cursor:pointer;text-decoration:none;display:inline-block}
.btn:hover{background:var(--hover)}
.btn.primary{background:var(--accent);border-color:var(--accent);color:var(--accent-fg)}
.btn.danger{color:var(--err);border-color:color-mix(in srgb,var(--err) 50%,var(--line))}
.btn.small{font-size:.8rem;padding:4px 10px}
form.inline{display:inline}
.actions{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.msg{padding:10px 14px;border-radius:10px;margin:0 0 16px;border:1px solid currentColor}
.msg.ok{color:var(--ok)}.msg.err{color:var(--err)}
.code{font-family:ui-monospace,Menlo,Consolas,monospace;font-size:1.05rem;letter-spacing:.06em}
label{display:block;font-weight:600;font-size:.88rem;margin:12px 0 6px}
input,select{font:inherit;padding:9px 11px;border:1px solid var(--line);border-radius:9px;background:var(--bg);
color:var(--fg);max-width:100%}
input:focus,select:focus,.btn:focus-visible,a:focus-visible{outline:2px solid var(--accent);outline-offset:1px}
.filters{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin:0 0 14px}
.pager{display:flex;gap:8px;justify-content:space-between;align-items:center;margin-top:14px;color:var(--muted)}
.chart{width:100%;height:auto;display:block;margin-top:4px}
.chart .grid{stroke:var(--line);stroke-width:1}.chart .base{stroke:var(--faint);stroke-width:1}
.chart .ax{fill:var(--muted);font-family:inherit}
.chart .hit{fill:transparent}.chart g:hover .hit{fill:var(--hover)}
.s1{fill:var(--series-1);background:var(--series-1)}.s2{fill:var(--series-2);background:var(--series-2)}
.s3{fill:var(--series-3);background:var(--series-3)}.s4{fill:var(--series-4);background:var(--series-4)}
.so{fill:var(--series-o);background:var(--series-o)}
.legend{display:flex;flex-wrap:wrap;gap:6px 16px;font-size:.88rem;color:var(--muted)}
.legend b{color:var(--fg);font-weight:650}
.lg{display:inline-flex;align-items:center;gap:6px}
.sw{display:inline-block;width:10px;height:10px;border-radius:3px}
.tableview summary{cursor:pointer;color:var(--muted);font-size:.85rem;margin-top:8px}
.live{display:flex;flex-direction:column;gap:10px}
.liverow{display:flex;align-items:center;gap:12px;padding:10px;border-radius:10px;background:var(--hover)}
.dot{width:8px;height:8px;border-radius:50%;background:var(--ok);flex:none;box-shadow:0 0 0 4px
color-mix(in srgb,var(--ok) 25%,transparent)}
.kv{display:grid;grid-template-columns:auto 1fr;gap:4px 16px;margin:0;font-size:.92rem}
.kv dt{color:var(--muted)}.kv dd{margin:0}
.login{max-width:380px;margin:8vh auto 0}
.login input{width:100%}
.stack>*+*{margin-top:16px}
"""


def page(title: str, body: str, admin: Admin | None = None, active: str = "", status: int = 200) -> HTMLResponse:
    if admin is not None:
        links = [
            ("/admin", "Overview"),
            ("/admin/users", "Users"),
            ("/admin/activity", "Activity"),
            ("/admin/invites", "Invites"),
        ]
        nav = "".join(
            f"<a href='{href}'{' aria-current=page' if key == active else ''}>{label}</a>"
            for href, label in links
            for key in [label.lower()]
        )
        signout = (
            f"<form method=post action=/admin/logout class=inline>{csrf_field(admin)}"
            "<button class='btn small' type=submit>Sign out</button></form>"
        )
        top = (
            f"<header class=top><div class=bar><a class=brand href=/admin>{BRAND}"
            f"<small>Admin</small></a><nav>{nav}</nav><div class=who>{e(admin.user.username)}{signout}</div>"
            "</div></header>"
        )
    else:
        top = ""
    doc = (
        "<!doctype html><html lang=en><head><meta charset=utf-8>"
        "<meta name=viewport content='width=device-width,initial-scale=1'><meta name=robots content=noindex>"
        f"<title>{e(title)} · ftbtv admin</title>{FAVICON}<style>{CSS}</style></head>"
        f"<body>{top}<main>{body}</main></body></html>"
    )
    r = HTMLResponse(doc, status_code=status)
    r.headers["Cache-Control"] = "no-store"
    r.headers["Content-Security-Policy"] = (
        "default-src 'none'; style-src 'unsafe-inline'; img-src 'self' https://image.tmdb.org; "
        "form-action 'self'; frame-ancestors 'none'; base-uri 'none'"
    )
    r.headers["X-Frame-Options"] = "DENY"
    r.headers["Referrer-Policy"] = "no-referrer"
    r.headers["X-Content-Type-Options"] = "nosniff"
    return r
