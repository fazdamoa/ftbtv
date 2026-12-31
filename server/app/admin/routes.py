"""GET /admin… : the admin portal (overview, users, activity, invites). Admin accounts only; see web.py for auth."""

import secrets
from datetime import timedelta
from urllib.parse import urlencode

from fastapi import APIRouter, Depends, Form, HTTPException, Path, Query, Request
from fastapi.responses import RedirectResponse
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition.models import TitleAvailability
from app.admin import stats, web
from app.admin.web import Admin, attr, badge, current_admin, e, page
from app.auth import service as auth_service
from app.config import get_settings
from app.db import get_db
from app.deps import ProblemError
from app.install_page import display_address
from app.models import Invite, Job, Session, TasteSeed, Title, User, Version, WatchlistEntry, utcnow
from app.playback.models import PlayEvent

router = APIRouter(prefix="/admin", include_in_schema=False)

MAX_ID = 2**53  # row ids in paths: SQLite can't take larger numbers


def _back(to: str, msg: str | None = None, err: bool = False) -> RedirectResponse:
    q = "?" + urlencode({"err" if err else "ok": msg}) if msg else ""
    return RedirectResponse(to + q, status_code=303)


def _flash(request: Request) -> str:
    ok, err = request.query_params.get("ok"), request.query_params.get("err")
    if err:
        return f"<div class='msg err' role=alert>{e(err[:200])}</div>"
    if ok:
        return f"<div class='msg ok' role=status>{e(ok[:200])}</div>"
    return ""


# ── sign in / out ───────────────────────────────────────────────────────────
def _login_form(csrf: str, username: str = "", msg: str | None = None):
    note = f"<div class='msg err' role=alert>{e(msg)}</div>" if msg else ""
    return (
        f"<div class=login><div class=brand style='margin-bottom:18px'>{web.BRAND}<small>Admin</small></div>"
        f"<form class=panel method=post action=/admin/login>{note}"
        f"<input type=hidden name=csrf value='{attr(csrf)}'>"
        "<label for=username style='margin-top:0'>Username</label>"
        f"<input id=username name=username required maxlength=64 autocapitalize=none autocomplete=username "
        f"value='{attr(username)}'>"
        "<label for=password>Password</label>"
        "<input id=password name=password type=password required maxlength=1024 autocomplete=current-password>"
        "<div style='margin-top:18px'><button class='btn primary' type=submit style='width:100%'>Sign in</button>"
        "</div></form><p class='muted' style='font-size:.85rem'>Admin accounts only. You stay signed in for "
        f"{web.SESSION_HOURS} hours.</p></div>"
    )


@router.get("/login")
async def login_get(request: Request):
    csrf = request.cookies.get(web.LOGIN_CSRF_COOKIE) or secrets.token_urlsafe(24)
    r = page("Sign in", _login_form(csrf))
    web.set_login_csrf(r, csrf)
    return r


@router.post("/login")
async def login_post(
    request: Request,
    csrf: str = Form(default="", max_length=128),
    username: str = Form(default="", max_length=64),
    password: str = Form(default="", max_length=1024),
    db: AsyncSession = Depends(get_db),
):
    web.check_origin(request)
    cookie = request.cookies.get(web.LOGIN_CSRF_COOKIE) or ""
    if not cookie or not csrf or not secrets.compare_digest(cookie.encode(), csrf.encode()):
        fresh = secrets.token_urlsafe(24)
        r = page("Sign in", _login_form(fresh, username, "Your session expired. Please try again."), status=403)
        web.set_login_csrf(r, fresh)
        return r
    try:
        user = await auth_service.authenticate(db, username, password, auth_service.client_ip(request))
    except ProblemError as ex:
        msg = ex.detail if ex.status == 429 else "Wrong username or password."
        r = page("Sign in", _login_form(csrf, username, msg), status=429 if ex.status == 429 else 401)
        if ex.headers:
            r.headers.update(ex.headers)
        return r
    if not user.is_admin:
        await db.commit()
        return page("Sign in", _login_form(csrf, username, "This account isn't an admin."), status=403)
    token = await web.start_session(db, user)
    r = RedirectResponse("/admin", status_code=303)
    web.set_session_cookie(r, token)
    r.delete_cookie(web.LOGIN_CSRF_COOKIE, path="/admin")
    return r


