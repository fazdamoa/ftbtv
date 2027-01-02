# Instructions for coding agents

ftbtv is a self-hosted streaming app on top of [TorBox](https://torbox.app). The server (Python) finds and ranks
releases, adds one to the owner's TorBox account and hands the app a signed link that redirects to TorBox. Video never
passes through the server. Clients: Android (phone and TV), Windows, and a web app the server serves.

Are you here to install, update or fix a server? Go to [Running a server for someone](#running-a-server-for-someone).
Are you here to change something? Look in [docs/customising.md](docs/customising.md) first: many wishes are a setting,
and the rest have a guide with the exact files.

## Map

| Path | What |
|---|---|
| `server/app/main.py` | App factory, routers, security headers |
| `server/app/config.py` | Every server setting |
| `server/app/catalog/` | TMDB titles, home rows (`views.py`), recommendations (`recs.py`), ratings |
| `server/app/acquisition/` | Search (`providers/`, `search.py`), release names and ranking (`parsing.py`), what a device can play and the order (`device.py`), adding to TorBox (`acquire.py`, `service.py`), background loops (`tasks.py`) |
| `server/app/playback/` | `/v1/play`, `/s/<token>`, progress, app updates |
| `server/app/auth/`, `server/app/admin/`, `server/app/subtitles/` | Accounts and TV sign-in, admin portal, subtitles |
| `server/app/lists/` | MDBList lists people add to their Home |
| `server/app/picks/` | Home rows chosen outside ftbtv by an agent |
| `server/app/agent/` | Requests to that agent: "New picks" and the mood buttons |
| `server/app/clients/` | HTTP clients. `torbox.py` is the only code that talks to TorBox |
| `server/app/static/web/` | The web app: plain JavaScript modules, no build step |
| `android/core/` | Shared Kotlin: DTOs, API client, player logic, all ViewModels. **Compiled by the Windows app too** |
| `android/feature/tv`, `android/feature/mobile` | The two Android interfaces |
| `desktop/` | Windows app (Compose for Desktop, libmpv) and its installer |
| `docker-compose.yml`, `.env.example`, `install.sh` | Running it |
| `builder/` | Docker image that builds the apps |
| `docs/api.md` | The contract between server and clients |

Background: [docs/architecture.md](docs/architecture.md), and [docs/decisions.md](docs/decisions.md) before you "fix"
something that looks odd. [android/README.md](android/README.md) and [desktop/README.md](desktop/README.md) describe
how screens are built.

## Build, test, lint

| Part | Commands | Cost |
|---|---|---|
| Server | `cd server && uv sync --frozen && uv run ruff check . && uv run ruff format --check . && uv run pytest -q` | About 90 s, 130 MB. No keys, no network |
| One test file | `uv run pytest -q tests/test_catalog.py` | Seconds |
| Scripts | `shellcheck install.sh builder/build-apps.sh extras/plex-sync/plex-sync.sh` and `shellcheck --severity=warning builder/build.sh` | Instant |
| Compose | `docker compose config -q` (needs a filled-in `.env`) | Instant |
| Android | `cd android && ./gradlew --console=plain testDebugUnitTest` | Heavy, see below. JDK 17 and Android SDK 35 |
| Windows app | `cd desktop && ./gradlew --console=plain test` | Heavy. JDK 17 only; runs on Linux |
| Pictures of screens | `./gradlew recordRoborazziDebug` in `android/`; `test` does it in `desktop/` | Heavy |
| APK and installer | `builder/build-apps.sh` | Very heavy: 4 GB memory, 10 GB disk, x86-64 only |

Gradle needs about 3 GB of free memory and downloads a lot the first time; allow up to an hour for a cold run on a
small machine. Run one Gradle build at a time, in the background with a long timeout, and stop the daemon afterwards
(`./gradlew --stop`). Don't build on the machine that runs somebody's server unless it has room to spare. Test one
module while you work: `./gradlew :core:data:testDebugUnitTest` (Android), `./gradlew :core:data:test` (desktop).

Development server: `cd server && uv run uvicorn app.main:app --reload --port 8100`, with settings from the
environment or `server/.env` (git ignores it). Create an account with `uv run python -m app.cli create-admin alex`. A
dummy `TORBOX_API_KEY` is enough for everything except search results and playback. **With a real key, pressing play
adds a torrent to that account.**

Tests marked `live` are off by default and use real keys. Don't run them without asking.

## Changing the API

`docs/api.md` is the source of truth. A change to a request or response is one change across:

1. `docs/api.md`
2. the server: shared types in `server/app/schemas.py`, the rest next to its route
3. Kotlin DTOs in `android/core/model` (`Types.kt`, `Endpoints.kt`) with a JSON fixture in its
   `src/test/resources/fixtures`
4. for a new endpoint, all four of `FtbtvApi`, `RetrofitFtbtvApi`, `SwitchableFtbtvApi`, `FakeFtbtvApi` in
   `android/core/data`
5. the web app (`server/app/static/web/`), if it uses it
6. tests on both sides

The Windows app gets 3 and 4 from the shared source. People update their apps at different times, so **only add**: new
optional fields, new endpoints, new row ids. Don't rename, remove or change the meaning of something an installed app
uses. Apps ignore unknown fields and draw home rows they don't know.
[docs/guides/building-on-top.md](docs/guides/building-on-top.md) walks through a whole endpoint.

## Must stay true

- **TorBox: add only.** Never delete, pause, stop or otherwise control a torrent, in code or by hand. The account may
  be used by other programs. The only write is `add_magnet`.
- **The TorBox key** is never in a log line, an exception, a database row or an API response. The one exception is the
  redirect target of `/s/<token>`, which TorBox requires. Never log or return that address. Errors from TorBox go
  through `_redact`.
- **Clients get `/s/<token>` links**, signed and tied to a session, and subtitles as `/sub/<token>`. Never send a
  TorBox link in a JSON answer.
- **No video through the server**: no proxying, no transcoding.
- **Proxy headers are ignored by default.** `CLIENT_IP_HEADER` is for servers behind Cloudflare only, and `FORWARDED_ALLOW_IPS`
  for a reverse proxy that is the only way in. Anywhere else, clients can fake those headers and get around the sign-in
  limits. Never set `FORWARDED_ALLOW_IPS=*`.
- **Refresh tokens rotate.** Using an old one ends the session. Every client refreshes one at a time
  (`TokenAuthenticator`, `refresh()` in `api.js`, across browser tabs too) and stores the new pair before using it.
- **Web app**: the content security policy allows no inline script and no other site's scripts. Text from the API goes
  in through `h()` as text or attributes, never `innerHTML`. Server-made HTML pages escape every value.
- **Plain http only for local addresses.** The rule exists in `ServerAddress.kt` and in `is_local_url` in
  `config.py`; keep them the same.
- **One `api` container, one worker.** It runs the background loops (`FTBTV_LOOPS=1`), and rate limits, caches and
  play sessions live in its memory. Never scale it or add workers.
- **Updates are signed.** Android and the Windows app only install an update made with the keys in `secrets/`. Never
  publish or copy a `.exe` without its `.exe.sig`, never replace those keys, and never commit `secrets/`.
- Don't weaken rate limits, CSRF checks, token handling or the container hardening while doing something else.
- The TMDB sentence ("This product uses the TMDB API but is not endorsed or certified by TMDB.") stays, word for word.

## The database

SQLite, created from the models at start (`init_db` in `server/app/db.py`, which runs `create_all`). **There is no
migration tool.**

- A new table appears by itself. If it's in a new `models.py`, import that file in `init_db`.
- A new column on an existing table does **not** appear. A new installation works and so do the tests, because they
  start empty; on an existing server every query on that table fails with `no such column`.

So prefer a new table, or an existing JSON column such as `Title.extra`. If it must be a column, make it nullable and
add it in `init_db` after `create_all`: look at `PRAGMA table_info(<table>)`, and run `ALTER TABLE … ADD COLUMN …` if
it's missing. Test that on a database made by the old code, not only on an empty one. Renaming or dropping columns
breaks going back to the previous version, so don't.

## Shared Kotlin: what breaks the Windows app

`desktop/core/*/build.gradle.kts` compiles `android/core/*/src/main/java` directly, minus a list of excluded files
that have a `Desktop*.kt` replacement. These break it:

- a new `android.*`, `androidx.datastore`, `androidx.core`, `androidx.media3` or `androidx.activity` import in a
  shared file
- a new `R.` resource or `BuildConfig` reference in a shared file
- a new function in an excluded file that shared code calls, without the same one in the replacement
- a new field in `AppSettings` without mapping it in `desktop/core/data/…/settings/JsonStores.kt` (a test catches
  this)
- different versions of Kotlin, coroutines, serialization or Retrofit in the two `libs.versions.toml`

After any change in `android/core`, run the desktop tests as well. Details:
[desktop/README.md](desktop/README.md#modules-and-shared-source).

## Conventions

- Python 3.12, 120 columns, `ruff` rules in `server/pyproject.toml`. Async everywhere; no blocking I/O in a request.
  Route handlers commit explicitly. Errors: `raise ProblemError(status, "slug", "Title", "detail")`.
- Kotlin: no dependency injection framework, one immutable state class per ViewModel, screens split into a stateful
  route and a stateless `XxxContent`. Colours, sizes and text styles come from `Tokens.kt`, never raw values.
- Comments say what the code does or why, for a stranger. Match the wording of the interface: short, plain, no jargon.
- Test data: public-domain titles, `alex`, `media.example.com`, made-up hashes. No real keys, hashes, addresses or
  people.
- **A new server setting has two places**: `config.py` and `docs/configuration.md`, plus `.env.example` if most people would want
  it. The container gets everything in `.env`. Keep `docker-compose.yml` small.
- Don't add a dependency for something small. If you add one to the server, update `uv.lock` (`uv lock`).

## Done means

1. The tests and linters of every part you touched pass, and new behaviour has a test. If you changed `android/core`,
   that includes `desktop/`. If you couldn't run something, say so.
2. `docs/` matches: `api.md` for the API, `configuration.md` for settings, `decisions.md` for a choice somebody might
   question.
3. For a visible change you looked at it: a screenshot test, or the web app in a browser.
4. An existing database still works, and so does an app that hasn't been updated.
5. No keys, links, personal details or build output in the change.

## Ask your user first

Stop and ask before you:

- add anything to TorBox: playing or requesting a title, following a show, running with a real key and `FTBTV_LOOPS=1`
- delete `.env` or `secrets/`, remove Docker volumes (`docker compose down -v` deletes all accounts and history), or run any `prune`
- stop or update a server while people may be watching
- change or create a key, or replace the TorBox key
- disable an account, sign somebody out, change a password or make an invite
- make the server reachable from the internet, or change DNS, a firewall, a tunnel or Cloudflare
- commit, push, open a pull request, publish a release or upload an app file

## Running a server for someone

The user-facing documentation is [README.md](README.md) and [docs/install.md](docs/install.md). Everything is plain
`docker compose`, run in the folder with `docker-compose.yml`.

### Tell them first

Every signed-in device can find the TorBox key, and TorBox's terms limit sharing an account. They need a paid TorBox plan, a free
TMDB key, and a 64-bit machine with Docker, about 2 GB of memory and 10 GB of disk.

### Secrets

- Never ask for a key, password or tunnel token in the chat, and never repeat one you come across.
- Let the user type them into `.env`, in their own terminal.
- Don't read `.env` (`cat`, `grep`, an editor tool). To see whether a setting is there:
  `grep -c '^TORBOX_API_KEY=.' .env`.
- These print secrets: `docker compose config` without `-q`, `docker inspect`, and `env` inside a container. `set -x` and
  command-line arguments leak them too.
- An invite link lets anyone who has it make an account. Give it to your user only.

### Set up

1. Get `docker-compose.yml`, and `.env.example` as `.env` ([quick start](README.md#quick-start)). `chmod 600 .env`.
2. Set `PUBLIC_BASE_URL`: at home `http://<the machine's address>:8000`. For use away from home follow
   [docs/cloudflare.md](docs/cloudflare.md) or [docs/reverse-proxy.md](docs/reverse-proxy.md), including the settings about the visitor's
   address. The steps in a dashboard are for the user.
3. The user puts the two keys in `.env`.
4. `docker compose up -d`. Comet's first start takes up to two minutes; the server is there sooner.
5. The user runs `docker compose exec api ftbtv create-admin <name>` in their own terminal: it asks for a password. (Without a
   terminal: `docker compose exec -T api ftbtv create-admin <name> --password-stdin`, password on stdin.)

`install.sh` does the same and asks questions, so it needs a terminal too.

### Check

```bash
docker compose ps                              # api, comet and comet-postgres, all healthy
curl -fsS http://127.0.0.1:8000/healthz        # or the port in FTBTV_PORT
docker compose logs --no-log-prefix --since 15m api
```

Then let the user sign in at the address and play something: only that proves playback works.

### Update

`docker compose pull && docker compose up -d`. If the new version doesn't work, put the previous number in `docker-compose.yml`
(`ghcr.io/fazdamoa/ftbtv:<version>`) and run `docker compose up -d` again. Don't improvise with the database.

### Troubleshoot

Start with [docs/troubleshooting.md](docs/troubleshooting.md) and the server's log. Logs hold user names and film titles: quote only the
lines that matter, and nothing that looks like a key or a TorBox link. Change one thing, run `docker compose up -d`, check again.
