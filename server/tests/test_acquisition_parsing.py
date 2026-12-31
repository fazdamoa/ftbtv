"""Release-name parsing, trash/language filtering and RTN rank, on real release names."""

import pytest

from app.acquisition.parsing import language_ok, parse_release
from app.acquisition.providers import TitleMeta
from app.acquisition.search import accept

MOVIE = TitleMeta(kind="movie", tmdb_id=603, imdb_id="tt0133093", title="The Matrix", year=1999, original_language="en")
EPISODE = TitleMeta(
    kind="show",
    tmdb_id=1399,
    imdb_id="tt0944947",
    title="Game of Thrones",
    year=2011,
    original_language="en",
    season=1,
    episode=3,
)


@pytest.mark.parametrize(
    "name, res, codec, hdr, dvp, audio, container",
    [
        # remux, DV P7 named, DTS-HD + Atmos
        (
            "The.Matrix.1999.UNCUT.UHD.2160p.REMUX.Hybrid.HDR.DV.P7.DTS-HD.7.1.ATMOS.H265-KC",
            "2160p",
            "hevc",
            ["dv", "hdr10"],
            7,
            ["dtshd", "atmos"],
            "mkv",
        ),
        # remux DV without profile ⇒ inferred P7; TrueHD Atmos
        (
            "The Matrix 1999 UHD BluRay 2160p TrueHD Atmos 7 1 DV HEVC REMUX-FraMeSToR",
            "2160p",
            "hevc",
            ["dv"],
            7,
            ["truehd", "atmos"],
            "mkv",
        ),
        # WEB-DL DV + HDR10 ⇒ P8
        (
            "Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.Atmos.DV.HDR10.H.265-FLUX",
            "2160p",
            "hevc",
            ["dv", "hdr10"],
            8,
            ["eac3", "atmos"],
            "mkv",
        ),
        # WEB-DL DV only ⇒ P5 (no fallback)
        ("Movie.2020.2160p.WEB-DL.DV.HEVC.DDP5.1-GRP", "2160p", "hevc", ["dv"], 5, ["eac3"], "mkv"),
        ("Movie.2020.2160p.WEB-DL.DV.P5.HEVC.DDP5.1-X", "2160p", "hevc", ["dv"], 5, ["eac3"], "mkv"),
        (
            "Movie.2020.2160p.WEB-DL.DV.HDR10Plus.HEVC.DDP5.1-X",
            "2160p",
            "hevc",
            ["dv", "hdr10plus", "hdr10"],
            8,
            ["eac3"],
            "mkv",
        ),
        # x264 AAC MP4 (YTS)
        ("Dune.Part.Two.2024.720p.BluRay.x264.AAC-[YTS.MX].mp4", "720p", "h264", [], None, ["aac"], "mp4"),
        ("Dune Part Two (2024) [1080p] [WEBRip] [x264] [5.1] [YTS.MX]", "1080p", "h264", [], None, [], "mp4"),
        ("Oppenheimer.2023.1080p.BluRay.DTS-HD.MA.5.1.x264-GROUP", "1080p", "h264", [], None, ["dtshd"], "mkv"),
        ("Movie.2020.1080p.WEB.H264.EAC3.Opus", "1080p", "h264", [], None, ["eac3", "opus"], "mkv"),
        ("Movie 2020 1080p HLG HEVC AC3", "1080p", "hevc", ["hlg"], None, ["ac3"], "mkv"),
        ("Movie.2020.1080p.BluRay.FLAC.2.0.x264-GRP.mkv", "1080p", "h264", [], None, ["flac"], "mkv"),
    ],
)
def test_parse_attrs(name, res, codec, hdr, dvp, audio, container):
    a, rank = parse_release(name)
    assert a.resolution == res
    assert a.video_codec == codec
    assert a.hdr == hdr
    assert a.dv_profile == dvp
    assert a.audio == audio
    assert a.container == container
    assert not a.trash