@router.post("/logout")
async def logout(
    request: Request,
    csrf: str = Form(default="", max_length=128),
    admin: Admin = Depends(current_admin),
    db: AsyncSession = Depends(get_db),
):
    web.check_form(request, admin, csrf)
    await auth_service.revoke_session(db, admin.session.id)
    r = RedirectResponse("/admin/login", status_code=303)
    r.delete_cookie(web.COOKIE, path="/admin")
    return r


# ── shared rows ─────────────────────────────────────────────────────────────
def _item_cell(lab: stats.Label | None, item_id: str) -> str:
    lab = lab or stats.Label(item_id)
    sub = f"<span class=s>{e(lab.sub)}</span>" if lab.sub else ""
    return f"<div class=item>{web.poster(lab.poster)}<div><b>{e(lab.title)}</b>{sub}</div></div>"


def _device(name: str | None, kind: str | None) -> str:
    if not name and not kind:
        return "<span class=faint>—</span>"
    return f"{e(name or '')} <span class=faint>{e(web.DEVICE_ICONS.get(kind or '', kind or ''))}</span>"


def _how(ev: PlayEvent) -> str:
    kind = {"cast": "acc", "download": "", "offline": "warn"}.get(ev.purpose, "ok")
    q = f"<span class=s>{e(ev.quality)}</span>" if ev.quality else ""
    return f"{badge(web.PURPOSE_LABELS.get(ev.purpose, ev.purpose), kind)}{q}"


def _watched(ev: PlayEvent) -> str:
    if ev.purpose == "download":
        return "<span class=faint>—</span>"
    frac = ev.position_ms / ev.duration_ms if ev.duration_ms else None
    done = " " + badge("Finished", "ok") if ev.completed else ""
    if (ev.watched_ms or 0) < stats.PLAY_MIN_MS and not ev.completed:
        return (
            f"<span class=faint>Didn't start</span> {web.meter(frac)}"
            if not ev.watched_ms
            else (f"{web.dur(ev.watched_ms)} {web.meter(frac)}")
        )
    return f"{web.dur(ev.watched_ms)} {web.meter(frac)}{done}"


def _events_table(events: list[PlayEvent], lbl, names: dict[int, str], show_user: bool = True) -> str:
    if not events:
        return web.empty("Nothing yet.")
    head = "<th>When</th>" + ("<th>Who</th>" if show_user else "") + "<th>Title</th><th class=sm-hide>Device</th>"
    head += "<th class=sm-hide>How</th>"
    head += "<th>Watched</th>"
    rows = []
    for ev in events:
        who = (
            f"<td class=nw><a href='/admin/users/{ev.user_id}'>{e(names.get(ev.user_id, '?'))}</a></td>"
            if show_user
            else ""
        )
        rows.append(
            f"<tr><td class=nw title='{attr(web.local(ev.started_at).strftime('%Y-%m-%d %H:%M'))}'>"
            f"{web.when(ev.started_at)}</td>{who}<td>{_item_cell(lbl.get(ev.item_id), ev.item_id)}</td>"
            f"<td class='nw sm-hide'>{_device(ev.device_name, ev.device_kind)}</td>"
            f"<td class='sm-hide how'>{_how(ev)}</td>"
            f"<td class=nw>{_watched(ev)}</td></tr>"
        )
    body = "".join(rows)
    return f"<div class=scroll><table class=t><thead><tr>{head}</tr></thead><tbody>{body}</tbody></table></div>"


def _now_playing(events: list[PlayEvent], lbl, names) -> str:
    live = stats.now_playing(events)
    if not live:
        return ""
    rows = "".join(
        f"<div class=liverow><span class=dot aria-hidden=true></span>{web.poster(lbl[ev.item_id].poster)}"
        f"<div style='flex:1;min-width:0'><b>{e(names.get(ev.user_id, '?'))}</b> is watching "
        f"<b>{e(lbl[ev.item_id].title)}</b> <span class=muted>{e(lbl[ev.item_id].sub)}</span>"
        f"<div class='muted' style='font-size:.85rem'>{_device(ev.device_name, ev.device_kind)} · "
        f"{e(web.PURPOSE_LABELS.get(ev.purpose, ''))}{' · ' + e(ev.quality) if ev.quality else ''}</div></div>"
        f"{web.meter(ev.position_ms / ev.duration_ms if ev.duration_ms else None)}</div>"
        for ev in live
        if ev.item_id in lbl
    )
    return f"<section class=panel style='margin-bottom:16px'><h2>Watching now</h2><div class=live>{rows}</div>" + (
        "</section>"
    )


