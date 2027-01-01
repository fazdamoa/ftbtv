"""Catalog: service functions + routes, TMDB mocked with respx using captured fixtures."""

import asyncio
from datetime import timedelta

import httpx
import pytest
import respx
from sqlalchemy import select

from app.catalog import service as svc
from app.db import sessionmaker
from app.ids import ItemId, parse_item_id
from app.models import Episode, Follow, Progress, Season, Title, Torrent, Version, WatchlistEntry, utcnow
from tests.test_catalog_support import BASE, H, day, ep, fake_show, install_real


@pytest.fixture
def tmdb():
    with respx.mock(base_url=BASE, assert_all_called=False) as mock:
        mock.routes_ = install_real(mock)
        yield mock


async def add_progress(user_id, item_id, *, pos=0, dur=3_000_000, watched=False, ago_min=0):
    i = parse_item_id(item_id)
    async with sessionmaker()() as db:
        db.add(
            Progress(
                user_id=user_id,
                item_id=item_id,
                show_tmdb_id=i.tmdb_id if i.kind != "movie" else None,
                position_ms=dur if watched else pos,
                duration_ms=dur,
                watched=watched,
                updated_at=utcnow() - timedelta(minutes=ago_min),
            )
        )
        await db.commit()


async def add_version(item_id, *, status="ok", n=[0]):  # noqa: B006  (counter)
    n[0] += 1
    i = parse_item_id(item_id)
    async with sessionmaker()() as db:
        t = await svc.ensure_title(db, i)
        ep = await svc.ensure_episode(db, i) if i.kind == "episode" else None
        tor = Torrent(infohash=f"{n[0]:040x}", added_by="ftbtv")
        db.add(tor)
        await db.flush()
        db.add(
            Version(
                title_id=t.id,
                episode_id=ep.id if ep else None,
                torrent_id=tor.id,
                file_id=1,
                file_name="x.mkv",
                status=status,
                source="ftbtv",
            )
        )
        await svc.mark_in_library(db, t)
        await db.commit()


# ── ids & detail ─────────────────────────────────────────────────────────────
async def test_item_kinds(client, user, tmdb):
    m = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert m["kind"] == "movie" and m["title"] == "The Matrix" and m["year"] == 1999
    assert m["contentRating"] == "R"  # TMDB_REGION's rating
    assert m["images"]["logo"].startswith("https://image.tmdb.org/t/p/w500/")
    assert m["images"]["poster"].startswith("https://image.tmdb.org/t/p/w500/")
    assert m["images"]["backdrop"].startswith("https://image.tmdb.org/t/p/w1280/")
    assert m["trailerYoutubeKey"] and m["seasons"] is None and m["nextUp"] is None and m["followed"] is None
    assert 0 < len(m["cast"]) <= 20 and m["cast"][0]["name"] == "Keanu Reeves"
    assert 0 < len(m["similar"]) <= 20 and all(c["kind"] == "movie" for c in m["similar"])
    assert {"originalTitle", "tagline", "genres", "runtimeMin", "releaseDate", "status"} <= m.keys()
    assert m["runtimeMin"] == 136 and "Action" in m["genres"]

    s = (await client.get("/v1/items/s1399", headers=H(user))).json()
    assert s["kind"] == "show" and s["status"] == "Ended" and s["followed"] is False
    assert s["nextUp"]["id"] == "s1399:1:1" and s["nextUp"]["subtitle"] == "S1 · E1 · Game of Thrones"
    assert s["progress"] is None

    e = (await client.get("/v1/items/s1399:1:3", headers=H(user))).json()
    assert e["kind"] == "episode" and e["showId"] == "s1399" and (e["seasonNumber"], e["episodeNumber"]) == (1, 3)
    assert e["subtitle"] == "S1 · E3 · Game of Thrones" and e["images"]["still"].startswith(
        "https://image.tmdb.org/t/p/w300/"
    )
    assert e["releaseDate"] == "2011-05-01" and e["nextUp"]["id"] == "s1399:1:4"

    r = await client.get("/v1/items/s1399:1", headers=H(user))
    assert r.status_code == 404 and r.headers["content-type"].startswith("application/problem+json")
    assert "/v1/items/s1399/seasons/1" in r.json()["detail"]
    r = await client.get("/v1/items/x12", headers=H(user))
    assert r.status_code == 400 and r.json()["type"] == "validation"

    async with sessionmaker()() as db:
        t = await svc.get_title(db, "movie", 603)
        assert t.imdb_id == "tt0133093" and t.metadata_updated_at is not None
        got = await svc.get_title(db, "show", 1399)
        assert got.tvdb_id == 121361 and got.imdb_id == "tt0944947" and not got.is_anime


async def test_unknown_title_404(client, user, tmdb):
    tmdb.get("/movie/1").respond(404, json={"status_code": 34})
    r = await client.get("/v1/items/m1", headers=H(user))
    assert r.status_code == 404 and r.json()["type"] == "not_found"


