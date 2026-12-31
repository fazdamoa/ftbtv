"""acquisition.service end to end with Comet + TorBox mocked (respx) and catalog monkeypatched."""

import asyncio
from datetime import date, timedelta

import httpx
import pytest
import respx
from sqlalchemy import func, select

from app.ids import ItemId
from app.schemas import DeviceProfile

TB = "https://api.torbox.app/v1/api"
COMET = "http://comet.test"

PHONE = DeviceProfile(
    model="Pixel 8",
    form_factor="phone",
    max_width=2400,
    max_height=1080,
    video_codecs=["h264", "hevc"],
    hdr=["hdr10"],
    audio_decode=["aac", "ac3", "eac3", "opus", "mp3", "flac"],
    containers=["mkv", "mp4", "webm"],
    quality="balanced",
)
TV = DeviceProfile(
    model="Shield",
    form_factor="tv",
    max_width=3840,
    max_height=2160,
    video_codecs=["h264", "hevc", "vp9"],
    hdr=["hdr10", "hdr10plus", "hlg", "dv"],
    dolby_vision_profiles=[5, 8],
    audio_decode=["aac", "ac3", "eac3", "flac", "opus", "mp3"],
    audio_passthrough=["ac3", "eac3", "dts", "dtshd", "truehd"],
    containers=["mkv", "mp4", "webm", "ts"],
    quality="best",
)

H_REMUX, H_WEB, H_YTS, H_PACK, H_MULTI, H_UNC = (c * 40 for c in "abcdef")
REMUX = "The Matrix 1999 UHD BluRay 2160p TrueHD Atmos 7 1 DV HEVC REMUX-FraMeSToR"
WEB = "The.Matrix.1999.1080p.MAX.WEB-DL.DDP5.1.Atmos.H.264-TURG"
YTS = "The Matrix (1999) [1080p] [BluRay] [YTS.MX]"
UNC = "The.Matrix.1999.1080p.AMZN.WEB-DL.DDP5.1.H.264-GPRS"


def stream(h, title, size=10**9, seeders=10, idx=0):
    return {
        "name": "Comet",
        "description": f"📄 {title}\n👤 {seeders} 💾 1 GB",
        "infoHash": h,
        "fileIdx": idx,
        "behaviorHints": {"filename": title, "videoSize": size},
    }


def movie_files(title, ext="mkv", size=8 * 10**9):
    return [
        {
            "id": 0,
            "name": f"{title}/{title}.{ext}",
            "short_name": f"{title}.{ext}",
            "size": size,
            "mimetype": "video/x-matroska",
        },
        {"id": 1, "name": f"{title}/Sample/sample.{ext}", "short_name": f"sample.{ext}", "size": 10**6},
    ]


