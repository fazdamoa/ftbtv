"""Response builders for the catalog routes: item detail, season listing, home, TMDB lists."""

import asyncio
import logging
from datetime import UTC, datetime, timedelta
from typing import Literal

from pydantic import Field
from sqlalchemy import or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.acquisition import availability
from app.catalog import ratings, recs, reviews, tmdb_map
from app.catalog import service as svc
from app.clients.tmdb import get_tmdb, image_url, tmdb_problem
from app.config import get_settings
from app.deps import ProblemError
from app.ids import ItemId, episode_id, parse_item_id
from app.models import Dismissal, Follow, Progress, Season, Title, User, WatchlistEntry, utcnow
from app.schemas import ApiModel, Card, EpisodeOut, ItemDetail, Person, ProgressOut, SeasonSummary

log = logging.getLogger("ftbtv.catalog")

TMDB_MAX_PAGE = 500
LIST_TTL = timedelta(hours=3)
TRENDING_TTL = timedelta(hours=1)
IMAGES_TTL = timedelta(days=7)


# ── response models (endpoint-specific) ──────────────────────────────────────
class Row(ApiModel):
    id: str
    title: str
    style: Literal["poster", "landscape"]
    items: list[Card]
    browse: str | None = None


class HomeOut(ApiModel):
    hero: list[Card] = Field(default_factory=list)
    rows: list[Row] = Field(default_factory=list)


class Genre(ApiModel):
    id: int
    name: str


class GenresOut(ApiModel):
    movie: list[Genre]
    show: list[Genre]


class SeasonDetail(SeasonSummary):
    overview: str | None = None


class SeasonOut(ApiModel):
    season: SeasonDetail
    episodes: list[EpisodeOut]


# ── TMDB pass-through lists ──────────────────────────────────────────────────
async def tmdb_cards(
    path: str, default_kind: str, *, ttl: timedelta = LIST_TTL, keep=None, **params
) -> tuple[list[Card], int]:
    """One page of a TMDB list as Cards (not enriched, not persisted) + total pages (capped at 500).
    `keep(raw_result) -> bool` drops results first (lists TMDB can't filter, e.g. trending TV)."""
    try:
        body = await get_tmdb().get(path, ttl=ttl, **params)
    except Exception as e:  # noqa: BLE001  (TmdbError / httpx / DB cache)
        log.warning("TMDB list %s failed: %s", path, type(e).__name__)
        raise tmdb_problem(e) from None
    total = min(int(body.get("total_pages") or 1), TMDB_MAX_PAGE)
    results = [r for r in body.get("results") or [] if keep is None or keep(r)]
    return tmdb_map.cards_from_results(results, default_kind), total


# TV lists on TMDB are worldwide (no region filter), so popular/trending fill up with daily soaps, news and talk
# shows from everywhere. Keep TV to the configured original languages and drop those genres.
TV_NOISE_GENRES = (10763, 10764, 10766, 10767)  # News, Reality, Soap, Talk
KIDS_MOVIE_GENRE = 10751  # Family
KIDS_TV_GENRE = 10762  # Kids


def _tv_languages() -> list[str]:
    return [x.strip() for x in get_settings().tv_languages.split(",") if x.strip()]


# The Family genre also holds films that aren't for small children, so the kids row is limited to the age ratings that
# roughly mean "all ages" or "parental guidance". TMDB lists each country's ratings at /certification/movie/list. They
# are named one by one because "certification.lte" would let unrated ("NR") films in. Countries not listed here (too
# few films rated on TMDB to fill the row) use the US ratings, which most films have.
KIDS_CERTIFICATIONS = {
    "US": "G|PG",
    "GB": "U|PG",
    "IE": "G|PG",
    "CA": "E|G|PG",
    "AU": "G|PG",
    "NZ": "G|PG",
    "SG": "G|PG",
    "DE": "0|6",
    "AT": "AA|6|8",
    "CH": "0|6|8",
    "NL": "AL|6|9",
    "BE": "AL|6|9",
    "FR": "TP",
    "IT": "T|6+",
    "ES": "A|Ai|7|7i",
    "PT": "Públicos|M/3|M/6",
    "DK": "A|7",
    "SE": "Btl|7",
    "NO": "A|6|9",
    "FI": "S|K-7",
    "PL": "AL|7",
    "CZ": "U",
    "SK": "U|7",
    "HU": "KN|6",
    "RO": "AP",
    "BR": "L|10",
    "MX": "AA|A",
    "JP": "G",
    "KR": "ALL",
}


def kids_certification(region: str) -> dict:
    """/discover/movie params: only films rated suitable for children in `region` (else by the US ratings)."""
    country = region if region in KIDS_CERTIFICATIONS else "US"
    return {"certification_country": country, "certification": KIDS_CERTIFICATIONS[country]}