async def test_seasons_specials_last_and_listing(client, user, tmdb):
    s = (await client.get("/v1/items/s1399", headers=H(user))).json()
    assert [x["number"] for x in s["seasons"]] == [1, 2, 3, 4, 5, 6, 7, 8, 0]
    assert s["seasons"][0]["id"] == "s1399:1" and s["seasons"][0]["episodeCount"] == 10

    await add_progress(user.id, "s1399:1:1", watched=True)
    await add_progress(user.id, "s1399:1:2", pos=1000)
    r = (await client.get("/v1/items/s1399/seasons/1", headers=H(user))).json()
    assert r["season"]["id"] == "s1399:1" and r["season"]["overview"] and r["season"]["watchedCount"] == 1
    eps = r["episodes"]
    assert [e["number"] for e in eps] == list(range(1, 11)) and all(e["aired"] for e in eps)
    assert eps[0]["progress"]["watched"] is True and eps[0]["progress"]["percent"] == 100.0
    assert eps[1]["progress"]["positionMs"] == 1000 and eps[2]["progress"] is None
    tmdb.get("/tv/1399/season/99").respond(404, json={"status_code": 34})
    assert (await client.get("/v1/items/s1399/seasons/99", headers=H(user))).status_code == 404
    assert (await client.get("/v1/items/m603/seasons/1", headers=H(user))).status_code == 404


async def test_logo_and_trailer_choice():
    from app.catalog.tmdb_map import image_languages, pick_logo, pick_trailer

    logos = {
        "logos": [
            {"file_path": "/null.png", "iso_639_1": None, "vote_average": 9},
            {"file_path": "/en-low.png", "iso_639_1": "en", "vote_average": 1},
            {"file_path": "/en-high.png", "iso_639_1": "en", "vote_average": 5},
        ]
    }
    assert pick_logo(logos) == "/en-high.png"
    assert pick_logo({"logos": [{"file_path": "/null.png", "iso_639_1": None}]}) == "/null.png"
    assert pick_logo({}) is None
    german = {"logos": [*logos["logos"], {"file_path": "/de.png", "iso_639_1": "de"}]}
    assert pick_logo(german, "de-DE") == "/de.png"
    assert pick_logo(logos, "de-DE") == "/en-high.png"  # none in German: English
    assert image_languages("de-DE") == "de,en,null" and image_languages("en-US") == "en,null"
    vids = {
        "results": [
            {"site": "YouTube", "type": "Teaser", "official": True, "key": "teaser"},
            {"site": "Vimeo", "type": "Trailer", "official": True, "key": "vimeo"},
            {"site": "YouTube", "type": "Trailer", "official": False, "key": "fan"},
            {"site": "YouTube", "type": "Trailer", "official": True, "key": "real"},
        ]
    }
    assert pick_trailer(vids) == "real"
    assert pick_trailer({"results": [vids["results"][2]]}) == "fan"


async def test_anime_flag(tmdb):
    body = {
        "id": 5,
        "name": "Anime",
        "original_language": "ja",
        "genres": [{"id": 16, "name": "Animation"}],
        "seasons": [],
        "status": "Ended",
    }
    tmdb.get("/tv/5").respond(json=body)
    async with sessionmaker()() as db:
        t = await svc.ensure_title(db, ItemId("show", 5))
        assert t.is_anime and t.content_rating is None and t.logo_path is None


# ── next up ──────────────────────────────────────────────────────────────────
OLD = ["2020-01-01", "2020-01-08", "2020-01-15"]


async def next_up(user, raw="s9001"):
    async with sessionmaker()() as db:
        r = await svc.next_up(db, user.id, parse_item_id(raw))
        await db.commit()
        return str(r) if r else None


async def test_next_up_nothing_watched_and_in_progress(user, tmdb):
    fake_show(tmdb, 9001, {0: ["2019-01-01"], 1: OLD, 2: OLD})
    assert await next_up(user) == "s9001:1:1"  # S1E1, not the special
    await add_progress(user.id, "s9001:1:1", watched=True, ago_min=10)
    await add_progress(user.id, "s9001:1:3", watched=True, ago_min=5)
    await add_progress(user.id, "s9001:1:2", pos=5000, ago_min=1)
    assert await next_up(user) == "s9001:1:2"  # in-progress wins


async def test_next_up_after_last_watched_crosses_seasons(user, tmdb):
    fake_show(tmdb, 9001, {1: OLD, 2: OLD})
    await add_progress(user.id, "s9001:1:1", watched=True)
    assert await next_up(user) == "s9001:1:2"
    await add_progress(user.id, "s9001:1:3", watched=True)
    assert await next_up(user) == "s9001:2:1"
    # rewatching an early episode later doesn't move Next Up backwards (furthest watched wins)
    await add_progress(user.id, "s9001:2:1", watched=True, ago_min=60)
    async with sessionmaker()() as db:
        p = await db.get(Progress, (user.id, "s9001:1:1"))
        p.updated_at = utcnow()
        await db.commit()
    assert await next_up(user) == "s9001:2:2"
    # specials watched don't count as "last watched"
    await add_progress(user.id, "s9001:0:5", watched=True)
    assert await next_up(user) == "s9001:2:2"


async def test_next_up_caught_up_and_unaired(user, tmdb):
    fake_show(tmdb, 9001, {1: OLD, 2: [day(-3), day(7), day(14)]})
    await add_progress(user.id, "s9001:2:1", watched=True)
    # next episode hasn't aired → falls back to S1E1 (docstring), and the home Next Up row skips the show
    assert await next_up(user) == "s9001:1:1"
    fake_show(tmdb, 9002, {1: [day(5), day(12)]})
    assert await next_up(user, "s9002") is None  # nothing aired
    fake_show(tmdb, 9003, {1: [None, None]})
    assert await next_up(user, "s9003") is None  # no air dates = not aired
    async with sessionmaker()() as db:
        assert await svc.next_up(db, user.id, parse_item_id("m603")) is None


