"""Background loops: off by default, probe summary, reconcile, follows."""

import asyncio

from sqlalchemy import select

from tests.test_acquisition_service import (  # noqa: F401  (fixtures)
    H_PACK,
    H_REMUX,
    H_WEB,
    PHONE,
    WEB,
    catalog,
    env,
    movie_files,
    stream,
)

FFPROBE = {
    "streams": [
        {
            "codec_type": "video",
            "codec_name": "hevc",
            "profile": "Main 10",
            "width": 3840,
            "height": 1608,
            "pix_fmt": "yuv420p10le",
            "color_transfer": "smpte2084",
            "side_data_list": [
                {"side_data_type": "DOVI configuration record", "dv_profile": 8, "dv_bl_signal_compatibility_id": 1}
            ],
        },
        {
            "codec_type": "audio",
            "codec_name": "truehd",
            "profile": "Dolby TrueHD + Dolby Atmos",
            "channels": 8,
            "tags": {"language": "eng"},
            "disposition": {"default": 1},
        },
        {
            "codec_type": "audio",
            "codec_name": "dts",
            "profile": "DTS-HD MA",
            "channels": 6,
            "tags": {"language": "eng"},
        },
        {"codec_type": "audio", "codec_name": "ac3", "channels": 6, "tags": {"language": "fre"}},
        {
            "codec_type": "subtitle",
            "codec_name": "hdmv_pgs_subtitle",
            "tags": {"language": "eng"},
            "disposition": {"forced": 1},
        },
        {"codec_type": "video", "codec_name": "mjpeg", "disposition": {"attached_pic": 1}},
    ],
    "format": {"format_name": "matroska,webm", "duration": "8160.5", "bit_rate": "60000000"},
    "chapters": [{}, {}, {}],
}


def test_summarize_ffprobe():
    from app.acquisition.probe import summarize

    s = summarize(FFPROBE, "movie.mkv")
    assert s["video_codec"] == "hevc" and s["resolution"] == "2160p"
    assert s["hdr"] == ["dv", "hdr10"] and s["dv_profile"] == 8
    assert s["audio"] == ["truehd", "dtshd", "ac3", "atmos"]
    assert s["container"] == "mkv" and s["duration_ms"] == 8160500
    assert s["probe"]["chapters"] == 3 and s["probe"]["subtitles"][0]["forced"]
    hlg = summarize(
        {
            "streams": [
                {
                    "codec_type": "video",
                    "codec_name": "h264",
                    "width": 1920,
                    "height": 1080,
                    "color_transfer": "arib-std-b67",
                }
            ],
            "format": {"format_name": "mov,mp4,m4a"},
        }
    )
    assert hlg["hdr"] == ["hlg"] and hlg["container"] == "mp4" and hlg["resolution"] == "1080p"


async def test_loops_off_by_default(monkeypatch):
    from app import config
    from app.acquisition import tasks

    assert await tasks.start() is None
    monkeypatch.setenv("FTBTV_LOOPS", "1")
    config.get_settings.cache_clear()
    stop = await tasks.start()
    assert stop is not None
    await stop()


async def test_probe_pending(env, catalog, user, monkeypatch):  # noqa: F811
    from app.acquisition import probe, service
    from app.db import sessionmaker
    from app.ids import ItemId
    from app.models import Version

    env.streams["tt0133093"] = [stream(H_WEB, WEB)]
    env.tb.cache(H_WEB, WEB, movie_files(WEB))
    async with sessionmaker()() as db:
        res = await service.resolve_for_play(db, user.id, ItemId("movie", 603), PHONE, "local")
        vid = res.version.id

    seen = []

    async def fake_ffprobe(url):
        seen.append(url)
        return FFPROBE

    monkeypatch.setattr(probe, "run_ffprobe", fake_ffprobe)
    assert await probe.probe_pending() == 1
    async with sessionmaker()() as db:
        v = await db.get(Version, vid)
        assert v.probe_status == "ok" and v.audio == ["truehd", "dtshd", "ac3", "atmos"] and v.duration_ms == 8160500
    assert seen == ["https://cdn.example/x.mkv"]
    assert await probe.probe_pending() == 0


async def test_run_ffprobe_timeout_and_failure(monkeypatch, tmp_path):
    from app import config
    from app.acquisition import probe

    script = tmp_path / "fakeprobe"
    script.write_text("#!/bin/sh\nsleep 5\n")
    script.chmod(0o755)
    monkeypatch.setenv("FFPROBE_PATH", str(script))
    config.get_settings.cache_clear()
    monkeypatch.setattr(probe, "PROBE_TIMEOUT", 0.2)
    try:
        await probe.run_ffprobe("http://x")
        raise AssertionError("expected timeout")
    except TimeoutError:
        pass


async def test_reconcile(env, user):  # noqa: F811
    from app.acquisition import tasks
    from app.acquisition.acquire import account_lookup
    from app.db import sessionmaker
    from app.models import Torrent

    env.tb.put(901, H_WEB, WEB, movie_files(WEB))
    async with sessionmaker()() as db:
        db.add_all(
            [
                Torrent(infohash=H_WEB, torbox_id=5, name=WEB, added_by="ftbtv"),
                Torrent(infohash=H_REMUX, torbox_id=6, name="gone", added_by="ftbtv"),
            ]
        )
        await db.commit()
    stats = await tasks.reconcile_once()
    assert stats == {"seen": 2, "updated": 1, "missing": 1}
    async with sessionmaker()() as db:
        rows = {t.infohash: t for t in (await db.execute(select(Torrent))).scalars()}
        assert rows[H_WEB].torbox_id == 901 and rows[H_WEB].files
        assert rows[H_REMUX].state == "missing"
    assert await account_lookup(H_WEB) == 901


async def test_follows_acquire_aired_episodes(env, catalog, user, monkeypatch):  # noqa: F811
    from app.acquisition import service, tasks
    from app.db import sessionmaker
    from app.models import Follow, Job, Season, Title, Version

    pack = "Game.of.Thrones.S02.1080p.BluRay.x265-PSA"
    files = [
        {
            "id": n,
            "name": f"{pack}/Game.of.Thrones.S02E{n:02d}.mkv",
            "short_name": f"Game.of.Thrones.S02E{n:02d}.mkv",
            "size": 10**9,
        }
        for n in range(1, 9)  # pack lacks E09/E10
    ]
    for n in range(1, 11):
        env.streams[f"tt0944947:2:{n}"] = [stream(H_PACK, pack)]
    env.tb.cache(H_PACK, pack, files)
    async with sessionmaker()() as db:
        show = Title(kind="show", tmdb_id=1399, imdb_id="tt0944947", title="Game of Thrones", original_language="en")
        db.add(show)
        await db.flush()
        db.add_all([Season(title_id=show.id, number=n, air_date="2011-04-17", episode_count=10) for n in (1, 2)])
        db.add(Follow(user_id=user.id, title_id=show.id))
        await db.commit()
    monkeypatch.setattr(tasks, "FOLLOW_MAX_PER_SHOW", 20)
    stats = await tasks.follows_once()
    assert stats["shows"] == 1 and stats["added"] == 8 and stats["requested"] == 2
    await asyncio.gather(*list(service._background), return_exceptions=True)
    async with sessionmaker()() as db:
        assert len(list((await db.execute(select(Version))).scalars())) == 8
        jobs = list((await db.execute(select(Job))).scalars())
        assert {j.kind for j in jobs} == {"follow"} and len(jobs) == 2
        assert {j.item_id for j in jobs} == {"s1399:2:9", "s1399:2:10"}
    assert env.tb.adds == [H_PACK]