ANIMATION_GENRE = 16
ANIME_LANGUAGES = {"ja", "zh", "ko"}


def is_anime(r: dict) -> bool:
    """Japanese/Chinese/Korean animation (a min-result or raw TMDB result)."""
    genres = r.get("genre_ids") if "genre_ids" in r else r.get("genres")
    lang = r.get("original_language") if "original_language" in r else r.get("lang")
    return ANIMATION_GENRE in (genres or []) and lang in ANIME_LANGUAGES


def movie_keep(r: dict) -> bool:
    """Grown-up movie lists: no anime (kids rows keep it)."""
    return not is_anime(r)


def tv_keep(r: dict) -> bool:
    langs = _tv_languages()
    if langs and r.get("original_language") not in langs:
        return False
    return not set(r.get("genre_ids") or []) & set(TV_NOISE_GENRES)


def _tv_discover(params: dict) -> dict:
    out = {**params, "without_genres": ",".join(map(str, TV_NOISE_GENRES))}
    if langs := _tv_languages():
        out["with_original_language"] = "|".join(langs)
    return out


BROWSE_SORTS = ("popular", "trending", "topRated", "topRatedRecent", "new")
RECENT_YEARS = 5
# Enough votes that a handful of 10/10s can't top the list (recent titles have fewer votes than classics).
RECENT_MIN_VOTES = {"movie": 500, "tv": 200}


def browse_query(kind: str, sort: str, genre: int | None, page: int) -> tuple[str, dict, timedelta, object]:
    """Map /v1/browse params to a TMDB request.
    Without a genre: the curated TMDB lists (popular, trending/day, top_rated) and discover for `new`.
    With a genre: TMDB has no genre filter on lists, so everything goes through /discover; `trending`
    then means "popular in this genre". TV goes through /discover (language + no news/soap/talk/reality) except
    trending, which is filtered after the fact. Returns (path, params, ttl, keep)."""
    tk = "movie" if kind == "movie" else "tv"
    date_field = "primary_release_date" if tk == "movie" else "first_air_date"
    region = {"region": get_settings().tmdb_region} if tk == "movie" else {}
    today = datetime.now(UTC).date()
    if genre is None and sort == "trending":
        return f"/trending/{tk}/day", {"page": page}, TRENDING_TTL, (tv_keep if tk == "tv" else movie_keep)
    if tk == "movie" and genre is None and sort == "popular":
        return "/movie/popular", {"page": page, **region}, LIST_TTL, movie_keep
    if tk == "movie" and genre is None and sort == "topRated":
        return "/movie/top_rated", {"page": page, **region}, LIST_TTL, movie_keep
    params: dict = {"page": page, "include_adult": "false", "sort_by": "popularity.desc"}
    if genre is not None:
        params["with_genres"] = str(genre)
    if sort == "topRated":
        params["sort_by"] = "vote_average.desc"
        params["vote_count.gte"] = 300 if tk == "movie" else 150
    elif sort == "topRatedRecent":  # "Top rated new …": released in the last RECENT_YEARS years
        params["sort_by"] = "vote_average.desc"
        params["vote_count.gte"] = RECENT_MIN_VOTES[tk]
        params[f"{date_field}.gte"] = today.replace(year=today.year - RECENT_YEARS, day=min(today.day, 28)).isoformat()
        params[f"{date_field}.lte"] = today.isoformat()
    elif sort == "new":
        params[f"{date_field}.gte"] = (today - timedelta(days=120)).isoformat()
        params[f"{date_field}.lte"] = today.isoformat()
        params["vote_count.gte"] = 5
    elif tk == "tv" and genre is None and sort != "topRatedRecent":
        params["vote_count.gte"] = 50  # popular: drops one-off local programmes
    if genre == KIDS_MOVIE_GENRE and tk == "movie":
        params.update(kids_certification(get_settings().tmdb_region))
    if tk == "tv":
        return "/discover/tv", _tv_discover(params), LIST_TTL, None
    # Movie discover lists drop anime too, except when browsing a genre (e.g. Animation, Family) on purpose.
    return "/discover/movie", params, LIST_TTL, (movie_keep if genre is None else None)


# ── detail ───────────────────────────────────────────────────────────────────
def _people(t: Title) -> list[Person]:
    return [
        Person(
            id=f"p{c['id']}" if c.get("id") else None,
            name=c["name"],
            character=c.get("character"),
            image=image_url(c.get("profile"), "profile"),
        )
        for c in ((t.extra or {}).get("cast") or [])[:20]
        if c.get("name")
    ]


def _similar(t: Title) -> list[Card]:
    return [tmdb_map.card_from_min(m) for m in ((t.extra or {}).get("similar") or [])[:20]]


