# Settings

Settings go in `.env` next to `docker-compose.yml`, one `NAME=value` per line. Run `docker compose up -d` after a change. Put a value
with spaces or a `$` in single quotes: `'Recommended by Alex'`. `.env` holds your keys, so keep it private.

## Required

| Setting | What it is |
|---|---|
| `TORBOX_API_KEY` | From [torbox.app/settings](https://torbox.app/settings). |
| `TMDB_API_KEY` | From [themoviedb.org/settings/api](https://www.themoviedb.org/settings/api). The short key and the long "read access token" both work. |
| `PUBLIC_BASE_URL` | The address people use, without a path. Every link the server makes starts with it. See [install.md](install.md#the-address). |

## Network

| Setting | Default | What it does |
|---|---|---|
| `FTBTV_PORT` | `8000` | Port on this machine. `127.0.0.1:8000` makes it reachable only for a proxy on the same machine. |
| `CLIENT_IP_HEADER` | empty | `cf-connecting-ip` if, and only if, every visitor comes through [Cloudflare](cloudflare.md#the-visitors-address). |
| `FORWARDED_ALLOW_IPS` | `127.0.0.1` | Which proxies may tell the server a visitor's address in `X-Forwarded-For`, see [reverse-proxy.md](reverse-proxy.md). Never use `*`. |

The last two decide which address the limit on password guesses counts. Set wrongly, either everybody shares one limit, or somebody
can get around it.

## Names, language and region

| Setting | Default | What it does |
|---|---|---|
| `SERVER_OWNER` | empty | Your name on public pages ("ask Alex for an invite"). Empty: "the person who runs this server". |
| `TMDB_LANGUAGE` | `en-US` | Language of titles and descriptions, e.g. `de-DE`. The apps themselves are in English. |
| `TMDB_REGION` | `US` | Two-letter country: age ratings, release dates, the limit for the kids' rows. |
| `TV_LANGUAGES` | `en` | TV lists show series originally made in these languages, e.g. `en,ko,es`. Empty (`TV_LANGUAGES=`): all. |
| `DISPLAY_TIMEZONE` | `UTC` | Time zone of the admin portal, e.g. `Europe/London`. |
| `CURATOR_USERNAME` | empty | Adds a row to everybody else's home screen with what this account has watched. Empty: no row. |
| `CURATOR_ROW_TITLE` | `Recommended` | Title of that row. |

## Optional services

| Setting | What it does |
|---|---|
| `MDBLIST_API_KEY` | Rotten Tomatoes, IMDb and Metacritic scores, and lists from MDBList on Home. Free key from [mdblist.com](https://mdblist.com). Without it: TMDB's score, and no [lists](guides/home-screen.md#add-a-list-from-mdblist). |
| `OPENSUBTITLES_API_KEY`, `OPENSUBTITLES_USERNAME`, `OPENSUBTITLES_PASSWORD` | Subtitles matched to the exact file, with your account's daily limit. All three, from [opensubtitles.com](https://www.opensubtitles.com). Without them, a public Stremio add-on is used, which matches by name only. |
| `STREMIO_SUBTITLES_URL` | Address of that add-on. Empty: no online subtitles without an OpenSubtitles account. |
| `TORRENTIO_URL` | Second search source next to Comet; finds whole-season packs that Comet leaves out. Default `https://torrentio.strem.fun`. Empty: off. |

## Apps

| Setting | Default | What it does |
|---|---|---|
| `APPS_DOWNLOAD` | `true` | Download the APK and EXE when the server starts, so it can offer them on `/get` and as updates. |
| `APPS_REPO` | `fazdamoa/ftbtv` | GitHub repository (`owner/name`) whose latest release they come from. |

## Search (Comet)

Comet's settings are in `docker-compose.yml`, under `comet`. The ones there use public sources that need no account. To add your
own, for example Prowlarr or Jackett, or switch one off, put the lines that differ in `docker-compose.override.yml`:

```yaml
services:
  comet:
    environment:
      SCRAPE_ZILEAN: "false"
      SCRAPE_PROWLARR: live
      PROWLARR_URL: http://192.168.1.30:9696
      PROWLARR_API_KEY: ...
```

[Comet's own list](https://github.com/g0ldyy/comet/blob/v2.59.0/.env-sample) explains every setting.

## Memory

Each container has a ceiling (`mem_limit` in `docker-compose.yml`) well above normal use, so that one in trouble can't take the machine
down with it. If a container restarts by itself under load, raise it:
`docker inspect -f '{{.State.OOMKilled}}' ftbtv-comet-1` says `true` if this was the reason.

## Rarely needed

These go in `.env` as well.

| Setting | Default | What it does |
|---|---|---|
| `SECRET_KEY` | made on the first start | Signs sign-ins and links. The server keeps its own in the file `secret_key` next to the database. If you set one: at least 32 random characters. |
| `ACCESS_TOKEN_MINUTES`, `REFRESH_TOKEN_DAYS` | `15`, `90` | How long a sign-in lasts: a device that isn't used for 90 days has to sign in again. |
| `STREAM_TOKEN_HOURS` | `12` | How long a stream link works. |
| `LINK_CACHE_SECONDS` | `1800` | How long a TorBox link is reused before asking for a new one. |
| `TORBOX_MAX_RPS`, `COMET_MAX_RPS`, `TORRENTIO_MAX_RPS` | `2`, `1`, `1` | Most requests per second to each service. |
| `COMET_TIMEOUT_SECONDS`, `TORRENTIO_TIMEOUT_SECONDS` | `20`, `15` | How long a search waits for each. |
| `COMET_URL` | `http://comet:8000` | A Comet of your own. Set it in `docker-compose.yml`. It must allow torrent-only configurations. |
| `TORBOX_API_BASE` | `https://api.torbox.app/v1/api` | TorBox's API address. |
| `OPENSUBTITLES_USER_AGENT` | `ftbtv v0.1` | Sent to OpenSubtitles. |
| `FTBTV_LOOPS` | `1` in the image | Background work (new episodes, checking files). Only one container may have it on. |
| `DATA_DIR`, `APK_DIR`, `DATABASE_URL`, `FFPROBE_PATH` | | Paths inside the container. |
| `EXPOSE_API_DOCS` | `false` | Serves interactive API documentation at `/docs`, for everyone. |
| `DEV_AUTH_BYPASS` | `false` | Development only: lets anyone act as anyone. The server refuses to start with it on a public address. |