async def test_next_episode(tmdb):
    fake_show(tmdb, 9001, {0: OLD, 1: OLD, 2: [OLD[0], day(10)], 3: [day(30)]})
    async with sessionmaker()() as db:
        ne = lambda raw: svc.next_episode(db, parse_item_id(raw))  # noqa: E731
        assert str(await ne("s9001:1:1")) == "s9001:1:2"
        assert str(await ne("s9001:1:3")) == "s9001:2:1"  # crosses seasons
        assert await ne("s9001:2:1") is None  # next exists but unaired
        assert str(await ne("s9001:0:1")) == "s9001:0:2"
        assert await ne("s9001:0:3") is None  # specials don't cross into season 1
        with pytest.raises(Exception) as ei:
            await ne("s9001:1:9")
        assert getattr(ei.value, "status", None) == 404


async def test_ensure_episode_and_season(tmdb):
    route = fake_show(tmdb, 9001, {1: OLD})
    async with sessionmaker()() as db:
        e = await svc.ensure_episode(db, ItemId("episode", 9001, 1, 2))
        assert e.name == "Ep 1x2" and e.air_date == OLD[1] and e.runtime_min == 45
        await db.commit()
    async with sessionmaker()() as db:
        show = await svc.get_title(db, "show", 9001)
        eps = await svc.ensure_season_episodes(db, show, 1)
        assert [x.number for x in eps] == [1, 2, 3]
        n_eps = len((await db.execute(select(Episode))).scalars().all())
        assert n_eps == 3 and route.call_count == 1
        seasons = (await db.execute(select(Season).where(Season.title_id == show.id))).scalars().all()
        assert [s.number for s in seasons] == [1]


# ── stale refresh ────────────────────────────────────────────────────────────
async def test_stale_refresh(client, user, tmdb):
    async with sessionmaker()() as db:
        await svc.ensure_title(db, ItemId("movie", 603))
        await db.commit()
    assert tmdb.routes_["movie"].call_count == 1
    svc.clear_memo()
    await client.get("/v1/items/m603", headers=H(user))
    assert tmdb.routes_["movie"].call_count == 1  # fresh: no refetch
    async with sessionmaker()() as db:
        t = await svc.get_title(db, "movie", 603)
        t.metadata_updated_at = utcnow() - timedelta(days=8)
        t.title = "Old"
        t.library_added_at = utcnow()
        await db.commit()
    r = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert tmdb.routes_["movie"].call_count == 2 and r["title"] == "The Matrix"
    async with sessionmaker()() as db:
        assert (await svc.get_title(db, "movie", 603)).library_added_at is not None  # preserved

    # TMDB down while stale: serve what we have
    svc.clear_memo()
    tmdb.routes_["movie"].respond(500)
    async with sessionmaker()() as db:
        t = await svc.get_title(db, "movie", 603)
        t.metadata_updated_at = utcnow() - timedelta(days=8)
        await db.commit()
    assert (await client.get("/v1/items/m603", headers=H(user))).status_code == 200


async def test_ongoing_show_refreshes_after_12h(tmdb):
    route = fake_show(tmdb, 9001, {1: [OLD[0], day(7)]})
    season_route = tmdb.routes[-1]  # season 1 is the last route added
    async with sessionmaker()() as db:
        await svc.ensure_episode(db, ItemId("episode", 9001, 1, 1))
        await db.commit()
    svc.clear_memo()
    async with sessionmaker()() as db:
        show = await svc.get_title(db, "show", 9001)
        show.metadata_updated_at = utcnow() - timedelta(hours=6)
        await db.commit()
        await svc.ensure_title(db, ItemId("show", 9001))
        await svc.ensure_season_episodes(db, show, 1)
        assert route.call_count == 1 and season_route.call_count == 1
        show.metadata_updated_at = utcnow() - timedelta(hours=13)
        extra = dict(show.extra)
        extra["seasonsFetched"] = {"1": (utcnow() - timedelta(hours=13)).isoformat()}
        show.extra = extra
        await db.commit()
        await svc.ensure_title(db, ItemId("show", 9001))
        await svc.ensure_season_episodes(db, show, 1)
        assert route.call_count == 2 and season_route.call_count == 2


async def test_concurrent_cold_requests(client, user, tmdb):
    rs = await asyncio.gather(
        client.get("/v1/items/s1399", headers=H(user)),
        client.get("/v1/items/s1399/seasons/1", headers=H(user)),
        client.get("/v1/items/s1399:1:1", headers=H(user)),
        client.get("/v1/items/s1399", headers=H(user)),
    )
    assert [r.status_code for r in rs] == [200] * 4
    assert tmdb.routes_["show"].call_count == 1  # single-flight


# ── cards ────────────────────────────────────────────────────────────────────
async def test_card_enrichment(user, tmdb):
    fake_show(tmdb, 9001, {1: OLD})
    await add_version("m603")
    await add_version("s9001:1:2")
    await add_progress(user.id, "m603", pos=1_500_000, dur=3_000_000)
    async with sessionmaker()() as db:
        db.add(WatchlistEntry(user_id=user.id, item_id="s9001"))
        await db.commit()
        m = await svc.card_for(db, user.id, "m603")
        assert m.in_library and m.progress.percent == 50.0 and not m.on_watchlist
        s = await svc.card_for(db, user.id, "s9001")
        assert s.in_library and s.on_watchlist and s.progress is None
        assert (await svc.card_for(db, user.id, "s9001:1:2")).in_library
        e1 = await svc.card_for(db, user.id, "s9001:1:1")
        assert not e1.in_library and e1.subtitle == "S1 · E1 · Fake Show" and e1.images.still and e1.images.backdrop
        cards = await svc.cards_for(db, user.id, ["s9001:1:2", "m603", "s9001:1", "bad", "s9001"])
        assert [c.id for c in cards] == ["s9001:1:2", "m603", "s9001"]
        # broken versions don't count
        v = (await db.execute(select(Version))).scalars().all()
        for x in v:
            x.status = "missing"
        await db.commit()
        assert not (await svc.card_for(db, user.id, "s9001")).in_library
        assert not (await svc.card_for(db, user.id, "m603")).in_library