def _genre_names(t: Title) -> list[str]:
    return [g["name"] for g in t.genres or [] if g.get("name")]


async def watched_counts(db: AsyncSession, user_id: int, show_tmdb: int) -> dict[int, int]:
    counts: dict[int, int] = {}
    for i, p in await svc.show_progress(db, user_id, show_tmdb):
        if p.watched:
            counts[i.season] = counts.get(i.season, 0) + 1
    return counts


def season_summary(show: Title, s: Season, watched: int) -> SeasonSummary:
    return SeasonSummary(
        id=f"s{show.tmdb_id}:{s.number}",
        number=s.number,
        name=s.name or ("Specials" if s.number == 0 else f"Season {s.number}"),
        episode_count=s.episode_count or 0,
        air_date=s.air_date,
        poster=image_url(s.poster_path or show.poster_path, "poster"),
        watched_count=watched,
        rating=((show.extra or {}).get("seasonRatings") or {}).get(str(s.number)),
    )


def all_watched(show: Title, seasons: list[SeasonSummary]) -> bool:
    """Every aired episode (specials aside) is watched: the show counts as watched and can be unmarked."""
    last = (show.extra or {}).get("lastEpisode") or {}
    last_season, last_episode = last.get("season") or 0, last.get("episode") or 0
    aired = [
        (s.watched_count, min(s.episode_count, last_episode) if s.number == last_season else s.episode_count)
        for s in seasons
        if 1 <= s.number <= last_season
    ]
    return bool(aired) and all(watched >= count for watched, count in aired)


async def _pick_reason(db: AsyncSession, user_id: int, item_id: str) -> str | None:
    from app.picks import service as picks

    return await picks.reason_for(db, user_id, item_id)


async def item_detail(db: AsyncSession, user_id: int, item: ItemId) -> ItemDetail:
    if item.kind == "season":
        raise ProblemError(
            404, "not_found", "Seasons have no detail", f"Use /v1/items/s{item.tmdb_id}/seasons/{item.season}"
        )
    if item.kind == "show":
        t = await svc.get_title(db, "show", item.tmdb_id)
        if t is None or not svc.title_fresh(t):
            # Cold: fetch the show and season 1 (needed for nextUp) concurrently.
            await svc.prefetch([svc.fetch_title_body("show", item.tmdb_id), svc.fetch_season_body(item.tmdb_id, 1)])
    if item.kind == "episode":
        ep = await svc.ensure_episode(db, item)
        t = await svc.get_title(db, "show", item.tmdb_id)
        base = svc.episode_card(t, ep)
    else:
        t = await svc.ensure_title(db, item)
        ep = None
        base = svc.title_card(t)

    # Start the MDBList lookup now (HTTP only, bounded wait); TMDB reviews run meanwhile
    ratings_task = asyncio.ensure_future(ratings.lookup(t))
    try:
        reviews_out = await reviews.reviews_for(db, t) if ep is None else []
    finally:
        ratings_out, ratings_entry = await ratings_task
    ratings.apply(t, ratings_entry)

    similar = _similar(t)
    next_card: Card | None = None
    seasons = None
    followed = None
    show_progress = None
    if item.kind == "show":
        await svc.ensure_ratings(db, t)
        nu = await svc.next_up(db, user_id, item)
        counts = await watched_counts(db, user_id, t.tmdb_id)
        seasons = [season_summary(t, s, counts.get(s.number, 0)) for s in await svc.get_seasons(db, t)]
        followed = (
            await db.execute(select(Follow).where(Follow.user_id == user_id, Follow.title_id == t.id))
        ).scalar_one_or_none() is not None
        if all_watched(t, seasons):
            last_at = max(p.updated_at for _, p in await svc.show_progress(db, user_id, t.tmdb_id) if p.watched)
            show_progress = ProgressOut(
                position_ms=0, duration_ms=0, watched=True, percent=100.0, updated_at=svc.iso(last_at)
            )
    elif item.kind == "episode":
        nu = await svc.next_episode(db, item)
    else:
        nu = None
    if nu is not None:
        nep = await svc.ensure_episode(db, nu)
        next_card = svc.episode_card(t, nep)
    await svc.enrich_cards(db, user_id, [base, *similar, next_card])

    common = {
        **base.model_dump(),
        "original_title": t.original_title if ep is None else None,
        "tagline": t.tagline if ep is None else None,
        "genres": _genre_names(t),
        "content_rating": t.content_rating,
        "cast": _people(t),
        "similar": similar,
        "next_up": next_card,
        "ratings": ratings_out,
        "reviews": reviews_out,
        "pick_reason": await _pick_reason(db, user_id, base.id) if ep is None else None,
    }
    if ep is not None:
        return ItemDetail(
            **common,
            runtime_min=ep.runtime_min or t.runtime_min,
            release_date=ep.air_date,
            show_id=f"s{t.tmdb_id}",
            season_number=ep.season,
            episode_number=ep.number,
        )
    return ItemDetail(
        **common,
        runtime_min=t.runtime_min,
        release_date=t.release_date,
        status=t.status,
        trailer_youtube_key=(t.extra or {}).get("trailer"),
        seasons=seasons,
        followed=followed,
    ).model_copy(update={"progress": show_progress or base.progress})