def _delta(now_ms: int, before_ms: int) -> str:
    if not before_ms:
        return "last 7 days"
    pct = round((now_ms - before_ms) / before_ms * 100)
    return f"{'+' if pct >= 0 else '−'}{abs(pct)}% vs previous 7 days"


# ── overview ────────────────────────────────────────────────────────────────
@router.get("")
async def overview(request: Request, admin: Admin = Depends(current_admin), db: AsyncSession = Depends(get_db)):
    now = utcnow()
    all_users = await stats.users(db)
    names = {u.id: u.username for u in all_users}
    events = await stats.events_since(db, now - timedelta(days=31))
    lbl = await stats.labels(db, [ev.item_id for ev in events])
    week = stats.totals(events, now - timedelta(days=7), lbl=lbl)
    prev = stats.totals(events, now - timedelta(days=14), now - timedelta(days=7), lbl=lbl)
    seen = await stats.last_seen(db)
    active = {u for u, t in seen.items() if t >= now - timedelta(days=7)} | week.users
    devices = [s for s in await stats.live_devices(db) if not stats.is_portal(s)]

    days = stats.window_days(30)
    slot = stats.slots(all_users)
    by_user = stats.per_day(events, days, lambda ev: ev.user_id)
    series, others = [], [0] * len(days)
    for u in all_users:
        vals = by_user.get(u.id, [0] * len(days))
        if slot[u.id] == "so":
            others = [a + b for a, b in zip(others, vals, strict=True)]
        else:
            series.append((u.username, slot[u.id], vals))
    if any(others):
        series.append(("Others", "so", others))
    chart = web.usage_chart(days, series, "Hours watched per day, last 30 days, by user")

    recent = [ev for ev in events if ev.purpose == "download" or (ev.watched_ms or 0) >= stats.PLAY_MIN_MS][:10]
    top = stats.top_titles(events, lbl)
    top_rows = "".join(
        f"<tr><td>{_item_cell(t.label, t.group)}</td><td class='muted sm-hide'>"
        f"{e(', '.join(names.get(u, '?') for u in sorted(t.users)))}</td>"
        f"<td class=num>{t.plays}</td><td class=num>{web.dur(t.watched_ms)}</td></tr>"
        for t in top
    )
    top_html = (
        "<div class=scroll><table class=t><thead><tr><th>Title</th><th class=sm-hide>Who</th><th class=num>Plays</th>"
        f"<th class=num>Watched</th></tr></thead><tbody>{top_rows}</tbody></table></div>"
        if top
        else web.empty("Nothing watched in the last 30 days.")
    )

    # library & system
    lib_titles = await db.scalar(select(func.count()).select_from(Title).where(Title.library_added_at.isnot(None)))
    versions = await db.scalar(select(func.count()).select_from(Version).where(Version.status == "ok"))
    jobs = dict(
        (
            await db.execute(
                select(Job.status, func.count()).where(Job.created_at >= now - timedelta(days=1)).group_by(Job.status)
            )
        ).all()
    )
    hidden = await db.scalar(
        select(func.count()).select_from(TitleAvailability).where(TitleAvailability.available.is_(False))
    )
    failed = list(
        (
            await db.execute(
                select(Job)
                .where(Job.status == "failed", Job.created_at >= now - timedelta(days=7))
                .order_by(Job.created_at.desc())
                .limit(5)
            )
        ).scalars()
    )
    flbl = await stats.labels(db, [j.item_id for j in failed])
    kinds: dict[str, int] = {}
    for d in devices:
        kinds[d.device_kind] = kinds.get(d.device_kind, 0) + 1
    failed_html = "".join(
        f"<tr><td>{_item_cell(flbl.get(j.item_id), j.item_id)}</td><td class=muted>{e(j.message or '')}</td>"
        f"<td class=nw>{web.when(j.created_at)}</td></tr>"
        for j in failed
    )
    system = (
        "<dl class=kv>"
        f"<dt>In library</dt><dd>{lib_titles or 0:,} titles · {versions or 0:,} playable files</dd>"
        f"<dt>Hidden from lists</dt><dd>{hidden or 0} new releases with no good version yet</dd>"
        "<dt>Requests, 24 h</dt><dd>"
        + (", ".join(f"{n} {s}" for s, n in sorted(jobs.items())) or "none")
        + "</dd><dt>Signed-in devices</dt><dd>"
        + (", ".join(f"{n} {web.DEVICE_ICONS.get(k, k)}" for k, n in sorted(kinds.items())) or "none")
        + "</dd></dl>"
        + (
            "<h2 style='margin-top:16px'>Failed this week</h2><div class=scroll><table class=t><tbody>"
            f"{failed_html}</tbody></table></div>"
            if failed
            else ""
        )
    )

    all_ms, _plays, first = await stats.all_time(db)
    body = (
        "<h1>Overview</h1>"
        f"<p class=sub>Since {web.when(first) if first else 'today'}: {web.hours(all_ms)} watched in total.</p>"
        + _now_playing(events, lbl, names)
        + web.tiles(
            [
                ("Watched, 7 days", web.hours(week.watched_ms), _delta(week.watched_ms, prev.watched_ms)),
                ("Plays, 7 days", str(week.plays), f"{len(week.titles)} different titles"),
                ("Active people", f"{len(active)} / {len(all_users)}", "used the app in 7 days"),
                ("Downloads, 7 days", str(week.downloads), "to phones"),
                ("Devices", str(len(devices)), "signed in now"),
            ]
        )
        + "<section class=panel><h2>Watching per day <span class=hint><span class=period></span>, by person</span></h2>"
        + chart
        + "</section><div class='grid two' style='margin-top:16px'><section class=panel><h2>Most watched "
        f"<span class=hint>30 days</span></h2>{top_html}</section>"
        f"<section class=panel><h2>Library &amp; system</h2>{system}</section></div>"
        "<section class=panel style='margin-top:16px'><h2>Recent activity"
        f"<a class=more href=/admin/activity>All activity →</a></h2>{_events_table(recent, lbl, names)}</section>"
    )
    return page("Overview", _flash(request) + body, admin, "overview")