class FakeTorbox:
    """Stateful TorBox mock: cache, account torrents, add counter."""

    def __init__(self, router: respx.MockRouter):
        self.cached: dict[str, tuple[str, list[dict]]] = {}
        self.account: dict[int, dict] = {}
        self.adds: list[str] = []
        self.next_id = 500
        self.uncached_progress: list[float] = []
        router.get(f"{TB}/torrents/checkcached").mock(side_effect=self._check)
        router.post(f"{TB}/torrents/createtorrent").mock(side_effect=self._add)
        router.get(f"{TB}/torrents/mylist").mock(side_effect=self._mylist)
        router.get(f"{TB}/torrents/requestdl").mock(
            return_value=httpx.Response(200, json={"success": True, "data": "https://cdn.example/x.mkv"})
        )

    def cache(self, h, name, files):
        self.cached[h] = (name, files)

    def put(self, tid, h, name, files, state="cached", progress=1.0):
        self.account[tid] = {
            "id": tid,
            "hash": h,
            "name": name,
            "size": sum(f["size"] for f in files),
            "download_state": state,
            "cached": state == "cached",
            "progress": progress,
            "files": files,
        }

    def _check(self, request):
        hashes = request.url.params["hash"].split(",")
        data = [
            {"hash": h, "name": self.cached[h][0], "size": 1, "files": self.cached[h][1]}
            for h in hashes
            if h in self.cached
        ]
        return httpx.Response(200, json={"success": True, "data": data})

    def _add(self, request):
        body = request.content.decode()
        h = body.split("btih%3A")[1][:40]
        self.adds.append(h)
        for t in self.account.values():
            if t["hash"] == h:
                return httpx.Response(200, json={"success": True, "data": {"torrent_id": t["id"]}})
        tid = self.next_id
        self.next_id += 1
        if h in self.cached:
            name, files = self.cached[h]
            self.put(tid, h, name, files)
        else:
            self.put(tid, h, "downloading", [], state="downloading", progress=0.0)
        return httpx.Response(200, json={"success": True, "data": {"torrent_id": tid}})

    def _mylist(self, request):
        tid = request.url.params.get("id")
        if tid is None:
            return httpx.Response(200, json={"success": True, "data": list(self.account.values())})
        t = self.account.get(int(tid))
        if t is None:
            return httpx.Response(404, json={"success": False, "error": "NOT_FOUND", "detail": "not found"})
        if t["download_state"] != "cached" and self.uncached_progress:
            p = self.uncached_progress.pop(0)
            t["progress"] = p
            if p >= 1:
                t["download_state"] = "completed"
                t["files"] = movie_files(UNC)
        return httpx.Response(200, json={"success": True, "data": t})


@pytest.fixture
async def env(monkeypatch):
    import app.clients.torbox as torbox_mod
    from app import config
    from app.acquisition import acquire, search, service
    from app.acquisition.providers import comet

    monkeypatch.setenv("TORBOX_MAX_RPS", "0")
    monkeypatch.setenv("COMET_MAX_RPS", "0")
    monkeypatch.setenv("COMET_URL", COMET)
    config.get_settings.cache_clear()
    torbox_mod._client = None
    comet._comet = None
    search.clear_cache()
    acquire.reset_account_index()
    acquire.set_account_index([])  # fresh & empty: no list_torrents call
    service._item_locks.clear()
    monkeypatch.setattr(service, "REQUEST_POLL_SECONDS", 0.01)
    with respx.mock(assert_all_called=False) as router:
        env = type("Env", (), {})()
        env.tb = FakeTorbox(router)
        env.streams = {}
        env.comet_calls = 0

        def comet_side(request):
            env.comet_calls += 1
            key = request.url.path.rsplit("/", 1)[-1].removesuffix(".json")
            return httpx.Response(200, json={"streams": env.streams.get(key, [])})

        router.get(url__startswith=COMET).mock(side_effect=comet_side)
        yield env
    # let background tasks settle so they don't leak into the next test's DB
    await asyncio.gather(*list(service._background), return_exceptions=True)