async def test_mark_in_library(tmdb):
    async with sessionmaker()() as db:
        t = await svc.ensure_title(db, ItemId("movie", 603))
        await svc.mark_in_library(db, t)
        first = t.library_added_at
        assert first is not None
        await svc.mark_in_library(db, t)
        assert t.library_added_at == first


# ── home ─────────────────────────────────────────────────────────────────────
TMDB_ROW_IDS = [
    "trendingMovies",
    "trendingShows",
    "popularMovies",
    "popularShows",
    "kidsMovies",
    "kidsShows",
    "topRatedMovies",
    "topRatedShows",
]


async def test_home_anonymous_rows(client, user, tmdb):
    r = await client.get("/v1/home", headers=H(user))
    assert r.status_code == 200
    d = r.json()
    assert [x["id"] for x in d["rows"]] == TMDB_ROW_IDS  # personal rows empty → omitted
    assert all(x["style"] == "poster" and 0 < len(x["items"]) <= 20 for x in d["rows"])
    assert d["rows"][0]["browse"] == "/v1/browse/movie?sort=trending"
    assert 0 < len(d["hero"]) <= 8 and all(h["images"]["backdrop"] and h["images"]["logo"] for h in d["hero"])
    kinds = [h["kind"] for h in d["hero"][:2]]
    assert sorted(kinds) == ["movie", "show"]  # interleaved
    async with sessionmaker()() as db:  # pass-through lists aren't persisted
        assert (await db.execute(select(Title))).scalars().all() == []


async def test_home_personal_rows(client, user, tmdb):
    fake_show(tmdb, 9001, {1: OLD, 2: OLD})  # next up S2E1
    fake_show(tmdb, 9002, {1: [OLD[0], day(5)]}, name="Waiting")  # caught up, next unaired → no next up
    fake_show(tmdb, 9003, {1: OLD}, name="Partway")  # in progress S1E2 → continue only
    await add_progress(user.id, "s9001:1:3", watched=True, ago_min=30)
    await add_progress(user.id, "s9002:1:1", watched=True, ago_min=20)
    await add_progress(user.id, "s9003:1:1", watched=True, ago_min=50)
    await add_progress(user.id, "s9003:1:2", pos=60_000, ago_min=40)
    await add_progress(user.id, "m603", pos=1_000_000, dur=8_000_000, ago_min=1)
    await add_progress(user.id, "s1399:1:1", watched=True, ago_min=1000)  # next: S1E2
    fake_show(tmdb, 9004, {1: OLD}, name="Drifted")  # left 200 days ago, nothing new since → not next up
    await add_progress(user.id, "s9004:1:1", watched=True, ago_min=200 * 1440)
    fake_show(tmdb, 9005, {1: OLD, 2: [day(-3)]}, name="Back")  # left 300 days ago, a new season since → next up
    await add_progress(user.id, "s9005:1:3", watched=True, ago_min=300 * 1440)
    await add_progress(user.id, "m1003596", watched=True, ago_min=5000)  # watched (e.g. in Plex): not in Trending
    await add_version("m603")
    await add_version("s9001:2:1")
    async with sessionmaker()() as db:
        db.add(WatchlistEntry(user_id=user.id, item_id="s1399"))
        await db.commit()

    d = (await client.get("/v1/home", headers=H(user))).json()
    rows = {x["id"]: x for x in d["rows"]}
    # "recommended" comes from what this user watched (GoT, The Matrix → their TMDB recommendations)
    assert [x["id"] for x in d["rows"]] == [
        "continue",
        "nextUp",
        "recommended",
        "watchlist",
        "upcoming",
        *TMDB_ROW_IDS,
    ]
    watched_or_seed = {"m603", "s1399", "s9001", "s9002", "s9003", "m1003596"}
    assert rows["recommended"]["items"] and not {c["id"] for c in rows["recommended"]["items"]} & watched_or_seed
    cont = rows["continue"]
    assert cont["style"] == "landscape" and cont["browse"] is None
    assert [c["id"] for c in cont["items"]] == ["m603", "s9003:1:2"]
    assert cont["items"][0]["progress"]["percent"] == 12.5 and cont["items"][0]["inLibrary"]
    assert cont["items"][1]["subtitle"] == "S1 · E2 · Partway"
    assert [c["id"] for c in rows["nextUp"]["items"]] == ["s9001:2:1", "s1399:1:2", "s9005:2:1"]
    assert rows["nextUp"]["items"][0]["inLibrary"] is True
    # NEW: aired in the last week (Back's new season, 3 days ago); old episodes aren't
    assert [c["isNew"] for c in rows["nextUp"]["items"]] == [False, False, True]
    assert rows["nextUp"]["items"][2]["airDate"] == day(-3)
    # Coming soon: Waiting's next episode airs in 5 days
    soon = rows["upcoming"]
    assert soon["style"] == "landscape" and [c["id"] for c in soon["items"]] == ["s9002:1:2"]
    assert soon["items"][0]["airDate"] == day(5) and soon["items"][0]["isNew"] is False
    for rid in TMDB_ROW_IDS:  # discovery rows leave out what you've seen
        assert not {c["id"] for c in rows[rid]["items"]} & watched_or_seed, rid
    assert [c["id"] for c in rows["watchlist"]["items"]] == ["s1399"] and rows["watchlist"]["items"][0]["onWatchlist"]
    # hero: personal first (have backdrop+logo), one per title, then trending
    hero_ids = [h["id"] for h in d["hero"]]
    assert hero_ids[:4] == ["m603", "s9003:1:2", "s9001:2:1", "s1399:1:2"] and len(hero_ids) == 8