# ── users ───────────────────────────────────────────────────────────────────
@router.get("/users")
async def users_page(request: Request, admin: Admin = Depends(current_admin), db: AsyncSession = Depends(get_db)):
    now = utcnow()
    all_users = await stats.users(db)
    seen = await stats.last_seen(db)
    events = await stats.events_since(db, now - timedelta(days=30))
    devices = await stats.live_devices(db)
    prog = await stats.progress_counts(db)
    dev_count: dict[int, int] = {}
    for s in devices:
        if not stats.is_portal(s):
            dev_count[s.user_id] = dev_count.get(s.user_id, 0) + 1
    latest: dict[int, PlayEvent] = {}
    for ev in events:  # newest first
        if stats.is_watch(ev) and (ev.watched_ms or 0) >= stats.PLAY_MIN_MS:
            latest.setdefault(ev.user_id, ev)
    lbl = await stats.labels(db, [ev.item_id for ev in latest.values()])
    rows = []
    for u in all_users:
        mine = [ev for ev in events if ev.user_id == u.id]
        t = stats.totals(mine, now - timedelta(days=30))
        tags = (badge("Admin", "acc") + " " if u.is_admin else "") + (badge("Disabled", "err") if u.disabled else "")
        w, p = prog.get(u.id, (0, 0))
        last = latest.get(u.id)
        last_html = (
            f"{e(lbl[last.item_id].title)} <span class=faint>{web.when(last.started_at)}</span>"
            if last and last.item_id in lbl
            else "<span class=faint>—</span>"
        )
        rows.append(
            f"<tr><td class=nw><a href='/admin/users/{u.id}'><b>{e(u.username)}</b></a> {tags}</td>"
            f"<td class=nw>{web.ago(seen.get(u.id))}</td><td class='num sm-hide'>{dev_count.get(u.id, 0)}</td>"
            f"<td class=num>{web.dur(t.watched_ms)}</td><td class='num sm-hide'>{t.plays}</td>"
            f"<td class='num sm-hide'>{w}</td>"
            f"<td class='num sm-hide'>{p}</td><td>{last_html}</td>"
            f"<td class='nw sm-hide'>{web.when(u.created_at)}</td></tr>"
        )
    table = (
        "<div class=scroll><table class=t><thead><tr><th>User</th><th>Last seen</th>"
        "<th class='num sm-hide'>Devices</th>"
        "<th class=num>Watched, 30 d</th><th class='num sm-hide'>Plays, 30 d</th><th class='num sm-hide'>Finished</th>"
        "<th class='num sm-hide'>In progress</th><th>Last watched</th><th class=sm-hide>Joined</th></tr></thead>"
        f"<tbody>{''.join(rows)}</tbody></table></div>"
    )
    body = (
        "<div class=actions style='justify-content:space-between'><div><h1>Users</h1>"
        f"<p class=sub>{len(all_users)} accounts. Finished and in-progress counts include everything before play "
        "history started.</p></div><a class='btn primary' href=/admin/invites>Invite someone</a></div>"
        f"<section class=panel>{table}</section>"
    )
    return page("Users", _flash(request) + body, admin, "users")