@pytest.fixture
def catalog(monkeypatch):
    """Stand-in for the catalog service (TMDB-free)."""
    from app.catalog import service as cat
    from app.deps import ProblemError
    from app.models import Episode, Title, utcnow

    META = {
        ("movie", 603): dict(imdb_id="tt0133093", title="The Matrix", year=1999, runtime_min=136),
        ("show", 1399): dict(imdb_id="tt0944947", title="Game of Thrones", year=2011, runtime_min=55),
    }

    async def ensure_title(db, item):
        kind = "movie" if item.kind == "movie" else "show"
        t = (
            await db.execute(select(Title).where(Title.kind == kind, Title.tmdb_id == item.tmdb_id))
        ).scalar_one_or_none()
        if t is None:
            if (kind, item.tmdb_id) not in META:
                raise ProblemError(404, "not_found", "No such title")
            t = Title(kind=kind, tmdb_id=item.tmdb_id, original_language="en", **META[(kind, item.tmdb_id)])
            db.add(t)
            await db.flush()
        return t

    async def ensure_season_episodes(db, show, season):
        if season > 2:
            raise ProblemError(404, "not_found", "No such season")
        rows = list(
            (await db.execute(select(Episode).where(Episode.title_id == show.id, Episode.season == season))).scalars()
        )
        have = {e.number for e in rows}
        for n in range(1, 11):
            if n not in have:
                e = Episode(title_id=show.id, season=season, number=n, air_date="2011-04-17", runtime_min=55)
                db.add(e)
                rows.append(e)
        await db.flush()
        return sorted(rows, key=lambda e: e.number)

    async def ensure_episode(db, item):
        show = await ensure_title(db, item)
        for e in await ensure_season_episodes(db, show, item.season):
            if e.number == item.episode:
                return e
        raise ProblemError(404, "not_found", "No such episode")

    async def mark_in_library(db, title):
        if title.library_added_at is None:
            title.library_added_at = utcnow()

    for name, fn in dict(
        ensure_title=ensure_title,
        ensure_episode=ensure_episode,
        ensure_season_episodes=ensure_season_episodes,
        mark_in_library=mark_in_library,
    ).items():
        monkeypatch.setattr(cat, name, fn)


MATRIX = ItemId("movie", 603)
GOT_3 = ItemId("episode", 1399, 1, 3)


def matrix_streams(env):
    env.streams["tt0133093"] = [
        stream(H_REMUX, REMUX, 57 * 10**9),
        stream(H_WEB, WEB, 7 * 10**9),
        stream(H_YTS, YTS, 2 * 10**9),
        stream(H_UNC, UNC, 8 * 10**9),
    ]
    env.tb.cache(H_REMUX, REMUX, movie_files(REMUX, size=57 * 10**9))
    env.tb.cache(H_WEB, WEB, movie_files(WEB, size=7 * 10**9))
    env.tb.cache(H_YTS, YTS, movie_files(YTS, ext="mp4", size=2 * 10**9))


async def _db():
    from app.db import sessionmaker

    return sessionmaker()()


async def test_play_movie_phone_adds_cached_webdl_then_reuses_library(env, catalog, user):
    from app.acquisition import service
    from app.models import Title, Torrent, Version

    matrix_streams(env)
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
        assert isinstance(res, service.Ready), res
        v = res.version
        assert v.release_name == WEB and v.file_id == 0 and v.status == "ok" and v.probe_status == "pending"
        assert v.resolution == "1080p" and v.video_codec == "h264" and v.audio == ["eac3", "atmos"]
        assert v.container == "mkv" and v.source == "ftbtv"
        assert res.source.source_id == f"v{v.id}" and res.source.in_library and res.source.playable
        assert res.source.label == "1080p · WEB-DL · DD+ Atmos 5.1"
        t = (await db.execute(select(Torrent))).scalar_one()
        assert t.infohash == H_WEB and t.added_by == "ftbtv" and t.torbox_id == 500 and t.files
        assert (await db.execute(select(Title))).scalar_one().library_added_at is not None
    assert env.tb.adds == [H_WEB]
    calls = env.comet_calls
    async with await _db() as db:
        res2 = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
        assert isinstance(res2, service.Ready) and res2.version.id == v.id
        assert (await db.execute(select(func.count(Version.id)))).scalar_one() == 1
    assert env.comet_calls == calls and env.tb.adds == [H_WEB]


async def test_play_movie_tv_picks_remux(env, catalog, user):
    from app.acquisition import service

    matrix_streams(env)
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, TV, "local")
    assert isinstance(res, service.Ready)
    assert res.version.release_name == REMUX and res.version.hdr == ["dv"] and res.version.dv_profile == 7
    assert env.tb.adds == [H_REMUX]