async def season_detail(db: AsyncSession, user_id: int, show_item: ItemId, number: int) -> SeasonOut:
    if show_item.kind != "show":
        raise ProblemError(404, "not_found", "Not a show", str(show_item))
    show = await svc.get_title(db, "show", show_item.tmdb_id)
    if show is None or not svc.title_fresh(show) or not svc.season_fresh(show, number):
        await svc.prefetch(
            [svc.fetch_title_body("show", show_item.tmdb_id), svc.fetch_season_body(show_item.tmdb_id, number)]
        )
    show = await svc.ensure_title(db, show_item)
    eps = await svc.ensure_season_episodes(db, show, number)
    await svc.ensure_ratings(db, show, number)
    episode_ratings = ((show.extra or {}).get("episodeRatings") or {}).get(str(number)) or {}
    srow = (
        await db.execute(select(Season).where(Season.title_id == show.id, Season.number == number))
    ).scalar_one_or_none()
    if srow is None:
        raise ProblemError(404, "not_found", "Season not found", f"{show_item}:{number}")
    ids = [episode_id(show.tmdb_id, e.season, e.number) for e in eps]
    prog = await svc.progress_map(db, user_id, ids)
    lib = await svc.library_flags(db, ids)
    watched = sum(1 for p in prog.values() if p.watched)
    summary = season_summary(show, srow, watched)
    episodes = []
    for e, eid in zip(eps, ids, strict=True):
        imgs = svc.title_images(show)
        imgs.still = image_url(e.still_path, "still")
        imgs.poster = None
        imgs.logo = None
        episodes.append(
            EpisodeOut(
                id=eid,
                number=e.number,
                title=e.name or f"Episode {e.number}",
                overview=e.overview,
                air_date=e.air_date,
                aired=tmdb_map.aired(e.air_date),
                runtime_min=e.runtime_min,
                images=imgs,
                progress=svc.progress_out(prog.get(eid)),
                in_library=eid in lib,
                rating=episode_ratings.get(str(e.number)),
            )
        )
    return SeasonOut(season=SeasonDetail(**summary.model_dump(), overview=srow.overview), episodes=episodes)


# ── home ─────────────────────────────────────────────────────────────────────
ROW_LIMIT = 20
HERO_MAX = 8
HERO_PERSONAL_MAX = 4

# (row id, title, kind, sort, genre, browse link); each row is the first page of the matching /v1/browse list.
TMDB_ROWS = [
    ("trendingMovies", "Trending movies", "movie", "trending", None, "/v1/browse/movie?sort=trending"),
    ("trendingShows", "Trending shows", "show", "trending", None, "/v1/browse/show?sort=trending"),
    ("popularMovies", "Popular movies", "movie", "popular", None, "/v1/browse/movie?sort=popular"),
    ("popularShows", "Popular shows", "show", "popular", None, "/v1/browse/show?sort=popular"),
    (
        "kidsMovies",
        "Kids & family movies",
        "movie",
        "popular",
        KIDS_MOVIE_GENRE,
        f"/v1/browse/movie?genre={KIDS_MOVIE_GENRE}",
    ),
    ("kidsShows", "Kids shows", "show", "popular", KIDS_TV_GENRE, f"/v1/browse/show?genre={KIDS_TV_GENRE}"),
    ("topRatedMovies", "Top rated new movies", "movie", "topRatedRecent", None, "/v1/browse/movie?sort=topRatedRecent"),
    ("topRatedShows", "Top rated new shows", "show", "topRatedRecent", None, "/v1/browse/show?sort=topRatedRecent"),
]


HOME_LIST_PAGES = 2  # Home leaves out what you've seen, so take two pages to keep the rows full


async def _row_list(kind: str, sort: str, genre: int | None) -> tuple[list[Card], int]:
    async def page(n: int):
        path, params, ttl, keep = browse_query(kind, sort, genre, n)
        return await tmdb_cards(path, "movie" if kind == "movie" else "tv", ttl=ttl, keep=keep, **params)

    first, *more = await asyncio.gather(*(page(n) for n in range(1, HOME_LIST_PAGES + 1)), return_exceptions=True)
    if isinstance(first, BaseException):
        raise first
    cards, total = first
    ids = {c.id for c in cards}
    for extra in more:
        if not isinstance(extra, BaseException):
            for c in extra[0]:
                if c.id not in ids:
                    ids.add(c.id)
                    cards.append(c)
    return cards, total