async def test_home_tolerates_tmdb_failure(client, user, tmdb):
    tmdb.routes_["popularMovies"].respond(500)
    tmdb.routes_["trendingShows"].mock(side_effect=httpx.ConnectTimeout("boom"))
    d = (await client.get("/v1/home", headers=H(user))).json()
    assert [x["id"] for x in d["rows"]] == [
        "trendingMovies",
        "popularShows",
        "kidsMovies",
        "kidsShows",
        "topRatedMovies",
        "topRatedShows",
    ]


# ── browse / search / genres ─────────────────────────────────────────────────
async def test_browse_and_search(client, user, tmdb):
    await add_version("m603")
    r = (await client.get("/v1/browse/movie?sort=popular&page=2", headers=H(user))).json()
    assert r["page"] == 2 and r["totalPages"] == 500 and len(r["items"]) == 20
    assert tmdb.routes_["popularMovies"].calls.last.request.url.params["page"] == "2"
    assert tmdb.routes_["popularMovies"].calls.last.request.url.params["region"] == "US"
    r = (await client.get("/v1/browse/movie?sort=new&genre=878", headers=H(user))).json()
    q = tmdb.routes_["discoverMovie"].calls.last.request.url.params
    assert q["with_genres"] == "878" and "primary_release_date.lte" in q and r["items"][0]["kind"] == "movie"
    await client.get("/v1/browse/movie?sort=topRated&genre=878", headers=H(user))
    q = tmdb.routes_["discoverMovie"].calls.last.request.url.params
    assert q["sort_by"] == "vote_average.desc"
    r = (await client.get("/v1/browse/show?sort=trending", headers=H(user))).json()
    assert all(c["kind"] == "show" and c["id"].startswith("s") for c in r["items"])
    assert (await client.get("/v1/browse/person", headers=H(user))).status_code == 404
    assert (await client.get("/v1/browse/movie?sort=bogus", headers=H(user))).status_code == 400
    assert (await client.get("/v1/browse/movie?page=501", headers=H(user))).status_code == 400

    s = (await client.get("/v1/search?q=dune", headers=H(user))).json()
    assert s["items"] and {c["kind"] for c in s["items"]} == {"movie", "show"}
    assert len(s["items"]) == 13  # 7 people dropped
    assert (await client.get("/v1/search?q=%20", headers=H(user))).json() == {"items": [], "page": 1, "totalPages": 0}

    g = (await client.get("/v1/genres", headers=H(user))).json()
    assert {"id": 878, "name": "Science Fiction"} in g["movie"] and any(x["id"] == 10765 for x in g["show"])


async def test_region_setting(client, user, tmdb, set_env):
    set_env(TMDB_REGION="gb")
    assert (await client.get("/v1/items/m603", headers=H(user))).json()["contentRating"] == "15"  # GB, not US "R"
    await client.get("/v1/browse/movie?sort=popular", headers=H(user))
    assert tmdb.routes_["popularMovies"].calls.last.request.url.params["region"] == "GB"
    await client.get("/v1/browse/movie?genre=10751", headers=H(user))
    q = tmdb.routes_["discoverMovie"].calls.last.request.url.params
    assert q["certification_country"] == "GB" and q["certification"] == "U|PG"


def test_kids_films_are_limited_by_age_rating_in_any_region(set_env):
    from app.catalog import views

    def query(kind="movie", genre=views.KIDS_MOVIE_GENRE):
        return views.browse_query(kind, "popular", genre, 1)[1]

    us = {"certification_country": "US", "certification": "G|PG"}
    assert query().items() >= us.items()  # the default region
    set_env(TMDB_REGION="DE")
    assert query().items() >= {"certification_country": "DE", "certification": "0|6"}.items()
    for unknown in ("IS", "XX", "nonsense"):
        set_env(TMDB_REGION=unknown)
        assert query().items() >= us.items()
    # only the family genre of films is limited; US ratings that aren't for small children never appear
    assert "certification" not in query(genre=878) and "certification" not in query("show", views.KIDS_TV_GENRE)
    assert not {"PG-13", "R", "NC-17", "NR"} & set(views.KIDS_CERTIFICATIONS["US"].split("|"))


async def test_browse_marks_library_and_watchlist(client, user, tmdb):
    first = (await client.get("/v1/browse/movie?sort=trending", headers=H(user))).json()["items"][0]["id"]
    async with sessionmaker()() as db:
        db.add(WatchlistEntry(user_id=user.id, item_id=first))
        await db.commit()
    items = (await client.get("/v1/browse/movie?sort=trending", headers=H(user))).json()["items"]
    assert items[0]["onWatchlist"] and not items[1]["onWatchlist"]