async def _user_or_404(db: AsyncSession, user_id: int) -> User:
    u = await db.get(User, user_id)
    if u is None:
        raise HTTPException(status_code=404, detail="No such user")
    return u


@router.get("/users/{user_id}")
async def user_page(
    request: Request,
    user_id: int = Path(le=MAX_ID),
    admin: Admin = Depends(current_admin),
    db: AsyncSession = Depends(get_db),
):
    u = await _user_or_404(db, user_id)
    now = utcnow()
    all_users = await stats.users(db)
    names = {x.id: x.username for x in all_users}
    events = await stats.events_since(db, now - timedelta(days=31), user_id)
    history, _more = await stats.page_events(db, user_id, None, 0, 25)
    in_progress = await stats.progress_rows(db, user_id, False, 12)
    finished = await stats.progress_rows(db, user_id, True, 20)
    lbl = await stats.labels(db, [ev.item_id for ev in events + history] + [p.item_id for p in in_progress + finished])
    week = stats.totals(events, now - timedelta(days=7), lbl=lbl)
    month = stats.totals(events, now - timedelta(days=30), lbl=lbl)
    all_ms, all_plays, first = await stats.all_time(db, user_id)
    seen = (await stats.last_seen(db)).get(user_id)
    devices = await stats.live_devices(db, user_id)
    plex = await db.scalar(select(func.count()).select_from(TasteSeed).where(TasteSeed.user_id == user_id))
    watchlist = await db.scalar(
        select(func.count()).select_from(WatchlistEntry).where(WatchlistEntry.user_id == user_id)
    )
    jobs = list(
        (
            await db.execute(select(Job).where(Job.user_id == user_id).order_by(Job.created_at.desc()).limit(10))
        ).scalars()
    )
    jlbl = await stats.labels(db, [j.item_id for j in jobs])

    days = stats.window_days(30)
    slot = stats.slots(all_users)[u.id]
    vals = stats.per_day(events, days, lambda _ev: 0).get(0, [0] * len(days))
    chart = web.usage_chart(days, [(u.username, slot, vals)], f"Hours {u.username} watched per day, last 30 days")

    me = u.id == admin.user.id
    tags = (badge("Admin", "acc") + " " if u.is_admin else "") + (badge("Disabled", "err") if u.disabled else "")
    toggle = (
        ""
        if me
        else web.post_button(admin, f"/admin/users/{u.id}/enable", "Enable account", "primary")
        if u.disabled
        else web.post_button(admin, f"/admin/users/{u.id}/disable", "Disable account", "danger")
    )
    actions = (
        f"<div class=actions>{toggle}"
        + (web.post_button(admin, f"/admin/users/{u.id}/signout", "Sign out everywhere") if not me else "")
        + "</div>"
    )

    here = " " + badge("This browser", "acc")
    dev_rows = "".join(
        f"<tr><td>{_device(s.device_name, s.device_kind)}{here if s.id == admin.session.id else ''}"
        f"</td><td class=nw>{web.ago(s.last_seen_at)}</td><td class='nw sm-hide'>{web.when(s.created_at)}</td>"
        "<td class=num>"
        + (
            ""
            if s.id == admin.session.id
            else web.post_button(admin, f"/admin/users/{u.id}/sessions/{s.id}/revoke", "Sign out", "small")
        )
        + "</td></tr>"
        for s in devices
    )
    dev_html = (
        "<div class=scroll><table class=t><thead><tr><th>Device</th><th>Last seen</th>"
        "<th class=sm-hide>Signed in</th><th></th>"
        f"</tr></thead><tbody>{dev_rows}</tbody></table></div>"
        if devices
        else web.empty("Not signed in anywhere.")
    )

    def prog_table(rows, show_meter: bool) -> str:
        if not rows:
            return web.empty("Nothing yet.")
        body = "".join(
            f"<tr><td>{_item_cell(lbl.get(p.item_id), p.item_id)}</td><td class=nw>"
            + (web.meter(p.position_ms / p.duration_ms if p.duration_ms else None) if show_meter else "")
            + (f" {p.play_count}×" if not show_meter and (p.play_count or 0) > 1 else "")
            + f"</td><td class=nw>{web.when(p.updated_at)}</td></tr>"
            for p in rows
        )
        return f"<div class=scroll><table class=t><tbody>{body}</tbody></table></div>"

    job_rows = "".join(
        f"<tr><td>{_item_cell(jlbl.get(j.item_id), j.item_id)}</td><td class=nw>"
        f"{badge(j.status, {'ready': 'ok', 'failed': 'err'}.get(j.status, ''))}"
        f" <span class=faint>{e(j.kind)}</span></td><td class=muted>{e(j.message or '')}</td>"
        f"<td class=nw>{web.when(j.created_at)}</td></tr>"
        for j in jobs
    )

    password_form = (
        ""
        if me
        else (
            f"<form method=post action='/admin/users/{u.id}/password' class='actions pw' style='margin-top:14px'>"
            f"{web.csrf_field(admin)}<input name=password type=password minlength=10 maxlength=1024 required "
            "autocomplete=new-password placeholder='New password (10+ characters)' aria-label='New password'>"
            "<button class=btn type=submit>Set password</button></form>"
        )
    )
    body = (
        f"<p class=sub style='margin-bottom:6px'><a href=/admin/users class=muted>← Users</a></p>"
        f"<div class=actions style='justify-content:space-between;margin-bottom:16px'><div><h1>{e(u.username)} "
        f"{tags}</h1><p class=sub style='margin:0'>Joined {web.when(u.created_at)} · last seen {web.ago(seen)}"
        f"{f' · {plex:,} titles from imported history' if plex else ''} · {watchlist or 0} on watchlist</p></div>"
        f"{actions}</div>"
        + web.tiles(
            [
                ("Watched, 7 days", web.hours(week.watched_ms), f"{week.plays} plays"),
                ("Watched, 30 days", web.hours(month.watched_ms), f"{len(month.titles)} different titles"),
                ("All time", web.hours(all_ms), f"{all_plays} plays since {web.when(first) if first else '—'}"),
                ("Downloads, 30 days", str(month.downloads), ""),
            ]
        )
        + "<section class=panel><h2>Watching per day <span class='hint period'></span></h2>"
        f"{chart}</section>"
        "<div class='grid halves' style='margin-top:16px'>"
        f"<section class=panel><h2>Devices</h2>{dev_html}{password_form}</section>"
        f"<section class=panel><h2>In progress</h2>{prog_table(in_progress, True)}</section></div>"
        f"<section class=panel style='margin-top:16px'><h2>History<a class=more "
        f"href='/admin/activity?user={u.id}'>All of it →</a></h2>"
        f"{_events_table(history, lbl, names, show_user=False)}</section>"
        f"<section class=panel style='margin-top:16px'><h2>Finished <span class=hint>newest first</span></h2>"
        f"{prog_table(finished, False)}</section>"
        + (
            "<section class=panel style='margin-top:16px'><h2>Requests</h2><div class=scroll><table class=t>"
            f"<tbody>{job_rows}</tbody></table></div></section>"
            if jobs
            else ""
        )
    )
    return page(u.username, _flash(request) + body, admin, "users")