async def dismissed(db: AsyncSession, user_id: int) -> dict[str, datetime]:
    """{m603 / s1396: when it was taken off Continue watching / Next up}."""
    q = select(Dismissal.item_id, Dismissal.dismissed_at).where(Dismissal.user_id == user_id)
    return dict((await db.execute(q)).all())


def _is_dismissed(gone: dict[str, datetime], i: ItemId, at: datetime) -> bool:
    """Still off the row unless watched again since."""
    key = f"m{i.tmdb_id}" if i.kind == "movie" else f"s{i.tmdb_id}"
    return key in gone and at <= gone[key]


async def _continue_ids(db: AsyncSession, user_id: int, gone: dict[str, datetime] | None = None) -> list[str]:
    stmt = (
        select(Progress.item_id, Progress.updated_at)
        .where(Progress.user_id == user_id, Progress.watched.is_(False), Progress.position_ms > 0)
        .order_by(Progress.updated_at.desc())
        .limit(ROW_LIMIT * 3)
    )
    out = []
    for raw, at in (await db.execute(stmt)).all():
        try:
            i = parse_item_id(raw)
        except ValueError:
            continue
        if i.kind in ("movie", "episode") and not _is_dismissed(gone or {}, i, at):
            out.append(raw)
    return out[:ROW_LIMIT]


async def _next_up_ids(
    db: AsyncSession, user_id: int, exclude: set[str], gone: dict[str, datetime] | None = None
) -> list[str]:
    """For shows with watched episodes (most recently active first): the next aired episode after the
    furthest watched one, if not already in Continue."""
    stmt = (
        select(Progress.item_id, Progress.updated_at)
        .where(Progress.user_id == user_id, Progress.watched.is_(True), Progress.item_id >= "s", Progress.item_id < "t")
        .order_by(Progress.updated_at.desc())
    )
    furthest: dict[int, tuple[int, int]] = {}
    last_at: dict[int, datetime] = {}
    stopped: set[int] = set()
    order: list[int] = []
    for raw, at in (await db.execute(stmt)).all():
        try:
            i = parse_item_id(raw)
        except ValueError:
            continue
        if i.kind != "episode" or i.season < 1:
            continue
        if i.tmdb_id in stopped:
            continue
        if i.tmdb_id not in furthest and _is_dismissed(gone or {}, i, at):
            stopped.add(i.tmdb_id)  # rows are newest first: nothing watched since "stop watching"
            continue
        if i.tmdb_id not in furthest:
            order.append(i.tmdb_id)
            furthest[i.tmdb_id] = (i.season, i.episode)
            last_at[i.tmdb_id] = at
        else:
            furthest[i.tmdb_id] = max(furthest[i.tmdb_id], (i.season, i.episode))
    order = order[: ROW_LIMIT + 10]
    if not order:
        return []
    # Warm TMDB data concurrently: shows first, then the seasons we'll look at.
    titles = {
        t.tmdb_id: t
        for t in (await db.execute(select(Title).where(Title.kind == "show", Title.tmdb_id.in_(order)))).scalars()
    }
    await svc.prefetch(
        svc.fetch_title_body("show", tid) for tid in order if tid not in titles or not svc.title_fresh(titles[tid])
    )
    shows: dict[int, Title] = {}
    for tid in order:
        try:
            shows[tid] = await svc.ensure_title(db, ItemId("show", tid))
        except ProblemError:
            continue
    season_fetches = []
    for tid, show in shows.items():
        s = furthest[tid][0]
        for n in (s, s + 1):
            if not svc.season_fresh(show, n) and (
                n == s or any(x.number == n for x in await svc.get_seasons(db, show))
            ):
                season_fetches.append(svc.fetch_season_body(tid, n))
    await svc.prefetch(season_fetches)

    out = []
    for tid, show in shows.items():
        s, e = furthest[tid]
        try:
            nxt = await svc.episode_after(db, show, s, e)
        except ProblemError:
            continue
        if nxt is None or not tmdb_map.aired(nxt.air_date):
            continue
        # A show you drifted away from stays out, unless something new came out since you last watched it.
        stale = utcnow() - last_at[tid] > NEXT_UP_ACTIVE
        if stale and not (nxt.air_date and nxt.air_date >= last_at[tid].date().isoformat()):
            continue
        eid = episode_id(tid, nxt.season, nxt.number)
        if eid not in exclude:
            out.append(eid)
        if len(out) >= ROW_LIMIT:
            break
    return out