# ── library ──────────────────────────────────────────────────────────────────
async def test_library(client, user, tmdb):
    async with sessionmaker()() as db:
        now = utcnow()
        for i, (kind, title, year) in enumerate(
            [("movie", "b movie", 2001), ("show", "A show", 1999), ("movie", "c movie", None), ("movie", "Z", 2020)]
        ):
            db.add(
                Title(
                    kind=kind,
                    tmdb_id=100 + i,
                    title=title,
                    year=year,
                    library_added_at=now - timedelta(days=i),
                    metadata_updated_at=now,
                )
            )
        db.add(Title(kind="movie", tmdb_id=999, title="not in library", metadata_updated_at=now))
        await db.commit()

    async def ids(q):
        r = (await client.get(f"/v1/library{q}", headers=H(user))).json()
        return [c["title"] for c in r["items"]], r["totalPages"]

    assert await ids("") == (["b movie", "A show", "c movie", "Z"], 1)
    assert await ids("?kind=movie&sort=title") == (["b movie", "c movie", "Z"], 1)
    assert await ids("?sort=year") == (["Z", "b movie", "A show", "c movie"], 1)
    assert await ids("?kind=show") == (["A show"], 1)
    assert await ids("?page=2") == ([], 1)
    assert (await client.get("/v1/library?sort=nope", headers=H(user))).status_code == 400
    assert (await client.get("/v1/library?kind=episode", headers=H(user))).status_code == 400


# ── watchlist & follows ──────────────────────────────────────────────────────
async def test_watchlist(client, user, tmdb):
    assert (await client.put("/v1/watchlist/m603", headers=H(user))).status_code == 204
    assert (await client.put("/v1/watchlist/m603", headers=H(user))).status_code == 204  # idempotent
    assert (await client.put("/v1/watchlist/s1399", headers=H(user))).status_code == 204
    assert (await client.put("/v1/watchlist/s1399:1", headers=H(user))).status_code == 400
    r = (await client.get("/v1/watchlist", headers=H(user))).json()
    assert [c["id"] for c in r["items"]] == ["s1399", "m603"] and r["totalPages"] == 1
    assert all(c["onWatchlist"] for c in r["items"])
    async with sessionmaker()() as db:  # persisted when touched
        assert await svc.get_title(db, "movie", 603) is not None
    assert (await client.delete("/v1/watchlist/m603", headers=H(user))).status_code == 204
    assert [c["id"] for c in (await client.get("/v1/watchlist", headers=H(user))).json()["items"]] == ["s1399"]
    d = (await client.get("/v1/items/s1399", headers=H(user))).json()
    assert d["onWatchlist"] is True


async def test_follows(client, user, tmdb):
    assert (await client.put("/v1/follows/s1399", headers=H(user))).status_code == 204
    assert (await client.put("/v1/follows/s1399", headers=H(user))).status_code == 204
    assert (await client.put("/v1/follows/m603", headers=H(user))).status_code == 400
    assert (await client.put("/v1/follows/s1399:1:1", headers=H(user))).status_code == 400
    r = (await client.get("/v1/follows", headers=H(user))).json()
    assert [c["id"] for c in r] == ["s1399"]
    assert (await client.get("/v1/items/s1399", headers=H(user))).json()["followed"] is True
    async with sessionmaker()() as db:
        rows = (await db.execute(select(Follow))).scalars().all()
        assert len(rows) == 1 and rows[0].user_id == user.id
    assert (await client.delete("/v1/follows/s1399", headers=H(user))).status_code == 204
    assert (await client.get("/v1/follows", headers=H(user))).json() == []
    assert (await client.delete("/v1/follows/s5", headers=H(user))).status_code == 204


async def test_requires_auth(client):
    assert (await client.get("/v1/home")).status_code == 401


async def test_top_rated_recent_uses_last_five_years(client, user, tmdb):
    from datetime import UTC, datetime

    r = await client.get("/v1/browse/movie?sort=topRatedRecent", headers=H(user))
    assert r.status_code == 200
    q = tmdb.routes_["discoverMovie"].calls.last.request.url.params
    year = datetime.now(UTC).year
    assert q["sort_by"] == "vote_average.desc" and int(q["vote_count.gte"]) >= 500
    assert q["primary_release_date.gte"].startswith(str(year - 5))
    r = await client.get("/v1/browse/show?sort=topRatedRecent", headers=H(user))
    q = tmdb.routes_["discoverTv"].calls.last.request.url.params
    assert q["first_air_date.gte"].startswith(str(year - 5)) and q["with_original_language"] == "en"


def test_anime_kept_out_of_grown_up_movie_lists():
    from app.catalog import views

    anime = {"genre_ids": [16, 28], "original_language": "ja"}
    western = {"genre_ids": [16, 10751], "original_language": "en"}
    assert not views.movie_keep(anime) and views.movie_keep(western)
    assert views.browse_query("movie", "topRatedRecent", None, 1)[3] is views.movie_keep
    assert views.browse_query("movie", "popular", 16, 1)[3] is None  # browsing Animation on purpose keeps it


async def test_stop_watching_takes_titles_off_continue_and_next_up(client, user, tmdb):
    fake_show(tmdb, 9001, {1: OLD, 2: OLD})
    await add_progress(user.id, "s9001:1:3", watched=True, ago_min=30)  # next up S2E1
    await add_progress(user.id, "m603", pos=1_000_000, dur=8_000_000, ago_min=10)  # continue

    async def ids(row):
        d = (await client.get("/v1/home", headers=H(user))).json()
        return [c["id"] for r in d["rows"] if r["id"] == row for c in r["items"]]

    assert await ids("nextUp") == ["s9001:2:1"] and await ids("continue") == ["m603"]
    assert (await client.put("/v1/dismissed/s9001:2:1", headers=H(user))).status_code == 204  # episode → its show
    assert (await client.put("/v1/dismissed/m603", headers=H(user))).status_code == 204
    assert await ids("nextUp") == [] and await ids("continue") == []
    assert (await client.put("/v1/dismissed/nonsense", headers=H(user))).status_code == 400

    await add_progress(user.id, "s9001:2:1", watched=True, ago_min=-1)  # watching it again brings it back
    assert await ids("nextUp") == ["s9001:2:2"]
    assert (await client.delete("/v1/dismissed/m603", headers=H(user))).status_code == 204
    assert await ids("continue") == ["m603"]