@router.post("/users/{user_id}/{action}")
async def user_action(
    action: str,
    request: Request,
    user_id: int = Path(le=MAX_ID),
    csrf: str = Form(default="", max_length=128),
    password: str = Form(default="", max_length=1024),
    admin: Admin = Depends(current_admin),
    db: AsyncSession = Depends(get_db),
):
    web.check_form(request, admin, csrf)
    u = await _user_or_404(db, user_id)
    back = f"/admin/users/{u.id}"
    if u.id == admin.user.id and action in ("disable", "signout", "password"):
        return _back(back, "Use the app to change your own account.", err=True)
    if action == "disable":
        u.disabled = True
        await db.commit()
        await auth_service.revoke_all_sessions(db, u.id)
        auth_service.forget_user_sessions(u.id)
        return _back(back, f"{u.username} is disabled and signed out everywhere.")
    if action == "enable":
        u.disabled = False
        await db.commit()
        auth_service.forget_user_sessions(u.id)
        return _back(back, f"{u.username} can sign in again.")
    if action == "signout":
        n = await auth_service.revoke_all_sessions(db, u.id)
        auth_service.forget_user_sessions(u.id)
        return _back(back, f"Signed out of {n} device{'s' if n != 1 else ''}.")
    if action == "password":
        try:
            await auth_service.set_password(db, u, password)
        except ProblemError as ex:
            return _back(back, ex.detail or ex.title, err=True)
        await db.commit()
        return _back(back, f"Password changed for {u.username}. Their devices stay signed in.")
    raise HTTPException(status_code=404, detail="Unknown action")