async def test_torbox_failure_during_the_cache_check_is_a_clean_error(env, catalog, user, monkeypatch):
    """No unhandled error (500) when TorBox refuses the key, rate-limits or is down: 502, or what the library has."""
    from app.acquisition import search, service
    from app.clients.torbox import TorboxError
    from app.deps import ProblemError

    matrix_streams(env)

    async def refuse(*a, **k):
        raise TorboxError("RATE_LIMITED", "slow down", 429)

    real = search.pick_cached
    monkeypatch.setattr(search, "pick_cached", refuse)
    async with await _db() as db:
        with pytest.raises(ProblemError) as e:
            await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
        assert e.value.status == 502 and e.value.type == "upstream_error"
    assert env.tb.adds == []

    monkeypatch.setattr(search, "pick_cached", real)
    async with await _db() as db:  # puts the 1080p version in the library
        assert isinstance(await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local"), service.Ready)
    monkeypatch.setattr(search, "pick_cached", refuse)
    async with await _db() as db:  # the TV would like something better, but what's there still plays
        res = await service.resolve_for_play(db, user.id, MATRIX, TV, "local")
    assert isinstance(res, service.Ready) and res.version.release_name == WEB


async def test_play_cast_picks_mp4_or_compatible_mkv(env, catalog, user):
    from app.acquisition import service

    matrix_streams(env)
    env.tb.cached.pop(H_WEB)
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "cast")
    assert isinstance(res, service.Ready) and res.version.container == "mp4"


async def test_reuses_existing_torrent_row_and_account_hash(env, catalog, user):
    from app.acquisition import acquire, service
    from app.clients.torbox import TorboxTorrent
    from app.models import Torrent

    matrix_streams(env)
    env.tb.put(77, H_WEB, WEB, movie_files(WEB, size=7 * 10**9))
    async with await _db() as db:
        db.add(Torrent(infohash=H_WEB, torbox_id=77, name=WEB, added_by="import"))
        await db.commit()
        res = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
        assert isinstance(res, service.Ready)
        t = (await db.execute(select(Torrent))).scalar_one()
        assert t.torbox_id == 77 and t.added_by == "import"
    assert env.tb.adds == []

    # hash already in the account (added some other way) but not in our DB: reuse via the account index
    env.tb.put(88, H_REMUX, REMUX, movie_files(REMUX, size=57 * 10**9))
    acquire.set_account_index([TorboxTorrent.from_api(env.tb.account[88])])
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, TV, "local", exclude_source_ids=[f"h{H_WEB}"])
        assert isinstance(res, service.Ready) and res.version.release_name == REMUX
    assert env.tb.adds == []


async def test_season_pack_creates_versions_for_every_episode(env, catalog, user):
    from app.acquisition import service
    from app.models import Version

    pack = "Game.of.Thrones.S01.1080p.BluRay.x265-PSA"
    files = [
        {
            "id": 10 + n,
            "name": f"{pack}/Game.of.Thrones.S01E{n:02d}.1080p.BluRay.x265-PSA.mkv",
            "short_name": f"Game.of.Thrones.S01E{n:02d}.1080p.BluRay.x265-PSA.mkv",
            "size": 10**9 + n,
        }
        for n in range(1, 11)
    ] + [{"id": 99, "name": f"{pack}/Sample/sample.mkv", "short_name": "sample.mkv", "size": 5}]
    env.streams["tt0944947:1:3"] = [stream(H_PACK, pack, 10**9, idx=12)]
    env.tb.cache(H_PACK, pack, files)
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, GOT_3, PHONE, "local")
        assert isinstance(res, service.Ready), res
        assert res.version.file_id == 13 and res.version.file_name.endswith("S01E03.1080p.BluRay.x265-PSA.mkv")
        assert (await db.execute(select(func.count(Version.id)))).scalar_one() == 10
    # next episode is already in the library: no search, no add
    calls = env.comet_calls
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, ItemId("episode", 1399, 1, 4), PHONE, "local")
        assert isinstance(res, service.Ready) and res.version.file_id == 14
    assert env.comet_calls == calls and len(env.tb.adds) == 1