NEXT_UP_ACTIVE = timedelta(days=120)
NEW_EPISODE_DAYS = 7  # a Next up episode that aired this recently is marked isNew
UPCOMING_DAYS = 30  # Coming soon: episodes airing within this many days


def mark_new(cards: list[Card]) -> list[Card]:
    """Flag episodes that aired in the last NEW_EPISODE_DAYS days (Next up shows a NEW badge on them)."""
    since = (utcnow().date() - timedelta(days=NEW_EPISODE_DAYS)).isoformat()
    for c in cards:
        c.is_new = c.kind == "episode" and bool(c.air_date) and since <= c.air_date <= tmdb_map.today()
    return cards


async def _upcoming_ids(db: AsyncSession, user_id: int, gone: dict[str, datetime] | None = None) -> list[str]:
    """Coming soon: the next episode of shows you follow, have on your watchlist or watched in the last
    NEXT_UP_ACTIVE days, when it airs in the next UPCOMING_DAYS days (soonest first). Uses the show's stored
    `next_episode_to_air` (refreshed with the title, every 12 h for ongoing shows). Unmarked episodes don't count, and
    stopped shows stay out until they're watched again."""
    gone = gone or {}
    again: set[int] = set()  # watched since "stop watching"
    since = utcnow() - NEXT_UP_ACTIVE
    tmdbs: set[int] = set()
    rows = await db.execute(
        select(Progress.item_id, Progress.updated_at).where(
            Progress.user_id == user_id,
            Progress.item_id >= "s",
            Progress.item_id < "t",
            Progress.updated_at >= since,
            or_(Progress.watched.is_(True), Progress.position_ms > 0),
        )
    )
    for raw, at in rows.all():
        try:
            i = parse_item_id(raw)
        except ValueError:
            continue
        if not _is_dismissed(gone, i, at):
            tmdbs.add(i.tmdb_id)
            again.add(i.tmdb_id)
    rows = await db.execute(
        select(Title.tmdb_id).join(Follow, Follow.title_id == Title.id).where(Follow.user_id == user_id)
    )
    tmdbs |= {r[0] for r in rows.all()}
    rows = await db.execute(
        select(WatchlistEntry.item_id).where(
            WatchlistEntry.user_id == user_id, WatchlistEntry.item_id >= "s", WatchlistEntry.item_id < "t"
        )
    )
    for (raw,) in rows.all():
        try:
            tmdbs.add(parse_item_id(raw).tmdb_id)
        except ValueError:
            continue
    tmdbs -= {int(k[1:]) for k in gone if k.startswith("s")} - again
    if not tmdbs:
        return []
    today = tmdb_map.today()
    until = (utcnow().date() + timedelta(days=UPCOMING_DAYS)).isoformat()
    found: list[tuple[str, str]] = []
    shows = await db.execute(select(Title).where(Title.kind == "show", Title.tmdb_id.in_(tmdbs)))
    for t in shows.scalars():
        nxt = (t.extra or {}).get("nextEpisode") or {}
        air, s, e = nxt.get("airDate"), nxt.get("season"), nxt.get("episode")
        if air and s and e and today < air <= until:
            found.append((air, episode_id(t.tmdb_id, s, e)))
    found.sort()
    return [eid for _, eid in found[:ROW_LIMIT]]


async def _watchlist_ids(db: AsyncSession, user_id: int, limit: int = ROW_LIMIT) -> list[str]:
    stmt = (
        select(WatchlistEntry.item_id)
        .where(WatchlistEntry.user_id == user_id)
        .order_by(WatchlistEntry.added_at.desc())
        .limit(limit)
    )
    return [r[0] for r in (await db.execute(stmt)).all()]


async def _logo_for(kind: str, tmdb_id: int) -> str | None:
    try:
        body = await get_tmdb().get(
            f"/{'movie' if kind == 'movie' else 'tv'}/{tmdb_id}/images",
            ttl=IMAGES_TTL,
            include_image_language=tmdb_map.image_languages(get_settings().tmdb_language),
        )
    except Exception:  # noqa: BLE001
        return None
    return image_url(tmdb_map.pick_logo(body, get_settings().tmdb_language), "logo")


def _hero_key(c: Card) -> str:
    return c.id.split(":")[0]


