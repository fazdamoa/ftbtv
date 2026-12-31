"""playability() / order() / label()."""

import pytest

from app.acquisition.device import Orderable, label, order, playability, size_cap_bytes
from app.acquisition.parsing import parse_release
from app.schemas import DeviceProfile

PHONE = DeviceProfile(
    model="Pixel 8",
    form_factor="phone",
    max_width=2400,
    max_height=1080,
    video_codecs=["h264", "hevc", "av1"],
    hdr=["hdr10", "hlg"],
    audio_decode=["aac", "ac3", "eac3", "opus", "mp3", "flac"],
    containers=["mkv", "mp4", "webm"],
    quality="balanced",
)
SDR_PHONE = PHONE.model_copy(update={"hdr": []})
TV_AVR = DeviceProfile(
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
TV_1080_NO_DV = TV_AVR.model_copy(
    update={"max_width": 1920, "max_height": 1080, "hdr": [], "dolby_vision_profiles": []}
)
HDR10_TV_NO_PASSTHROUGH = TV_AVR.model_copy(
    update={"hdr": ["hdr10"], "dolby_vision_profiles": [], "audio_passthrough": ["ac3", "eac3"]}
)

REMUX_P7 = "The.Matrix.1999.UNCUT.UHD.2160p.REMUX.Hybrid.HDR.DV.P7.DTS-HD.7.1.ATMOS.H265-KC"
REMUX_TRUEHD = "The Matrix 1999 UHD BluRay 2160p TrueHD Atmos 7 1 DV HEVC REMUX-FraMeSToR"
WEB_P5 = "Movie.2020.2160p.WEB-DL.DV.HEVC.DDP5.1-GRP"
WEB_P8 = "Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.Atmos.DV.HDR10.H.265-FLUX"
WEB_1080 = "Dune.Part.Two.2024.1080p.WEB-DL.DDP5.1.Atmos.H.264-FLUX"
YTS_MP4 = "Dune.Part.Two.2024.1080p.BluRay.x264.AAC-[YTS.MX].mp4"
BD_TRUEHD_1080 = "Movie.2020.1080p.BluRay.TrueHD.7.1.Atmos.x264-GRP"
AV1_WEB = "Movie.2020.1080p.WEB-DL.AV1.Opus-GRP"
XVID = "Movie.2004.DVDRip.XviD.MP3-GRP.avi"


def play(name, device, purpose="local", file=None):
    return playability(parse_release(name, file)[0], device, purpose)


def test_resolution_above_display():
    ok, why = play(WEB_P8, PHONE)
    assert not ok and "above the display" in why
    assert play(WEB_1080, PHONE)[0]
    # portrait-reported phones are handled
    assert play(WEB_1080, PHONE.model_copy(update={"max_width": 1080, "max_height": 2400}))[0]


def test_dolby_vision_rules():
    assert play(WEB_P8, TV_AVR)[0]  # P8 decodable
    assert play(REMUX_P7, TV_AVR)[0]  # P7 not decodable → HDR10 base layer
    assert play(WEB_P5, TV_AVR)[0]  # P5 decodable
    ok, why = play(WEB_P5, HDR10_TV_NO_PASSTHROUGH)
    assert not ok and "profile 5" in why  # no fallback
    assert play(WEB_P8, HDR10_TV_NO_PASSTHROUGH)[0]  # P8 → HDR10 fallback
    ok, why = play(WEB_P8, TV_AVR.model_copy(update={"hdr": [], "dolby_vision_profiles": []}))
    assert not ok and "HDR10 display" in why


def test_hdr10_needs_hdr_display_but_hlg_doesnt():
    name = "Movie.2020.1080p.WEB-DL.HDR10.HEVC.DDP5.1-GRP"
    assert play(name, PHONE)[0]
    assert not play(name, SDR_PHONE)[0]
    assert play("Movie 2020 1080p HLG HEVC AC3", SDR_PHONE)[0]


def test_audio_rules():
    ok, why = play(BD_TRUEHD_1080, PHONE)
    assert not ok and "truehd" in why
    assert play(BD_TRUEHD_1080, TV_1080_NO_DV)[0]  # passthrough
    assert not play(BD_TRUEHD_1080, HDR10_TV_NO_PASSTHROUGH)[0]
    # DTS-HD plays wherever DTS core does
    dts_tv = HDR10_TV_NO_PASSTHROUGH.model_copy(update={"audio_decode": ["aac", "dts"]})
    assert play(REMUX_P7, dts_tv)[0]
    # unknown audio is assumed fine
    assert play("Movie.2020.1080p.WEB-DL.H264-GRP", PHONE)[0]


def test_codec_and_container():
    assert not play(XVID, PHONE)[0]
    assert play(AV1_WEB, PHONE)[0]
    assert not play(AV1_WEB, TV_AVR)[0]
    ok, why = play("Movie.2020.1080p.WEB-DL.H264.AAC-GRP", PHONE, file="movie.ts")
    assert not ok and "container ts" in why


def test_cast_profile():
    # MP4 h264 AAC: fine
    assert play(YTS_MP4, PHONE, "cast")[0]
    # MKV HEVC + E-AC3: allowed
    assert play(WEB_P8, PHONE, "cast")[0]  # cast ignores the phone display, uses the Chromecast's
    # MKV + TrueHD: no
    ok, why = play(REMUX_TRUEHD, PHONE, "cast")
    assert not ok
    # MKV + DTS: no
    assert not play("Movie.2020.1080p.BluRay.DTS.x264-GRP", PHONE, "cast")[0]
    # AV1 on CCwGTV 4K: no
    assert not play(AV1_WEB, PHONE, "cast")[0]


def _o(name, size, cached=True, in_library=False, device=TV_AVR, purpose="local"):
    a, rank = parse_release(name)
    ok, _ = playability(a, device, purpose)
    return (name, Orderable(a, rank, size, cached, in_library, ok))


def _first(items, device, purpose="local", runtime=120):
    return order(items, lambda x: x[1], device, purpose, runtime)[0][0]


GB = 1_000_000_000


def test_order_best_tv_prefers_remux_at_display_res():
    items = [
        _o(WEB_1080, 7 * GB),
        _o(WEB_P8, 20 * GB),
        _o(REMUX_TRUEHD, 57 * GB),
        _o(BD_TRUEHD_1080, 30 * GB),
    ]
    assert _first(items, TV_AVR) == REMUX_TRUEHD


def test_order_playable_first():
    items = [_o(REMUX_TRUEHD, 57 * GB, device=PHONE), _o(WEB_1080, 7 * GB, device=PHONE)]
    assert _first(items, PHONE) == WEB_1080


def test_order_balanced_phone_prefers_webdl_1080():
    names = [
        ("The Matrix 1999 1080p UHD BluRay DD 5 1 Atmos DV HDR x265-SQS", 12 * GB),
        ("The.Matrix.1999.1080p.MAX.WEB-DL.DDP5.1.Atmos.H.264-TURG", 7 * GB),
        ("The.Matrix.1999.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1-FGT", 30 * GB),
        ("The.Matrix.1999.720p.WEB-DL.DDP5.1.H.264-GRP", 3 * GB),
    ]
    items = [_o(n, s, device=PHONE) for n, s in names]
    assert _first(items, PHONE) == names[1][0]


def test_order_balanced_tv_caps_size():
    huge = "Movie.2020.2160p.UHD.BluRay.REMUX.HDR.HEVC.DDP5.1-GRP"
    web = "Movie.2020.2160p.WEB-DL.DDP5.1.HDR10.H.265-GRP"
    tv = TV_AVR.model_copy(update={"quality": "balanced"})
    items = [_o(huge, 60 * GB, device=tv), _o(web, 18 * GB, device=tv)]
    assert _first(items, tv, runtime=120) == web
    assert size_cap_bytes(240) == 50 * GB
    assert size_cap_bytes(None) == 25 * GB


def test_order_data_saver_smallest_reasonable():
    ds = PHONE.model_copy(update={"quality": "dataSaver"})
    items = [
        _o(WEB_1080, 7 * GB, device=ds),
        _o("Movie.2020.1080p.WEBRip.x264.AAC-YTS", 2 * GB, device=ds),
        _o("Movie.2020.1080p.WEBRip.x265.AAC-junk", 100_000_000, device=ds),  # unreasonably small
    ]
    assert _first(items, ds) == "Movie.2020.1080p.WEBRip.x264.AAC-YTS"


def test_library_bonus_and_cached_tiebreak():
    a = _o(WEB_P8, 20 * GB, cached=False)
    b = _o("Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.Atmos.DV.HDR10.H.265-OTHER", 20 * GB, cached=True)
    assert _first([a, b], TV_AVR) == b[0]
    c = _o("Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.DV.HDR10.H.265-LIB", 20 * GB, in_library=True)
    assert _first([a, b, c], TV_AVR) == c[0]


@pytest.mark.parametrize(
    "name, expected",
    [
        (REMUX_TRUEHD, "2160p · Remux · DV · TrueHD Atmos 7.1"),
        (REMUX_P7, "2160p · Remux · DV · HDR10 · DTS-HD Atmos 7.1"),
        (WEB_P8, "2160p · WEB-DL · DV · HDR10 · DD+ Atmos 5.1"),
        (YTS_MP4, "1080p · BluRay · AAC"),
    ],
)
def test_label(name, expected):
    assert label(parse_release(name)[0]) == expected


def test_positive_rank_beats_higher_resolution_negative():
    # A 2160p WEBRip (rank < 0) loses to a 1080p WEB-DL (rank > 0) on a 4K TV: negative ranks are a last resort.
    rip = _o("Movie.2020.2160p.WEBRip.x265.10bit.AAC5.1-RIPPER", 15 * GB)
    web = _o(WEB_1080, 7 * GB)
    assert rip[1].rank <= 0 < web[1].rank
    assert _first([rip, web], TV_AVR) == WEB_1080
    assert _first([rip], TV_AVR) == rip[0]  # still offered when it's all there is