async def test_multi_episode_file_versions(env, catalog, user):
    from app.acquisition import service
    from app.models import Version

    name = "Game.of.Thrones.S01E03-E04.1080p.WEB-DL.DDP5.1.H.264-GRP"
    fname = "Game.of.Thrones.S01E03E04.1080p.WEB-DL.DDP5.1.H.264-GRP.mkv"
    env.streams["tt0944947:1:3"] = [stream(H_MULTI, name)]
    env.tb.cache(H_MULTI, name, [{"id": 4, "name": f"{name}/{fname}", "short_name": fname, "size": 2 * 10**9}])
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, GOT_3, PHONE, "local")
        assert isinstance(res, service.Ready)
        rows = list((await db.execute(select(Version))).scalars())
        assert len(rows) == 2 and {r.file_id for r in rows} == {4}
        assert len({r.episode_id for r in rows}) == 2


async def test_pending_when_over_budget(env, catalog, user):
    from app.acquisition import service
    from app.acquisition.providers import comet
    from app.models import Job

    matrix_streams(env)
    real = comet.CometProvider.search

    async def slow(self, item, meta):
        await asyncio.sleep(0.3)
        return await real(self, item, meta)

    comet.CometProvider.search = slow
    try:
        async with await _db() as db:
            res = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local", budget_seconds=0.05)
            assert isinstance(res, service.Pending)
            assert res.job.status == "searching" and res.job.kind == "play" and res.job.item_id == "m603"
            job_id = res.job.id
        await asyncio.gather(*list(service._background))
        await asyncio.gather(*list(service._background))
    finally:
        comet.CometProvider.search = real
    async with await _db() as db:
        job = await db.get(Job, job_id)
        assert job.status == "ready" and job.version_id is not None
        # re-POST /v1/play now hits the library
        res = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
        assert isinstance(res, service.Ready) and res.version.id == job.version_id


async def test_no_source_lists_uncached_candidates(env, catalog, user):
    from app.acquisition import service

    env.streams["tt0133093"] = [stream(H_UNC, UNC), stream(H_REMUX, REMUX)]
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
    assert isinstance(res, service.NoSource)
    assert "No cached release" in res.detail
    assert [c.source_id for c in res.candidates] == [f"h{H_UNC}"]  # remux not playable on the phone
    assert env.tb.adds == []


async def test_exclude_and_forced_source(env, catalog, user):
    from app.acquisition import service

    matrix_streams(env)
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local", exclude_source_ids=[f"h{H_WEB}"])
        assert isinstance(res, service.Ready) and res.version.release_name == YTS
        # excluding the library version also excludes its torrent hash
        res2 = await service.resolve_for_play(
            db, user.id, MATRIX, PHONE, "local", exclude_source_ids=[f"v{res.version.id}"]
        )
        assert isinstance(res2, service.Ready) and res2.version.release_name == WEB
        # force a specific search result / library version
        res3 = await service.resolve_for_play(db, user.id, MATRIX, TV, "local", source_id=f"h{H_YTS}")
        assert isinstance(res3, service.Ready) and res3.version.release_name == YTS
        res4 = await service.resolve_for_play(db, user.id, MATRIX, TV, "local", source_id=f"v{res2.version.id}")
        assert isinstance(res4, service.Ready) and res4.version.id == res2.version.id
        res5 = await service.resolve_for_play(db, user.id, MATRIX, TV, "local", source_id=f"h{H_UNC}")
        assert isinstance(res5, service.NoSource) and "isn't cached" in res5.detail
    assert env.tb.adds == [H_YTS, H_WEB]


async def test_list_sources(env, catalog, user):
    from app.acquisition import service

    matrix_streams(env)
    async with await _db() as db:
        await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")  # WEB into the library
        src = await service.list_sources(db, MATRIX, PHONE, "local")
    ids = [s.source_id for s in src]
    assert ids[0].startswith("v") and src[0].in_library and src[0].release_name == WEB
    assert f"h{H_WEB}" not in ids  # not duplicated
    assert [s.playable for s in src] == sorted([s.playable for s in src], reverse=True)
    remux = next(s for s in src if s.source_id == f"h{H_REMUX}")
    assert not remux.playable and remux.cached and remux.reason
    assert remux.label == "2160p · Remux · DV · TrueHD Atmos 7.1"
    unc = next(s for s in src if s.source_id == f"h{H_UNC}")
    assert unc.playable and not unc.cached