def test_file_name_fills_gaps():
    a, _ = parse_release("The.Matrix.1999.1080p.BluRay.x264-GRP", "the.matrix.1999.1080p.mp4")
    assert a.container == "mp4"
    a, _ = parse_release("Game.of.Thrones.S01.1080p.BluRay.x265-PSA", "Game.of.Thrones.S01E03.1080p.mkv")
    assert a.seasons == [1] and a.episodes == [3]


def test_remux_outranks_webdl_and_rips():
    remux = parse_release("Movie.2020.2160p.UHD.BluRay.REMUX.DV.HDR.HEVC.TrueHD.Atmos.7.1-GRP")[1]
    webdl = parse_release("Movie.2020.2160p.WEB-DL.DDP5.1.Atmos.DV.HDR10.H.265-FLUX")[1]
    webrip = parse_release("Movie.2020.1080p.WEBRip.x264.AAC-YTS")[1]
    assert remux > webdl > webrip


@pytest.mark.parametrize(
    "name",
    [
        "Oppenheimer 2023 HDCAM x264-NoGrp",
        "Oppenheimer.2023.HDTS.1080p.x264",
        "Oppenheimer.2023.DVDSCR.XviD",
        "Oppenheimer.2023.TELECINE.720p",
        "The Matrix (1999) 2160p AI Upscaled Open Matte 60fps 10bit SDR H265",
        "The.Matrix.1999.1080p.3D.HSBS.BluRay.x264",
    ],
)
def test_trash_rejected(name):
    a, _ = parse_release(name)
    ok, why = accept(a, MOVIE)
    assert not ok and why.startswith("trash"), (name, why)


@pytest.mark.parametrize(
    "name, orig, keep",
    [
        ("The.Matrix.1999.1080p.BluRay.x264-GRP", "en", True),  # untagged ⇒ original
        ("Movie.2020.FRENCH.1080p.BluRay.x264-GRP", "en", False),  # foreign only
        ("The.Matrix.1999.REMASTERED.SPANiSH.1080p.BluRay.x264-dem3nt3", "en", False),
        ("Matrix (1999) BluRay 1080p Dublado", "en", False),
        ("Il.Trono.di.Spade.S01E03-04.1080p.BDRip.ITA.ENG.FLAC.x264-BlackBit", "en", True),  # has ENG
        ("Movie.2020.MULTi.2160p.UHD.BluRay.Remux.HDR.HEVC.TrueHD.Atmos.7.1-GRP", "en", True),  # multi
        ("La.Casa.de.Papel.S01E01.1080p.NF.WEB-DL.SPANISH.DDP5.1.x264", "es", True),  # original language
        ("Parasite.2019.KOREAN.1080p.BluRay.x264.DTS", "ko", True),
        ("Игра престолов / Game of Thrones / Сезон: 1 [2011 BDRip 1080p] MVO + Original + Sub (Rus Eng)", "en", True),
        ("Игра престолов / Game of Thrones / Сезон: 1 [BDRip 1080p] Дубляж", "en", False),
    ],
)
def test_language_rules(name, orig, keep):
    a, _ = parse_release(name)
    assert language_ok(a, orig)[0] is keep, (name, a.languages)


def test_episode_filtering():
    def ok(name):
        return accept(parse_release(name)[0], EPISODE)[0]

    assert ok("Game.of.Thrones.S01E03.Lord.Snow.2160p.TrueHD.Atmos.7.1.DV.HEVC.REMUX-FraMeSToR")
    assert ok("Game.of.Thrones.S01.1080p.BluRay.x265-PSA")  # season pack
    assert ok("Game.of.Thrones.SEASON.01-07.COMPLETE.1080p.10bit.BluRay.6CH.x265.HEVC-PSA")  # multi-season pack
    assert ok("Game of Thrones S01E03-E04 1080p WEB-DL")  # multi-episode file
    assert not ok("Game.of.Thrones.S01E04.1080p.BluRay")
    assert not ok("Game.of.Thrones.S02.1080p.BluRay")


def test_movie_year_and_episode_releases_filtered():
    assert not accept(parse_release("The.Matrix.Resurrections.2021.1080p.WEB-DL")[0], MOVIE)[0]
    assert not accept(parse_release("The.Matrix.S01E01.1080p")[0], MOVIE)[0]
