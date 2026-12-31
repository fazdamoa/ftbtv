# How it works

![Overview: apps, server, search and TorBox](images/ftbtv-architecture.png)

## The parts

| Container | What it does | Reachable from |
|---|---|---|
| `api` | The server: accounts, catalogue, search and ranking, links, web app, admin portal. Python, FastAPI, SQLite | port 8000 |
| `comet` | [Comet](https://github.com/g0ldyy/comet), finds releases on public torrent sites | `api` only |
| `comet-postgres` | Comet's database | `comet` only |

They have no root rights on the machine, and read-only file systems. What they store is in two Docker volumes, `ftbtv_data` and
`ftbtv_comet-db`.

The apps:

- **Android** (`android/`): one app with a TV and a phone interface, on a shared core. Media3 ExoPlayer, with Jellyfin's
  FFmpeg decoder for audio formats Android can't handle.
- **Windows** (`desktop/`): Kotlin with Compose; it compiles the Android app's shared core and plays through libmpv.
- **Web** (`server/app/static/web/`): plain JavaScript modules, served by the server, no build step.

They all use the same HTTP interface, described in [api.md](api.md). To change something or write a client of your own, see
[customising.md](customising.md).

## What happens when you press play

1. The app sends the title together with a **device profile**: which video and audio formats, HDR types and
   resolutions it can handle, and the quality you chose.
2. If the library already has a version that suits the device, that's used. Otherwise the server asks Comet and
   Torrentio for releases.
3. It takes the release names apart (resolution, codec, HDR, audio, source), throws out junk, wrong titles and whatever
   the device can't play as it is, and ranks the rest.
4. It asks TorBox which of those it already holds ("cached"), with the list of files, and adds the best one to your
   account. For a season pack it finds the right episode's file.
5. The app gets a link to the server, `/s/<token>`. Opening it leads (HTTP 302) to a fresh link at TorBox, and the
   player reads the video from there.

If nothing suitable is cached, the app offers to request it: TorBox then downloads it, and it's playable when that's done.

### Why the detour through `/s/<token>`

TorBox's own links expire. A player opens the address again whenever it seeks or reconnects, so each time it passes
through the server and gets a link that still works. If a torrent has disappeared from TorBox, the server adds it again
first. The token is signed, belongs to one session, and stops working after 12 hours.

The TorBox link at the end does contain the account's API key: TorBox requires that. So the key isn't secret from the
devices, see [SECURITY.md](../SECURITY.md).

## In the background

The `api` container also:

- looks for new episodes of shows people follow, and adds them once they've aired (TorBox downloads them if it doesn't
  have them yet)
- examines added files with ffprobe, to know their real formats instead of guessing from the name
- compares its library with TorBox, and marks what's gone
- downloads the newest Android and Windows apps when it starts, so it can hand them out
- checks which recent films and shows have a decent release, so the home rows don't offer what can't be played yet

It never deletes, pauses or otherwise changes anything in your TorBox account; it only adds.

## Data

Everything is in one SQLite file, `ftbtv.db` in the volume `ftbtv_data`: accounts, invites, sessions, titles that have been opened, the
library (which files in TorBox belong to which title), progress, watchlists, follows and play history. Titles are
known by their TMDB numbers: `m603` is a film, `s1399:1:3` an episode.

Passwords are hashed with Argon2. Session tokens are stored as hashes, and each device can be signed out by itself.

## Limits per address

Signing in, using invites and starting a TV sign-in are limited per client address, so passwords can't be guessed. That
only works if the address is real. A browser can send any `X-Forwarded-For` or `Cf-Connecting-Ip` header it likes, so:

- by default the server believes no such header, and counts the address the connection comes from
- `CLIENT_IP_HEADER` names a header to believe. It's for Cloudflare, which always overwrites `Cf-Connecting-Ip`
- `FORWARDED_ALLOW_IPS` says which proxies may report an address in `X-Forwarded-For`

Docker's own networks aren't trusted by default, because visitors can seem to come from there: over IPv6, for instance, or with
Docker Desktop.
