"""Recommended for you: seeds, weighting, scoring, CLI import."""

import json
from datetime import timedelta

from app.catalog import recs
from app.db import sessionmaker
from app.models import Progress, TasteSeed, Title, utcnow


def test_weight_prefers_recent_and_repeated():
    now = utcnow()
    assert recs.weight(1, now, now) == 1.0
    assert recs.weight(10, now, now) > recs.weight(1, now, now)
    assert abs(recs.weight(1, now - timedelta(days=recs.HALF_LIFE_DAYS), now) - 0.5) < 1e-9


def test_score_sums_across_seeds_and_skips_excluded():
    a = {"kind": "movie", "tmdb": 1}
    b = {"kind": "show", "tmdb": 2}
    c = {"kind": "movie", "tmdb": 3}
    lists = {"m10": (1.0, [a, b]), "m11": (1.0, [b, c]), "s12": (0.5, [c])}
    ranked = recs.score(lists, exclude={"m3"})
    assert [k for k, _, _ in ranked] == ["s2", "m1"]  # b recommended twice beats a once; c is excluded


async def test_seeds_combine_progress_and_imported_history(user):
    now = utcnow()
    async with sessionmaker()() as db:
        db.add_all(
            [
                Progress(user_id=user.id, item_id="s1399:1:1", watched=True, updated_at=now),
                Progress(user_id=user.id, item_id="s1399:1:2", watched=True, updated_at=now),
                Progress(user_id=user.id, item_id="m604", position_ms=60_000, updated_at=now),  # 1 min: not a seed
                TasteSeed(user_id=user.id, item_id="m603", source="plex", plays=3, last_at=now - timedelta(days=30)),
            ]
        )
        await db.commit()
        seeds, watched = await recs.seeds_for(db, user.id)
    assert set(seeds) == {"s1399", "m603"} and watched == {"s1399", "m603"}
    assert seeds["s1399"] > recs.weight(1, now, now)  # two episodes


async def test_no_history_falls_back_to_library(user):
    async with sessionmaker()() as db:
        db.add(Title(kind="movie", tmdb_id=27205, title="Inception", library_added_at=utcnow()))
        db.add(Title(kind="movie", tmdb_id=1, title="not in library"))
        await db.commit()
        seeds, watched = await recs.seeds_for(db, user.id)
    assert set(seeds) == {"m27205"} and watched == set()


async def test_import_taste_cli(user, tmp_path, monkeypatch):
    from app import cli
    from app.catalog import service as catalog

    fetched = []

    async def fetch_title_body(kind, tmdb_id):
        fetched.append(("m" if kind == "movie" else "s") + str(tmdb_id))
        return {}

    async def upsert(db, kind, tmdb_id, body, existing):
        return None

    monkeypatch.setattr(catalog, "fetch_title_body", fetch_title_body)
    monkeypatch.setattr(catalog, "_upsert_title", upsert)
    f = tmp_path / "plex.jsonl"
    f.write_text(
        "\n".join(
            json.dumps(x)
            for x in [
                {"kind": "movie", "tmdbId": 603, "plays": 2, "lastViewedAt": 1_700_000_000, "title": "The Matrix"},
                {"kind": "show", "tmdbId": 1396, "plays": 40, "lastViewedAt": 1_700_000_500},
                {"kind": "episode", "tmdbId": 5},
            ]
        )
    )
    await cli._import_taste(str(f), user.username, "plex")
    await cli._import_taste(str(f), user.username, "plex")  # re-import replaces, doesn't duplicate
    async with sessionmaker()() as db:
        rows = (await db.execute(TasteSeed.__table__.select())).all()
    assert sorted(r.item_id for r in rows) == ["m603", "s1396"]
    assert fetched.count("m603") == 2


def test_score_caps_each_seed_alternates_kinds_and_skips_foreign_shows():
    many = [{"kind": "show", "tmdb": i, "lang": "ja"} for i in range(1, 9)] + [
        {"kind": "show", "tmdb": 50, "lang": "en"}
    ]
    lists = {
        "s1": (5.0, [{"kind": "show", "tmdb": 100 + i, "lang": "en"} for i in range(6)]),  # heavy seed
        "m2": (1.0, [{"kind": "movie", "tmdb": 200 + i} for i in range(4)]),
        "s3": (1.0, many),
    }
    keys = [k for k, _, _ in recs.score(lists, set(), ["en"])]
    assert sum(k.startswith("s10") for k in keys) == recs.PER_SEED_MAX
    assert "s50" in keys and not any(k in keys for k in ("s1", "s2", "s3"))  # Japanese originals skipped
    assert keys[:4] == ["s100", "m200", "s101", "m201"]  # alternating