async def test_request_uncached_polls_until_done(env, catalog, user):
    from app.acquisition import service
    from app.models import Job, Torrent

    env.streams["tt0133093"] = [stream(H_UNC, UNC, seeders=40)]
    env.tb.uncached_progress = [0.25, 0.8, 1.0]
    async with await _db() as db:
        job = await service.create_request(db, user.id, MATRIX)
        assert job.kind == "request" and job.status == "queued"
        job_id = job.id
    for _ in range(3):
        await asyncio.gather(*list(service._background))
    async with await _db() as db:
        job = await db.get(Job, job_id)
        assert job.status == "ready", job.message
        assert job.progress == 1.0 and job.version_id and job.torrent_id
        t = await db.get(Torrent, job.torrent_id)
        assert t.infohash == H_UNC and t.added_by == "ftbtv"
    assert env.tb.adds == [H_UNC]


async def test_request_prefers_cached(env, catalog, user):
    from app.acquisition import service
    from app.models import Job

    matrix_streams(env)
    async with await _db() as db:
        job_id = (await service.create_request(db, user.id, MATRIX)).id
    await asyncio.gather(*list(service._background))
    async with await _db() as db:
        job = await db.get(Job, job_id)
        assert job.status == "ready" and job.version_id
    assert env.tb.adds == [H_REMUX]  # 'tv best'


async def test_ensure_torrent_live_and_file_id_for(env, catalog, user):
    from app.acquisition import service
    from app.models import Torrent, Version

    matrix_streams(env)
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
        v = res.version
        t = await db.get(Torrent, v.torrent_id)
        assert await service.ensure_torrent_live(db, t) == 500
        # torrent vanished (deleted from the account); re-add gets a new id and new file ids
        del env.tb.account[500]
        name = WEB
        env.tb.cache(
            H_WEB,
            WEB,
            [
                {"id": 7, "name": f"{name}/extra.txt", "short_name": "extra.txt", "size": 1},
                {"id": 8, "name": f"{name}/{name}.mkv", "short_name": f"{name}.mkv", "size": 7 * 10**9},
            ],
        )
        tid = await service.ensure_torrent_live(db, t)
        assert tid == 501
        await db.refresh(v)
        await db.refresh(t)
        assert t.torbox_id == 501 and v.file_id == 8
        # stale file id on a version → matched by name
        v.file_id = 0
        await db.commit()
        assert await service.file_id_for(db, v) == 8
        await db.refresh(v)
        assert v.file_id == 8
        # gone and not cached → versions missing
        del env.tb.account[501]
        env.tb.cached.pop(H_WEB)
        assert await service.ensure_torrent_live(db, t) is None
        await db.refresh(v)
        await db.refresh(t)
        assert v.status == "missing" and t.state == "missing"
        assert (await db.execute(select(func.count(Version.id)).where(Version.status == "ok"))).scalar_one() == 0