async def _hero(db: AsyncSession, personal: list[Card], trending: list[list[Card]]) -> list[Card]:
    hero: list[Card] = []
    seen: set[str] = set()
    for c in personal:
        if len(hero) >= HERO_PERSONAL_MAX:
            break
        if c.images.backdrop and c.images.logo and _hero_key(c) not in seen:
            hero.append(c)
            seen.add(_hero_key(c))
    # interleave trending movies/shows
    cands: list[Card] = []
    for i in range(max((len(lst) for lst in trending), default=0)):
        cands.extend(lst[i] for lst in trending if i < len(lst))
    cands = [c for c in cands if c.images.backdrop and _hero_key(c) not in seen][: (HERO_MAX - len(hero)) + 4]
    if cands:
        stored = {
            (t.kind, t.tmdb_id): t.logo_path
            for t in (
                await db.execute(select(Title).where(Title.tmdb_id.in_({int(c.id[1:]) for c in cands})))
            ).scalars()
        }
        need = [c for c in cands if not stored.get((c.kind, int(c.id[1:])))]
        logos = await asyncio.gather(*(_logo_for(c.kind, int(c.id[1:])) for c in need))
        found = {c.id: lg for c, lg in zip(need, logos, strict=True)}
        for c in cands:
            if len(hero) >= HERO_MAX:
                break
            logo = image_url(stored.get((c.kind, int(c.id[1:]))), "logo") or found.get(c.id)
            if logo and _hero_key(c) not in seen:
                hc = c.model_copy(deep=True)
                hc.images.logo = logo
                hero.append(hc)
                seen.add(_hero_key(c))
    return hero


async def _list_rows(db: AsyncSession, user_id: int) -> list[Row]:
    """The MDBList lists this user added (app/lists), in their order."""
    from app.lists import service as lists

    try:
        found = await lists.home_rows(db, user_id)
    except Exception as e:  # noqa: BLE001  (never break Home over a list)
        log.warning("list rows failed: %s", type(e).__name__)
        return []
    return [
        Row(id=f"mdblist:{i}", title=name, style="poster", items=cards, browse=f"/v1/lists/{i}/items")
        for i, name, cards in found
    ]


async def _picks_rows(db: AsyncSession, user_id: int, seen: set[str]) -> list[Row]:
    """Rows chosen outside ftbtv for this user (app/picks)."""
    from app.picks import service as picks

    try:
        found = await picks.home_rows(db, user_id, seen)
    except Exception as e:  # noqa: BLE001  (never break Home over picks)
        log.warning("picks rows failed: %s", type(e).__name__)
        return []
    return [Row(id=f"picks:{i}", title=title, style="poster", items=cards) for i, title, cards in found]


async def build_home(db: AsyncSession, user: User) -> HomeOut:
    tasks = {rid: asyncio.create_task(_row_list(kind, sort, genre)) for rid, _, kind, sort, genre, _ in TMDB_ROWS}
    try:
        gone = await dismissed(db, user.id)
        cont_ids = await _continue_ids(db, user.id, gone)
        next_ids = await _next_up_ids(db, user.id, set(cont_ids), gone)
        wl_ids = await _watchlist_ids(db, user.id)
        soon_ids = await _upcoming_ids(db, user.id, gone)
        cards = await svc.cards_map(db, user.id, cont_ids + next_ids + wl_ids + soon_ids)
        seen = await recs.seen_titles(db, user.id)
        picked = await _picks_rows(db, user.id, seen)
        try:
            curator = await recs.curator_picks(db, user.id, seen)
            recommended = await recs.recommended(db, user.id)
            recommended_kids = await recs.recommended(db, user.id, kids=True)
        except Exception as e:  # noqa: BLE001  (never break Home over recommendations)
            log.warning("recommendations failed: %s", type(e).__name__)
            curator, recommended, recommended_kids = [], [], []
        in_picks = {c.id for r in picked for c in r.items}  # not twice, right below each other
        recommended = [c for c in recommended if c.id not in in_picks]
        recommended_kids = [c for c in recommended_kids if c.id not in in_picks]
        # Persist anything fetched above, and release the write lock before the TMDB list tasks write their cache.
        await db.commit()
    except BaseException:
        for t in tasks.values():
            t.cancel()
        raise
    results = dict(zip(tasks, await asyncio.gather(*tasks.values(), return_exceptions=True), strict=True))

    def pick(ids: list[str]) -> list[Card]:
        return [cards[i] for i in ids if i in cards][:ROW_LIMIT]

    rows = [
        Row(id="continue", title="Continue watching", style="landscape", items=pick(cont_ids)),
        Row(id="nextUp", title="Next up", style="landscape", items=mark_new(pick(next_ids))),
        *picked,
        Row(id="curator", title=get_settings().curator_row_title, style="poster", items=curator),
        Row(id="recommended", title="Recommended for you", style="poster", items=recommended),
        Row(id="watchlist", title="Watchlist", style="poster", items=pick(wl_ids), browse="/v1/watchlist"),
        Row(id="upcoming", title="Coming soon", style="landscape", items=pick(soon_ids)),
    ]
    rows += await _list_rows(db, user.id)
    tmdb_rows: dict[str, list[Card]] = {}
    fetched: dict[str, list[Card]] = {}
    for rid, *_ in TMDB_ROWS:
        res = results[rid]
        if isinstance(res, BaseException):
            log.warning("home row %s failed: %s", rid, type(res).__name__)
            continue
        fetched[rid] = res[0]
    await svc.enrich_cards(db, user.id, [c for items in fetched.values() for c in items])  # sets inLibrary
    for rid, title, _kind, _sort, _genre, browse in TMDB_ROWS:
        if rid == "kidsMovies":  # kids picks live with the kids rows, apart from the grown-up ones
            rows.append(
                Row(id="recommendedKids", title="Recommended for the kids", style="poster", items=recommended_kids)
            )
        if rid not in fetched:
            continue
        # Titles with no good release are left out (unknown ones stay until checked; see availability.py), and so is
        # anything you've already watched (here or in Plex).
        unseen = [c for c in fetched[rid] if str(c.id) not in seen]
        tmdb_rows[rid] = (await availability.filter_cards(db, unseen))[:ROW_LIMIT]
        rows.append(Row(id=rid, title=title, style="poster", items=tmdb_rows[rid], browse=browse))

    hero = await _hero(
        db,
        pick(cont_ids) + pick(next_ids),
        [tmdb_rows[r] for r in ("trendingMovies", "trendingShows") if r in tmdb_rows],
    )
    return HomeOut(hero=hero, rows=[r for r in rows if r.items])