async def test_kids_and_grown_up_recommendations_are_separate(user):
    from app.catalog import tmdb_map

    now = utcnow()

    def m(tmdb, genres, kind="movie"):
        return {"kind": kind, "tmdb": tmdb, "title": f"t{tmdb}", "genres": genres}

    async with sessionmaker()() as db:
        db.add_all(
            [
                Title(
                    kind="movie",
                    tmdb_id=1,
                    title="Grinch",
                    genres=[{"id": 10751, "name": "Family"}],
                    extra={"similar": [m(11, [10751]), m(12, [35])]},
                ),
                Title(
                    kind="movie",
                    tmdb_id=2,
                    title="Heat",
                    genres=[{"id": 80, "name": "Crime"}],
                    extra={"similar": [m(21, [80]), m(22, [10751, 35])]},
                ),
                TasteSeed(user_id=user.id, item_id="m1", source="plex", plays=1, last_at=now),
                TasteSeed(user_id=user.id, item_id="m2", source="plex", plays=1, last_at=now),
            ]
        )
        await db.commit()
        grown = [c.id for c in await recs.recommended(db, user.id)]
        kids = [c.id for c in await recs.recommended(db, user.id, kids=True)]
    assert grown == ["m21"]  # from Heat only, and not the family film it suggests
    assert kids == ["m11"]  # from The Grinch only, and only family picks
    assert tmdb_map._min_result({"id": 5, "genre_ids": [16, 10751]}, "movie")["genres"] == [16, 10751]


async def test_curator_row_is_what_the_curator_watched_for_everyone(user, admin, monkeypatch):
    from app import config

    monkeypatch.setenv("CURATOR_USERNAME", admin.username)
    config.get_settings.cache_clear()
    now = utcnow()
    async with sessionmaker()() as db:
        db.add_all(
            [
                Title(
                    kind="movie",
                    tmdb_id=603,
                    title="The Matrix",
                    genres=[{"id": 28, "name": "Action"}],
                    metadata_updated_at=now,
                ),
                Title(
                    kind="show",
                    tmdb_id=1396,
                    title="Breaking Bad",
                    genres=[{"id": 18, "name": "Drama"}],
                    metadata_updated_at=now,
                ),
                Title(
                    kind="movie",
                    tmdb_id=360920,
                    title="The Grinch",
                    genres=[{"id": 10751, "name": "Family"}],
                    metadata_updated_at=now,
                ),
                Title(kind="movie", tmdb_id=27205, title="Inception", genres=[], metadata_updated_at=now),
                Title(
                    kind="show",
                    tmdb_id=60572,
                    title="Pokémon",
                    genres=[{"id": 16, "name": "Animation"}],
                    original_language="ja",
                    metadata_updated_at=now,
                ),
                TasteSeed(user_id=admin.id, item_id="s60572", source="plex", plays=9, last_at=now),  # anime: left out
                TasteSeed(user_id=admin.id, item_id="m603", source="plex", plays=1, last_at=now - timedelta(days=9)),
                TasteSeed(user_id=admin.id, item_id="m360920", source="plex", plays=3, last_at=now),  # kids: left out
                Progress(user_id=admin.id, item_id="s1396:1:1", watched=True, updated_at=now - timedelta(days=1)),
                Progress(user_id=admin.id, item_id="s1396:1:2", position_ms=60_000, updated_at=now),  # 1 min: no
                Progress(user_id=admin.id, item_id="m27205", position_ms=5 * 60_000, updated_at=now),  # 5 min: no
                Progress(user_id=user.id, item_id="m27205", watched=True, updated_at=now),  # someone else's: no
            ]
        )
        await db.commit()
        assert await recs.curator_ids(db) == ["s1396", "m603"]
        cards = await recs.curator_picks(db, user.id)  # shown to other users too
        assert await recs.curator_picks(db, admin.id) == []  # not to the curator: it's their own history
        assert [c.id for c in await recs.curator_picks(db, user.id, {"m603"})] == ["s1396"]  # minus what you've seen
    assert [c.id for c in cards] == ["s1396", "m603"]


async def test_curator_row_is_off_without_a_name(user, set_env):
    set_env(CURATOR_USERNAME="")
    async with sessionmaker()() as db:
        assert await recs.curator_picks(db, user.id) == []