@router.post("/users/{user_id}/sessions/{session_id}/revoke")
async def revoke_device(
    session_id: str,
    request: Request,
    user_id: int = Path(le=MAX_ID),
    csrf: str = Form(default="", max_length=128),
    admin: Admin = Depends(current_admin),
    db: AsyncSession = Depends(get_db),
):
    web.check_form(request, admin, csrf)
    s = await db.get(Session, session_id)
    if s is None or s.user_id != user_id or s.revoked_at is not None:
        return _back(f"/admin/users/{user_id}", "That device is already signed out.", err=True)
    await auth_service.revoke_session(db, session_id)
    return _back(f"/admin/users/{user_id}", f"Signed out {s.device_name}.")


# ── activity ────────────────────────────────────────────────────────────────
@router.get("/activity")
async def activity(
    request: Request,
    user: int | None = Query(default=None, ge=0, le=MAX_ID),
    kind: str = Query(default="", max_length=16),
    page_no: int = Query(default=1, ge=1, le=10_000, alias="page"),
    admin: Admin = Depends(current_admin),
    db: AsyncSession = Depends(get_db),
):
    kind = kind if kind in web.PURPOSE_LABELS else ""
    all_users = await stats.users(db)
    names = {u.id: u.username for u in all_users}
    events, more = await stats.page_events(db, user, kind or None, page_no - 1)
    lbl = await stats.labels(db, [ev.item_id for ev in events])
    user_opts = "<option value=''>Everyone</option>" + "".join(
        f"<option value={u.id}{' selected' if u.id == user else ''}>{e(u.username)}</option>" for u in all_users
    )
    kind_opts = "<option value=''>All kinds</option>" + "".join(
        f"<option value={k}{' selected' if k == kind else ''}>{v}</option>" for k, v in web.PURPOSE_LABELS.items()
    )
    filters = (
        "<form class=filters method=get action=/admin/activity>"
        f"<select name=user aria-label=Person>{user_opts}</select>"
        f"<select name=kind aria-label=Kind>{kind_opts}</select>"
        "<button class=btn type=submit>Filter</button></form>"
    )

    def link(p: int) -> str:
        q = [f"page={p}"] + ([f"user={user}"] if user else []) + ([f"kind={kind}"] if kind else [])
        return "/admin/activity?" + "&".join(q)

    pager = (
        "<div class=pager>"
        + (f"<a class=btn href='{attr(link(page_no - 1))}'>← Newer</a>" if page_no > 1 else "<span></span>")
        + f"<span>Page {page_no}</span>"
        + (f"<a class=btn href='{attr(link(page_no + 1))}'>Older →</a>" if more else "<span></span>")
        + "</div>"
    )
    body = (
        "<h1>Activity</h1><p class=sub>Every play, cast and download. Offline viewing shows up when the phone "
        "next goes online. Watched time leaves out skipping.</p>"
        f"{filters}<section class=panel>{_events_table(events, lbl, names, show_user=not user)}{pager}</section>"
    )
    return page("Activity", body, admin, "activity")


