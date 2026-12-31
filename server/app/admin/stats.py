"""Read-only queries for the admin portal. Volumes are small (a handful of users), so most aggregation is in Python."""

from collections import defaultdict
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta

from sqlalchemy import func, or_, select, tuple_
from sqlalchemy.ext.asyncio import AsyncSession

from app.admin import web
from app.ids import parse_item_id
from app.models import Episode, Progress, Session, Title, User, utcnow
from app.playback.finish import MAX_MS
from app.playback.models import PlayEvent

LIVE_SECONDS = 90  # a playing app reports every 10 s
PLAY_MIN_MS = 60_000  # shorter sessions are "didn't start" / browsing


@dataclass(slots=True)
class Label:
    title: str
    sub: str = ""
    poster: str | None = None
    group: str = ""  # m603 / s1399: the movie or show, for "most watched"


async def labels(db: AsyncSession, item_ids) -> dict[str, Label]:
    parsed = {}
    for raw in set(item_ids):
        try:
            parsed[raw] = parse_item_id(raw)
        except ValueError:
            continue
    movies = {p.tmdb_id for p in parsed.values() if p.kind == "movie"}
    shows = {p.tmdb_id for p in parsed.values() if p.kind != "movie"}
    titles: dict[tuple[str, int], Title] = {}
    for kind, ids in (("movie", movies), ("show", shows)):
        if ids:
            rows = await db.execute(select(Title).where(Title.kind == kind, Title.tmdb_id.in_(ids)))
            titles.update({(kind, t.tmdb_id): t for t in rows.scalars()})
    eps: dict[tuple[int, int, int], Episode] = {}
    keys = [
        (titles[("show", p.tmdb_id)].id, p.season, p.episode)
        for p in parsed.values()
        if p.kind == "episode" and ("show", p.tmdb_id) in titles
    ]
    for i in range(0, len(keys), 300):
        rows = await db.execute(
            select(Episode).where(tuple_(Episode.title_id, Episode.season, Episode.number).in_(keys[i : i + 300]))
        )
        eps.update({(x.title_id, x.season, x.number): x for x in rows.scalars()})
    out = {}
    for raw, p in parsed.items():
        t = titles.get(("movie" if p.kind == "movie" else "show", p.tmdb_id))
        name = t.title if t else raw
        img = f"{web.POSTER}{t.poster_path}" if t and t.poster_path else None
        group = f"m{p.tmdb_id}" if p.kind == "movie" else f"s{p.tmdb_id}"
        if p.kind == "movie":
            out[raw] = Label(name, str(t.year) if t and t.year else "", img, group)
        elif p.kind == "episode":
            ep = eps.get((t.id, p.season, p.episode)) if t else None
            sub = f"S{p.season} · E{p.episode}" + (f" · {ep.name}" if ep and ep.name else "")
            out[raw] = Label(name, sub, img, group)
        else:
            out[raw] = Label(name, f"Season {p.season}" if p.kind == "season" else "", img, group)
    return out


# ── users & colours ─────────────────────────────────────────────────────────
async def users(db: AsyncSession) -> list[User]:
    return list((await db.execute(select(User).order_by(User.id))).scalars())


def slots(all_users: list[User]) -> dict[int, str]:
    """Chart colour per user, fixed by account order (never by rank). Past the 4th, users share 'Others'."""
    n = len(all_users)
    named = web.SERIES if n <= web.SERIES else web.SERIES - 1
    return {u.id: (f"s{i + 1}" if i < named else "so") for i, u in enumerate(all_users)}


def is_portal(s: Session) -> bool:
    """A sign-in to this portal rather than to an app or the web app: doesn't count as using ftbtv."""
    return s.device_kind == "web" and s.device_name == web.DEVICE_NAME


async def last_seen(db: AsyncSession) -> dict[int, datetime]:
    q = select(Session.user_id, func.max(Session.last_seen_at)).where(
        or_(Session.device_kind != "web", Session.device_name != web.DEVICE_NAME)  # not is_portal
    )
    return dict((await db.execute(q.group_by(Session.user_id))).all())


async def live_devices(db: AsyncSession, user_id: int | None = None) -> list[Session]:
    q = select(Session).where(Session.revoked_at.is_(None), Session.expires_at > utcnow())
    if user_id is not None:
        q = q.where(Session.user_id == user_id)
    return list((await db.execute(q.order_by(Session.last_seen_at.desc()))).scalars())


# ── play events ─────────────────────────────────────────────────────────────
async def events_since(db: AsyncSession, since: datetime, user_id: int | None = None) -> list[PlayEvent]:
    q = select(PlayEvent).where(PlayEvent.started_at >= since)
    if user_id is not None:
        q = q.where(PlayEvent.user_id == user_id)
    return list((await db.execute(q.order_by(PlayEvent.started_at.desc()))).scalars())