# ── people ───────────────────────────────────────────────────────────────────
async def test_cast_has_person_ids(client, user, tmdb):
    m = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert m["cast"][0]["id"] == "p6384" and m["cast"][0]["character"] == "Neo"


async def test_cast_without_ids_is_refetched(client, user, tmdb):
    await client.get("/v1/items/m603", headers=H(user))
    async with sessionmaker()() as db:
        t = (await db.execute(select(Title).where(Title.tmdb_id == 603, Title.kind == "movie"))).scalar_one()
        assert svc.title_fresh(t)
        t.extra = {**t.extra, "cast": [{k: v for k, v in c.items() if k != "id"} for c in t.extra["cast"]]}
        assert not svc.title_fresh(t)
        await db.commit()
    svc.clear_memo()
    m = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert m["cast"][0]["id"] == "p6384"


async def test_person_detail(client, user, tmdb):
    from tests.test_catalog_support import load

    route = tmdb.get("/person/6384").respond(json=load("person_6384"))
    await add_version("m603")
    p = (await client.get("/v1/people/p6384", headers=H(user))).json()
    assert route.called and route.calls[0].request.url.params["append_to_response"] == "combined_credits,external_ids"
    assert p["id"] == "p6384" and p["name"] == "Keanu Reeves" and p["birthday"] == "1964-09-02"
    assert p["placeOfBirth"] == "Beirut, Lebanon" and p["knownFor"] == "Acting" and p["imdbId"] == "nm0000206"
    assert p["age"] >= 62 and p["deathday"] is None and p["biography"]
    assert p["image"].startswith("https://image.tmdb.org/t/p/h632/")
    ids = [c["id"] for c in p["credits"]]
    assert 0 < len(ids) <= 100 and len(ids) == len(set(ids))
    matrix = next(c for c in p["credits"] if c["id"] == "m603")
    assert matrix["subtitle"] == "Neo · 1999" and matrix["inLibrary"] is True
    assert ids.index("m603") < 5  # best known first
    assert not any(c["subtitle"] and c["subtitle"].lower().startswith(("self", "himself")) for c in p["credits"])

    assert (await client.get("/v1/people/6384", headers=H(user))).status_code == 404
    tmdb.get("/person/1").respond(404, json={"status_code": 34})
    assert (await client.get("/v1/people/p1", headers=H(user))).status_code == 404
    assert (await client.get("/v1/people/p6384")).status_code == 401


def test_person_age():
    from datetime import date

    from app.catalog.people import age

    assert age("1964-09-02", None, date(2026, 9, 1)) == 61
    assert age("1964-09-02", None, date(2026, 9, 2)) == 62
    assert age("1926-06-01", "1962-08-04") == 36
    assert age(None, None) is None and age("bad", None) is None


async def test_coming_soon_from_follows_and_watchlist(client, user, tmdb):
    fake_show(tmdb, 9101, {1: [OLD[0], day(2)]}, name="Followed")
    fake_show(tmdb, 9102, {1: [OLD[0], day(40)]}, name="Too far")  # beyond 30 days
    fake_show(tmdb, 9103, {1: [OLD[0], day(9)]}, name="Listed")
    fake_show(tmdb, 9104, {1: [OLD[0], day(1)]}, name="Stopped")
    async with sessionmaker()() as db:
        for tid in (9101, 9102, 9104):
            t = await svc.ensure_title(db, ItemId("show", tid))
            db.add(Follow(user_id=user.id, title_id=t.id))
        await svc.ensure_title(db, ItemId("show", 9103))
        db.add(WatchlistEntry(user_id=user.id, item_id="s9103"))
        await db.commit()
    assert (await client.put("/v1/dismissed/s9104", headers=H(user))).status_code == 204
    d = (await client.get("/v1/home", headers=H(user))).json()
    soon = {x["id"]: x for x in d["rows"]}["upcoming"]
    assert [c["id"] for c in soon["items"]] == ["s9101:1:2", "s9103:1:2"]  # soonest first


async def test_unmarking_a_show_takes_it_out_of_coming_soon(client, user, tmdb):
    fake_show(tmdb, 9105, {1: OLD, 2: [OLD[0], day(2)]}, name="Tried once")

    async def soon():
        d = (await client.get("/v1/home", headers=H(user))).json()
        return [c["id"] for r in d["rows"] if r["id"] == "upcoming" for c in r["items"]]

    async def detail():
        return (await client.get("/v1/items/s9105", headers=H(user))).json()

    assert (await detail())["progress"] is None
    assert (await client.put("/v1/watched/s9105", headers=H(user))).status_code == 204
    assert (await detail())["progress"]["watched"] is True  # every aired episode, so apps offer "unwatched"
    assert await soon() == ["s9105:2:2"]
    assert (await client.delete("/v1/watched/s9105:1:1", headers=H(user))).status_code == 204
    assert (await detail())["progress"] is None
    assert (await client.delete("/v1/watched/s9105", headers=H(user))).status_code == 204
    assert (await detail())["progress"] is None
    assert await soon() == []


async def test_a_stopped_show_comes_back_when_wanted_again(client, user, tmdb):
    fake_show(tmdb, 9106, {1: [OLD[0], day(2)]})

    async def soon():
        d = (await client.get("/v1/home", headers=H(user))).json()
        return [c["id"] for r in d["rows"] if r["id"] == "upcoming" for c in r["items"]]

    await add_progress(user.id, "s9106:1:1", watched=True, ago_min=30)
    assert await soon() == ["s9106:1:2"]
    await client.put("/v1/dismissed/s9106", headers=H(user))
    assert await soon() == []
    await client.put("/v1/follows/s9106", headers=H(user))  # following it undoes "stop watching"
    assert await soon() == ["s9106:1:2"]
    await client.put("/v1/dismissed/s9106", headers=H(user))
    await client.put("/v1/watched/s9106:1:1", headers=H(user))  # so does watching it
    assert await soon() == ["s9106:1:2"]