async def test_heal_missing_torrent_without_ids(env, catalog, user):
    """No TorBox ids known yet: torbox_id NULL, state 'missing', file ids None, Version.file_id = -1."""
    from app.acquisition import probe, service
    from app.models import Title, Torrent, Version

    fname = f"{WEB}.mkv"
    env.tb.cache(
        H_WEB,
        WEB,
        [
            {"id": 3, "name": f"{WEB}/Sample/sample.mkv", "short_name": "sample.mkv", "size": 10},
            {"id": 4, "name": f"{WEB}/{fname}", "short_name": fname, "size": 7 * 10**9},
        ],
    )
    async with await _db() as db:
        title = Title(kind="movie", tmdb_id=603, imdb_id="tt0133093", title="The Matrix")
        t = Torrent(
            infohash=H_WEB,
            torbox_id=None,
            name=WEB,
            state="missing",
            added_by="import",
            files=[{"id": None, "name": f"{WEB}/{fname}", "short_name": fname, "size": 7 * 10**9}],
        )
        db.add_all([title, t])
        await db.flush()
        v = Version(
            title_id=title.id,
            torrent_id=t.id,
            file_id=-1,
            file_name=fname,
            size=7 * 10**9,
            release_name=WEB,
            source="import",
        )
        db.add(v)
        await db.commit()
        assert await service.file_id_for(db, v) == -1  # not healed yet: nothing to map to
        assert await probe.probe_pending() == 0  # missing torrents are not probed (stay pending)
        assert await service.ensure_torrent_live(db, t) == 500
        await db.refresh(v)
        await db.refresh(t)
        assert t.torbox_id == 500 and t.state == "cached" and v.file_id == 4 and v.status == "ok"
        assert await service.file_id_for(db, v) == 4
    assert env.tb.adds == [H_WEB]


async def test_tv_upgrades_low_res_library_version(env, catalog, user):
    from app.acquisition import service

    matrix_streams(env)
    async with await _db() as db:
        phone = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
        assert phone.version.release_name == WEB
        # 4K TV: the 1080p library version is below the display, a cached remux is better → added
        tv = await service.resolve_for_play(db, user.id, MATRIX, TV, "local")
        assert isinstance(tv, service.Ready) and tv.version.release_name == REMUX
        # now the library holds a 2160p version: no further search
        calls = env.comet_calls
        again = await service.resolve_for_play(db, user.id, MATRIX, TV, "local")
        assert again.version.id == tv.version.id and env.comet_calls == calls
        # phone still gets its WEB-DL from the library (remux isn't playable there)
        assert (await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")).version.id == phone.version.id
    assert env.tb.adds == [H_WEB, H_REMUX]


async def test_tv_keeps_library_when_nothing_better_cached(env, catalog, user):
    from app.acquisition import service

    matrix_streams(env)
    async with await _db() as db:
        phone = await service.resolve_for_play(db, user.id, MATRIX, PHONE, "local")
        env.tb.cached.pop(H_REMUX)
        tv = await service.resolve_for_play(db, user.id, MATRIX, TV, "local")
        assert isinstance(tv, service.Ready) and tv.version.id == phone.version.id
    assert env.tb.adds == [H_WEB]


async def test_create_request_reuses_active_job(monkeypatch, user, admin):
    """Two requests for the same item share one download job, visible to both users."""
    from app.acquisition import service as acq
    from app.db import sessionmaker
    from app.ids import parse_item_id

    async def noop(*_a, **_k):
        return None, None

    monkeypatch.setattr(acq, "_ensure_item", noop)
    monkeypatch.setattr(acq, "spawn", lambda coro: coro.close())
    async with sessionmaker()() as db:
        j1 = await acq.create_request(db, user.id, parse_item_id("m603"))
        j2 = await acq.create_request(db, admin.id, parse_item_id("m603"))
        j3 = await acq.create_request(db, user.id, parse_item_id("m604"))
    assert j1.id == j2.id and j3.id != j1.id


async def test_download_respects_resolution_and_size_limits(env, catalog, user):
    from app.acquisition import service

    matrix_streams(env)
    dl = TV.model_copy(update={"max_width": 1920, "max_height": 1080, "max_size_bytes": 10 * 10**9})
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, dl, "download")
    assert isinstance(res, service.Ready) and res.version.release_name == WEB  # not the 57 GB 2160p remux
    small = dl.model_copy(update={"max_size_bytes": 5 * 10**9})
    async with await _db() as db:
        res = await service.resolve_for_play(db, user.id, MATRIX, small, "download")
        assert isinstance(res, service.Ready) and res.version.release_name == YTS
        srcs = await service.list_sources(db, MATRIX, small, "download")
    web = next(s for s in srcs if s.release_name == WEB)
    assert not web.playable and "5 GB download limit" in web.reason