def watched_ms(ev: PlayEvent) -> int:
    """Clamped, so one absurd stored value can't distort the totals or the chart."""
    return max(0, min(ev.watched_ms or 0, MAX_MS))


def is_watch(ev: PlayEvent) -> bool:
    return ev.purpose != "download"


def window_days(n: int) -> list[date]:
    t = web.today()
    return [t - timedelta(days=n - 1 - i) for i in range(n)]


def per_day(events: list[PlayEvent], days: list[date], key) -> dict:
    """{key(ev): [watched ms per day]} by local start date."""
    index = {d: i for i, d in enumerate(days)}
    out: dict = defaultdict(lambda: [0] * len(days))
    for ev in events:
        if not is_watch(ev):
            continue
        i = index.get(web.local(ev.started_at).date())
        if i is not None:
            out[key(ev)][i] += watched_ms(ev)
    return out


@dataclass(slots=True)
class Totals:
    watched_ms: int = 0
    plays: int = 0
    downloads: int = 0
    titles: set = field(default_factory=set)
    users: set = field(default_factory=set)


def totals(events: list[PlayEvent], since: datetime, until: datetime | None = None, lbl=None) -> Totals:
    t = Totals()
    for ev in events:
        if ev.started_at < since or (until is not None and ev.started_at >= until):
            continue
        if ev.purpose == "download":
            t.downloads += 1
            t.users.add(ev.user_id)
            continue
        t.watched_ms += watched_ms(ev)
        if watched_ms(ev) >= PLAY_MIN_MS:
            t.plays += 1
            t.users.add(ev.user_id)
            t.titles.add(lbl[ev.item_id].group if lbl and ev.item_id in lbl else ev.item_id.split(":")[0])
    return t


def now_playing(events: list[PlayEvent]) -> list[PlayEvent]:
    cutoff = utcnow() - timedelta(seconds=LIVE_SECONDS)
    return [ev for ev in events if is_watch(ev) and ev.last_at >= cutoff and not ev.completed]


@dataclass(slots=True)
class TopTitle:
    group: str
    label: Label
    watched_ms: int = 0
    plays: int = 0
    users: set = field(default_factory=set)


def top_titles(events: list[PlayEvent], lbl: dict[str, Label], limit: int = 8) -> list[TopTitle]:
    agg: dict[str, TopTitle] = {}
    for ev in events:
        if not is_watch(ev) or watched_ms(ev) < PLAY_MIN_MS:
            continue
        lab = lbl.get(ev.item_id) or Label(ev.item_id, group=ev.item_id)
        top = agg.setdefault(lab.group, TopTitle(lab.group, Label(lab.title, poster=lab.poster)))
        top.watched_ms += watched_ms(ev)
        top.plays += 1
        top.users.add(ev.user_id)
    return sorted(agg.values(), key=lambda x: -x.watched_ms)[:limit]


async def page_events(
    db: AsyncSession, user_id: int | None, purpose: str | None, page: int, per_page: int = 50
) -> tuple[list[PlayEvent], bool]:
    q = select(PlayEvent)
    if user_id is not None:
        q = q.where(PlayEvent.user_id == user_id)
    if purpose:
        q = q.where(PlayEvent.purpose == purpose)
    rows = list(
        (
            await db.execute(q.order_by(PlayEvent.started_at.desc()).offset(page * per_page).limit(per_page + 1))
        ).scalars()
    )
    return rows[:per_page], len(rows) > per_page


async def all_time(db: AsyncSession, user_id: int | None = None) -> tuple[int, int, datetime | None]:
    """(watched ms, plays ≥ 1 min, first event) across all history."""
    q = select(
        func.coalesce(func.sum(func.min(PlayEvent.watched_ms, MAX_MS)), 0),
        func.count().filter(PlayEvent.watched_ms >= PLAY_MIN_MS),
        func.min(PlayEvent.started_at),
    ).where(PlayEvent.purpose != "download")
    if user_id is not None:
        q = q.where(PlayEvent.user_id == user_id)
    ms, plays, first = (await db.execute(q)).one()
    return int(ms or 0), int(plays or 0), first


# ── progress (state before play history existed, too) ───────────────────────
async def progress_counts(db: AsyncSession) -> dict[int, tuple[int, int]]:
    """{user_id: (watched items, in progress items)}"""
    rows = await db.execute(
        select(
            Progress.user_id,
            func.count().filter(Progress.watched.is_(True)),
            func.count().filter(Progress.watched.is_(False), Progress.position_ms > 0),
        ).group_by(Progress.user_id)
    )
    return {u: (int(w), int(p)) for u, w, p in rows.all()}


async def progress_rows(db: AsyncSession, user_id: int, watched: bool, limit: int) -> list[Progress]:
    q = select(Progress).where(Progress.user_id == user_id, Progress.watched.is_(watched))
    if not watched:
        q = q.where(Progress.position_ms > 0)
    return list((await db.execute(q.order_by(Progress.updated_at.desc()).limit(limit))).scalars())
