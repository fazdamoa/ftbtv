# Choosing versions

**What you get:** control over which file is played: smaller ones, other languages, no 4K on one TV, release groups
you like or don't.

## What's a setting

These are in each app, under Settings, and count for that device only:

| Setting | What it does |
|---|---|
| Quality: Automatic | "Best" on a TV and a PC, "Balanced" on a phone, a tablet and in the browser |
| Quality: Best | highest resolution the screen can show, discs and remuxes first |
| Quality: Balanced | the same, but files over about 25 GB for two hours only when there's nothing else |
| Quality: Data saver | the smallest sensible file, up to 1080p if there's a choice |
| Audio passthrough | tells the server your receiver can take Dolby and DTS as they are |
| Download limits | resolution and size of downloads on a phone |

In the browser there are two: Balanced (up to 1080p) and Best. **Versions** on a title's page shows what there is and
lets anyone pick a file themselves.

There's no server setting for this. The rest of this page is code, in `server/app/acquisition/`. It works with the
apps you already have.

## How a file is chosen

1. The app sends a **device profile**: screen size, video and audio formats, HDR types, quality ([`DeviceProfile` in
   api.md](../api.md#types)). Android asks the system for it, and Windows reports what mpv can do.
2. If the library has a version that this device can play, is decent, and isn't below the screen's resolution, that's
   used and nothing is searched.
3. Otherwise the server searches. `parsing.py` takes each name apart, gives it a **rank** (a number from the RTN
   library, with our weights in `Ranking`), and `junk_reason()` throws out cinema recordings, fakes, wrong languages
   and samples.
4. `playability()` in `device.py` says whether this device can play it as it is, and if not, why.
5. `sort_key()` in `device.py` puts the rest in order. The first difference decides. For "Best": playable, rank above
   0, a believable size, resolution, from a disc, rank, already at TorBox, size.
6. The first one that TorBox has ready is added and played.

**Titles already in your library keep their version** as long as it plays, whatever you change here. New rules count
for new searches. To use another file for one title, pick it under Versions. Found releases are remembered for half an
hour; a restart clears that.

New episodes of followed shows, and everything people request, are chosen for `TV_BEST_PROFILE` in `device.py`: a big
4K TV. If nobody has one, change that profile to 1920 × 1080 and `quality="balanced"`, or you'll collect files that
get skipped.

## Smaller files

`size_cap_bytes()` in `device.py`. The limit is for a film of two hours and grows with the length:

```python
    return int(12e9 * max(minutes, 20) / 120)      # was 25e9
```

It only counts for Balanced, and larger files are still used when nothing smaller exists. For a hard limit, use
`max_size_bytes` as in the next example: files over it are never played.

## A limit for one device

`effective_device()` in `device.py` sees every profile before it's used, so it's the place to correct one. This keeps
4K away from one kind of TV:

```python
    if "bravia" in device.model.lower():
        return device.model_copy(
            update={"max_width": min(device.max_width, 1920), "max_height": min(device.max_height, 1080)}
        )
```

Put it before the last `return device`. Downloads and casting are handled above that line, so it doesn't limit them.

`model` is the manufacturer and model as Android reports them. To see it, add `log.info("play on %s", device.model)`
at the start of `resolve_for_play()` in `service.py` for a while. You can correct every field this way: remove `"av1"`
from `video_codecs` for a box that stutters on it, or `"dv"` from `hdr` for a TV with purple faces.

This is a hard limit. If only a 4K version exists, the answer is "nothing found", and Versions shows it as not playable
with the reason.

## Languages

The rule: a release must have the title's original language or English. Names without a language count as original.
"MULTi" and "dual audio" are fine.

To accept and prefer another one, German for example, change two functions in `parsing.py`:

```python
# language_ok(): keep releases with German
    if langs & {"en", "de", orig} or a.multi:
        return True, None

# lang_bonus(), before the other checks: and put them first
    if "de" in a.languages:
        return 10_000
```

Languages are two letters (`de`, `fr`, `es`). A normal rank is a few hundred to a few thousand, so 10,000 puts such a
release ahead of others with the same resolution, and a small number such as 500 only breaks ties. `Ranking.dubbed` takes 3,000 off a release
whose name says it's dubbed; set it to 0 if you want dubs.

This picks the file. The audio track that starts playing is the app's own language setting.

## Release groups and other words

In `_settings()` in `parsing.py`, give the patterns to the constructor:

```python
    s = SettingsModel(
        name="ftbtv",
        exclude=[r"-BADGROUP\b"],               # never
        preferred=[r"-(GOODGROUP|OTHER)\b"],    # +10,000 rank
    )
```

They're regular expressions over the whole release name, and upper and lower case don't matter. Don't set `s.exclude`
afterwards instead: only the constructor turns the text into patterns, and every search would come back empty.

The weights in `Ranking` do the same more gently, for example a higher `hevc` if you prefer H.265 (it and `avc` are
both 200).

## Formats

What a device can play belongs to its profile, not to the ranking. For a wrong profile, correct it in
`effective_device()` as above, or fix it in the app: `DeviceProfileMapper.kt` in `android/core/player`,
`DesktopDeviceProfileDetector.kt` in `desktop/mpv`, `deviceProfile()` in `server/app/static/web/api.js`. Chromecasts
use `CAST_PROFILE` in `device.py`.

## Check it

```bash
cd server && uv run pytest tests/test_acquisition_*.py tests/test_junk.py
```

`test_order_balanced_tv_caps_size` fails when you change the size limit; put your numbers in it. Other failures
usually mean a change does more than you wanted. Limiting all phones to 720p, for example, breaks many tests, because
the default profile is a phone.

Write a test for your own rule. Names are all it needs:

```python
from app.acquisition.parsing import junk_reason, parse_release


def test_bad_group_is_never_offered():
    name = "Movie.2020.1080p.WEB-DL.DDP5.1.H.264-BADGROUP"
    attrs, rank = parse_release(name)
    assert "exclude" in junk_reason(attrs, rank, name, "en", None, None)
```

On your server, open Versions for a few titles: the list is in the order the server would choose, and says why
something can't be played. `docker compose logs --since 10m api | grep chose` shows what it picked.

## Keep it when you update

Work on [your own fork](../customising.md#keeping-your-changes-when-you-update). Keep your rules in a test file of
your own, such as `tests/test_my_rules.py`. After a merge it tells you whether they still hold.

## Prompt for a coding agent

> Read AGENTS.md and docs/guides/choosing-versions.md. I want the server to choose versions like this: WHAT YOU WANT,
> FOR WHICH DEVICES. Change only server/app/acquisition/device.py and parsing.py if possible. Tell me whether each
> rule is a hard limit ("nothing found" if nothing fits) or a preference. Write tests in tests/test_my_rules.py from
> release names, run the acquisition tests, and explain each existing test you had to change. Don't play or request
> anything with a real TorBox key.