# ── invites ─────────────────────────────────────────────────────────────────
def _join_link(code: str) -> str:
    return f"{get_settings().public_base_url.rstrip('/')}/join?code={code}"


@router.get("/invites")
async def invites(request: Request, admin: Admin = Depends(current_admin), db: AsyncSession = Depends(get_db)):
    names = {u.id: u.username for u in await stats.users(db)}
    rows = list((await db.execute(select(Invite).order_by(Invite.created_at.desc()).limit(50))).scalars())
    now = utcnow()

    def state(i: Invite) -> str:
        if i.used_by is not None:
            who = names.get(i.used_by, "?")
            return f"{badge('Used', 'ok')} by <a href='/admin/users/{i.used_by}'>{e(who)}</a> {web.when(i.used_at)}"
        if i.expires_at <= now:
            return badge("Expired")
        return f"{badge('Open', 'acc')} <span class=faint>until {web.when(i.expires_at)}</span>"

    body_rows = "".join(
        f"<tr><td class='nw code'>{e(i.code)}</td><td>{state(i)}</td>"
        f"<td class='nw sm-hide'>{e(names.get(i.created_by, '—'))} "
        f"<span class=faint>{web.when(i.created_at)}</span></td>"
        "<td class=num>"
        + (
            web.post_button(admin, f"/admin/invites/{i.code}/delete", "Cancel", "small")
            if i.used_by is None and i.expires_at > now
            else ""
        )
        + "</td></tr>"
        for i in rows
    )
    table = (
        "<div class=scroll><table class=t><thead><tr><th>Code</th><th>Status</th><th class=sm-hide>Created</th>"
        f"<th></th></tr></thead><tbody>{body_rows}</tbody></table></div>"
        if rows
        else web.empty("No invites yet.")
    )
    new_code = request.query_params.get("code", "")
    base = display_address()
    shown = (
        "<div class='panel' style='margin-bottom:16px;border-color:var(--accent)'><h2>New invite</h2>"
        f"<p class=code style='font-size:1.6rem;margin:0 0 8px'>{e(new_code[:20])}</p>"
        "<p class=muted style='margin:0'>Send them this link to create their account in the browser:</p>"
        f"<p class=code style='margin:6px 0 8px;user-select:all'>{e(_join_link(new_code[:20]))}</p>"
        f"<p class=muted style='margin:0'>Or they install an app from <b>{e(base)}/get</b>, enter the server address "
        f"<b>{e(base)}</b>, choose <b>Register</b> "
        "(<b>I have an invite</b> on Windows) and enter the code.</p></div>"
        if new_code
        else ""
    )
    form = (
        f"<form method=post action=/admin/invites class=actions>{web.csrf_field(admin)}"
        "<label for=days style='margin:0'>Valid for</label><select id=days name=days>"
        "<option value=1>1 day</option><option value=7 selected>7 days</option><option value=30>30 days</option>"
        "</select><button class='btn primary' type=submit>Create invite</button></form>"
    )
    body = (
        "<h1>Invites</h1><p class=sub>Each code creates one account.</p>"
        f"{_flash(request)}{shown}<section class=panel style='margin-bottom:16px'>{form}</section>"
        f"<section class=panel>{table}</section>"
    )
    return page("Invites", body, admin, "invites")


@router.post("/invites")
async def create_invite(
    request: Request,
    csrf: str = Form(default="", max_length=128),
    days: int = Form(default=7, ge=1, le=365),
    admin: Admin = Depends(current_admin),
    db: AsyncSession = Depends(get_db),
):
    web.check_form(request, admin, csrf)
    inv = await auth_service.create_invite(db, admin.user.id, days)
    return RedirectResponse(f"/admin/invites?code={inv.code}", status_code=303)


@router.post("/invites/{code}/delete")
async def delete_invite(
    code: str,
    request: Request,
    csrf: str = Form(default="", max_length=128),
    admin: Admin = Depends(current_admin),
    db: AsyncSession = Depends(get_db),
):
    web.check_form(request, admin, csrf)
    inv = await db.get(Invite, code)
    if inv is None or inv.used_by is not None:
        return _back("/admin/invites", "That invite can't be cancelled.", err=True)
    await db.delete(inv)
    await db.commit()
    return _back("/admin/invites", f"Invite {code} cancelled.")
