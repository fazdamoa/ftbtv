"""Junk releases: fakes that copy scene names, unlabelled uploads, hard-coded subs, programs in torrents."""

import pytest

from app.acquisition.files import is_executable
from app.acquisition.parsing import junk_reason, parse_release

GB = 1_000_000_000


def junk(name, size=None, runtime=151, library=False, lang="en"):
    a, rank = parse_release(name)
    return junk_reason(a, rank, name, lang, size, runtime, library=library)


@pytest.mark.parametrize(
    "name, size, runtime",
    [
        ("Dune.Part.Three.2026.1080p.WEB.H264-ETHEL", int(1.6 * GB), 151),  # 1.4 Mbps "untouched" stream: fake
        ("Dune.Part.Three.2026.1080p.WEB.h264-KOGi", int(1.4 * GB), 151),
        ("Jumanji.Open.World.2026.1080p.WEB.h264-ETHEL", int(2.1 * GB), 121),  # 2.3 Mbps
        ("Some.Film.2026.2160p.WEB.H264-GRP", 4 * GB, 120),  # 4.4 Mbps 2160p
    ],
)
def test_too_small_scene_web_is_fake(name, size, runtime):
    assert "likely fake" in junk(name, size, runtime)
    assert "likely fake" in junk(name, size, runtime, library=True)


@pytest.mark.parametrize(
    "name, size, runtime",
    [
        ("Dune.Part.Two.2024.1080p.WEB.h264-ETHEL", 7 * GB, 166),  # real: 5.6 Mbps
        ("Kevin And Perry Go Large 2000 1080p AMZN WEB-DL 5.1 H264", int(1.07 * GB), 83),  # P2P WEB-DL: not checked
        ("The Matrix (1999) [1080p] [BluRay] [YTS.MX]", 2 * GB, 136),  # re-encode
        ("Movie.2020.1080p.WEB.h265-GRP", 1 * GB, 120),  # HEVC encode
        ("Movie.2020.1080p.10bit.WEB.H264-GRP", 1 * GB, 120),
        ("Dune.Part.Two.2024.1080p.WEB.h264-ETHEL", None, 166),  # size unknown (pack): no verdict
    ],
)
def test_real_or_unknown_releases_pass(name, size, runtime):
    assert junk(name, size, runtime) is None


def test_unlabelled_zero_rank_is_junk_but_labelled_low_rank_is_not():
    assert junk("Dune: Part Three (2026) (1080P) - V2", 5 * GB) == "unlabelled low-rank release"
    assert junk("Jumanji open world 2026", library=True) == "unlabelled low-rank release"
    a, rank = parse_release("Movie.1987.DVDRip.x264-OLD")
    assert junk("Movie.1987.DVDRip.x264-OLD", runtime=100) is None or "trash" in junk("Movie.1987.DVDRip.x264-OLD")


def test_hardcoded_subs_and_dubs():
    name = "WILD HORSE NINE (2026) 1080p HC DCPRip AAC5 1 [Ukr Dub]"
    assert "hardcoded subs" in junk(name, 6.9 * GB, 120)
    assert "hardcoded subs" in junk(name, 6.9 * GB, 120, library=True)


def test_library_keeps_foreign_tracker_remuxes_and_rtn_trash():
    ru = "Мумия The Mummy (1999) UHD BDRemux 2160p | 4K | HDR | Dolby Vision"
    assert junk(ru, 60 * GB, 124) is not None  # search: foreign-only tag rejected
    assert junk(ru, 60 * GB, 124, library=True) is None  # library: kept (usually has English too)
    up = "Troy [Directors Cut] (2004) UHD BDRemux 4K AI UPSCALE 2160p HEVC H.265"
    assert junk(up, 40 * GB, 196, library=True) is None


def test_executables():
    assert is_executable("Dune.Part.Three.2026.1080p.WEB.H264-ETHEL.exe")
    assert is_executable("Setup.LNK")
    assert not is_executable("movie.mkv") and not is_executable("info.nfo")