# ── My list ──────────────────────────────────────────────────────────────────
class MyListOut(ApiModel):
    rows: list[Row] = Field(default_factory=list)


ENDED = ("Ended", "Canceled")


def _following_subtitle(t: Title) -> tuple[str, str | None]:
    """What's next for a followed show: ("Next: S3 · E4", air date) when an episode is coming, else its status."""
    nxt = (t.extra or {}).get("nextEpisode") or {}
    air, s, e = nxt.get("airDate"), nxt.get("season"), nxt.get("episode")
    if air and s and e and air > tmdb_map.today():
        return f"Next: S{s} · E{e}", air
    if t.status in ENDED:
        return "Ended", None
    return "Returning series", None


async def _following(db: AsyncSession, user_id: int) -> list[Card]:
    rows = await db.execute(
        select(Title)
        .join(Follow, Follow.title_id == Title.id)
        .where(Follow.user_id == user_id)
        .order_by(Follow.added_at.desc())
    )
    titles = list(rows.scalars())
    cards = []
    for t in titles:
        c = svc.title_card(t)
        c.subtitle, c.air_date = _following_subtitle(t)
        cards.append(c)
    # Soonest next episode first, then the rest in follow order.
    cards.sort(key=lambda c: (c.air_date is None, c.air_date or ""))
    await svc.enrich_cards(db, user_id, cards)
    return cards


async def _history_ids(db: AsyncSession, user_id: int, limit: int = ROW_LIMIT) -> list[str]:
    """Recently watched titles (here or in Plex), newest first: a movie, or the show of a watched episode."""
    stmt = (
        select(Progress.item_id)
        .where(Progress.user_id == user_id, Progress.watched.is_(True))
        .order_by(Progress.updated_at.desc())
        .limit(limit * 25)
    )
    out: list[str] = []
    for (raw,) in (await db.execute(stmt)).all():
        try:
            i = parse_item_id(raw)
        except ValueError:
            continue
        key = f"m{i.tmdb_id}" if i.kind == "movie" else f"s{i.tmdb_id}"
        if key not in out:
            out.append(key)
        if len(out) >= limit:
            break
    return out


async def build_my_list(db: AsyncSession, user: User) -> MyListOut:
    """The viewer's own titles: Continue watching, Watchlist, Shows you follow, Recently watched."""
    gone = await dismissed(db, user.id)
    cont_ids = await _continue_ids(db, user.id, gone)
    wl_ids = await _watchlist_ids(db, user.id)
    hist_ids = await _history_ids(db, user.id)
    cards = await svc.cards_map(db, user.id, cont_ids + wl_ids + hist_ids)
    following = await _following(db, user.id)
    await db.commit()

    def pick(ids: list[str]) -> list[Card]:
        return [cards[i] for i in ids if i in cards][:ROW_LIMIT]

    rows = [
        Row(id="continue", title="Continue watching", style="landscape", items=pick(cont_ids)),
        Row(id="watchlist", title="Watchlist", style="poster", items=pick(wl_ids), browse="/v1/watchlist"),
        Row(id="following", title="Shows you follow", style="landscape", items=following),
        Row(id="history", title="Recently watched", style="poster", items=pick(hist_ids)),
    ]
    return MyListOut(rows=[r for r in rows if r.items])