async def test_season_and_episode_ratings(client, user, tmdb):
    show = fake_show(tmdb, 9107, {1: OLD})
    body = show.return_value.json()
    body["seasons"][0]["vote_average"] = 8.44
    show.respond(json=body)
    eps = [{**ep(9107, 1, 1, OLD[0]), "vote_average": 9.12}, {**ep(9107, 1, 2, OLD[1]), "vote_average": 0}]
    tmdb.get("/tv/9107/season/1").respond(json={"season_number": 1, "name": "Season 1", "episodes": eps})

    async def both():
        d = (await client.get("/v1/items/s9107", headers=H(user))).json()
        s = (await client.get("/v1/items/s9107/seasons/1", headers=H(user))).json()
        return d["seasons"][0]["rating"], s["season"]["rating"], [e["rating"] for e in s["episodes"]]

    assert await both() == (8.4, 8.4, [9.1, None])
    async with sessionmaker()() as db:  # stored before ratings were kept: fetched once more
        t = (await db.execute(select(Title).where(Title.tmdb_id == 9107))).scalar_one()
        t.extra = {k: v for k, v in t.extra.items() if k not in ("seasonRatings", "episodeRatings")}
        await db.commit()
    svc.clear_memo()
    calls = show.call_count
    assert await both() == (8.4, 8.4, [9.1, None])
    assert await both() == (8.4, 8.4, [9.1, None]) and show.call_count == calls + 1


async def test_my_list(client, user, tmdb):
    fake_show(tmdb, 9201, {1: [OLD[0], day(3)]}, name="Soon")  # next episode in 3 days
    fake_show(tmdb, 9202, {1: OLD}, status="Ended", name="Done")
    fake_show(tmdb, 9203, {1: OLD}, name="Watched show")
    async with sessionmaker()() as db:
        for tid in (9202, 9201):
            t = await svc.ensure_title(db, ItemId("show", tid))
            db.add(Follow(user_id=user.id, title_id=t.id))
        db.add(WatchlistEntry(user_id=user.id, item_id="m603"))
        await db.commit()
    await add_progress(user.id, "m603", pos=1_000_000, dur=8_000_000, ago_min=1)  # in progress
    await add_progress(user.id, "s9203:1:1", watched=True, ago_min=5)
    await add_progress(user.id, "s9203:1:2", watched=True, ago_min=3)  # same show: one card
    await add_progress(user.id, "s1399:1:1", watched=True, ago_min=10)

    d = (await client.get("/v1/mylist", headers=H(user))).json()
    rows = {r["id"]: r for r in d["rows"]}
    assert [r["id"] for r in d["rows"]] == ["continue", "watchlist", "following", "history"]
    assert [c["id"] for c in rows["continue"]["items"]] == ["m603"]
    assert [c["id"] for c in rows["watchlist"]["items"]] == ["m603"] and rows["watchlist"]["browse"] == "/v1/watchlist"
    follow = rows["following"]["items"]
    assert [c["id"] for c in follow] == ["s9201", "s9202"]  # soonest next episode first
    assert follow[0]["subtitle"] == "Next: S1 · E2" and follow[0]["airDate"] == day(3)
    assert follow[1]["subtitle"] == "Ended" and follow[1]["airDate"] is None
    assert [c["id"] for c in rows["history"]["items"]] == ["s9203", "s1399"]
    assert rows["history"]["style"] == "poster" and rows["following"]["style"] == "landscape"


async def test_my_list_empty(client, user, tmdb):
    assert (await client.get("/v1/mylist", headers=H(user))).json() == {"rows": []}


async def test_tmdb_failures_say_what_to_do(client, user, respx_mock):
    """What people read when TMDB refuses the key or is down: a next step, no paths or exception names."""
    pages = (
        "/v1/browse/movie",
        "/v1/browse/show?genre=18",
        "/v1/search?q=x",
        "/v1/items/m5",
        "/v1/people/p5",
        "/v1/genres",
    )
    any_tmdb = respx_mock.route(host="api.themoviedb.org")
    any_tmdb.respond(401, json={"status_message": "Invalid API key: You must be granted a valid key."})
    for path in pages:
        r = await client.get(path, headers=H(user))
        assert r.status_code == 502 and r.json()["type"] == "upstream_error", path
        assert r.json()["detail"] == (
            "TMDB refused this server's key. Whoever runs the server can put a new one in .env."
        ), path
    for answer in (httpx.Response(500, text="boom"), httpx.ConnectError("no route")):
        any_tmdb.mock(**({"return_value": answer} if isinstance(answer, httpx.Response) else {"side_effect": answer}))
        for path in pages:
            r = await client.get(path, headers=H(user))
            assert r.status_code == 502, path
            assert r.json()["detail"] == "The server can't get titles from TMDB right now. Try again in a minute."
    home = (await client.get("/v1/home", headers=H(user))).json()
    assert home == {"hero": [], "rows": []}  # the web app shows a message for this
    any_tmdb.respond(404, json={})
    for path in ("/v1/items/m5", "/v1/people/p5"):
        r = await client.get(path, headers=H(user))
        assert r.status_code == 404 and "/movie" not in r.text and "/person" not in r.text