def test_download_size_limit_unit():
    from app.acquisition import device as dev
    from app.acquisition.parsing import parse_release

    a, _ = parse_release(WEB)
    d = PHONE.model_copy(update={"max_size_bytes": 10**9})
    assert dev.playability(a, d, "download", 2 * 10**9)[0] is False
    assert dev.playability(a, d, "download", None)[0] is True  # unknown size (e.g. season pack) is allowed
    assert dev.playability(a, PHONE, "local", 50 * 10**9)[0] is True  # no limit unless the profile sets one
    assert dev.effective_device(PHONE, "download").quality == "best"


async def test_unaired_episode_has_no_sources_play_or_request(env, catalog, user):
    """A Coming soon episode: no search, no Versions, no Request (film box sets of the same name must not match)."""
    from app.acquisition import service
    from app.deps import ProblemError
    from app.models import Episode

    async with await _db() as db:
        ep = await service._ensure_item(db, GOT_3)
        ep[1].air_date = (date.today() + timedelta(days=5)).isoformat()
        await db.commit()
        res = await service.resolve_for_play(db, user.id, GOT_3, PHONE, "local")
        assert isinstance(res, service.NoSource) and "hasn't aired yet" in res.detail
        assert await service.list_sources(db, GOT_3, PHONE, "local") == []
        with pytest.raises(ProblemError) as e:
            await service.create_request(db, user.id, GOT_3)
        assert e.value.status == 400
        assert (await db.get(Episode, ep[1].id)) is not None


def test_packs_claiming_unaired_episodes_or_seasons_are_rejected():
    """A new show called "Harry Potter": the film box sets parse as S1 E1-7 / E1-8 and must not match S1 E3."""
    from app.acquisition.parsing import parse_release
    from app.acquisition.providers import TitleMeta
    from app.acquisition.search import accept

    meta = TitleMeta(
        kind="show",
        tmdb_id=1,
        imdb_id="tt1",
        title="Harry Potter",
        season=1,
        episode=3,
        runtime_min=60,
        aired_seasons=1,
        aired_episodes=3,
    )
    for t in (
        "HARRY POTTER SERIES 1-7 540p BluRay QEBS AAC MP4-FASM",
        "HARRY_POTTER_SERIES_1-8_1080p_BluRay_QEBS_AAC_PS3_MP4-FASM",
    ):
        a, rank = parse_release(t, None)
        assert accept(a, meta, rank, t) == (False, "episode not aired yet"), t
    a, rank = parse_release("Harry.Potter.S01-S03.1080p.WEB-DL.x264", None)
    assert accept(a, meta, rank, "Harry.Potter.S01-S03.1080p.WEB-DL.x264")[1] == "season not aired yet"
    ok = "Harry.Potter.S01E03.1080p.WEB-DL.DDP5.1.H.264-GRP"
    a, rank = parse_release(ok, None)
    assert accept(a, meta, rank, ok) == (True, None)
    # once the whole season has aired, a real S1 E1-8 pack is fine
    meta.aired_episodes = 8
    pack = "Harry.Potter.S01.1080p.WEB-DL.DDP5.1.H.264-GRP"
    a, rank = parse_release(pack, None)
    assert accept(a, meta, rank, pack) == (True, None)


async def test_account_is_read_right_after_the_machine_started(env, monkeypatch):
    """time.monotonic() counts from boot on Linux: a small value must not make the never-loaded index look fresh."""
    from app.acquisition import acquire

    acquire.reset_account_index()
    env.tb.put(77, H_WEB, WEB, movie_files(WEB))
    monkeypatch.setattr(acquire.time, "monotonic", lambda: 5.0)
    assert await acquire.account_lookup(H_WEB) == 77
