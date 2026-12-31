# Contributing

Bug reports and pull requests are welcome. For anything bigger than a fix, open an issue first, so nobody works on
something that won't be merged.

## Reporting a bug

Look in [troubleshooting](docs/troubleshooting.md) first. Then open an issue with what you did, what happened, and the log lines from that moment.
**Never post API keys, `.env`, or video links** (a TorBox link contains your key). Please don't ask for help finding
particular films.

## Working on the code

| Folder | What | Start with |
|---|---|---|
| `server/` | API, web app, admin portal (Python 3.12, FastAPI) | below |
| `android/` | Android TV and phone app (Kotlin, Compose) | [android/README.md](android/README.md) |
| `desktop/` | Windows app (Kotlin, Compose for Desktop, libmpv) | [desktop/README.md](desktop/README.md) |
| `builder/` | Docker image that builds the apps | [docs/building-apps.md](docs/building-apps.md) |
| `docker-compose.yml`, `install.sh` | Running it | [docs/install.md](docs/install.md) |

How it fits together: [docs/architecture.md](docs/architecture.md). Why it's done this way:
[docs/decisions.md](docs/decisions.md). How to change particular things: [docs/customising.md](docs/customising.md).
For coding agents, and a good summary for people: [AGENTS.md](AGENTS.md). The interface between server and apps is
[docs/api.md](docs/api.md): change the server, the apps and that file together, and keep older apps working, because
people don't update at the same moment.

### Server

With [uv](https://docs.astral.sh/uv/):

```bash
cd server
uv sync
uv run ruff check .
uv run pytest
```

The tests need no keys and no network. A development server, with the keys in your environment or in `server/.env`:

```bash
uv run uvicorn app.main:app --reload --port 8100
```

### Apps

JDK 17, and the Android SDK for `android/`:

```bash
cd android && ./gradlew testDebugUnitTest
cd desktop && ./gradlew test
```

### Scripts

`shellcheck install.sh builder/build-apps.sh extras/plex-sync/plex-sync.sh` has to stay quiet. Secrets never go into program arguments or output.

## Pull requests

- One change per pull request, with a test where that makes sense. The checks on GitHub run the same commands as above.
- Test data: public-domain titles and made-up names, no real hashes, keys, addresses or accounts.
- Don't weaken the sign-in limits, the content security policy or the token handling in passing; make that its own
  discussion.
- By contributing you agree that your work is published under the [GPL-3.0](LICENSE).

## Releasing the server

Raise `__version__` in `server/app/__init__.py`, then push a tag with the same number: `git tag v1.2.3 && git push origin v1.2.3`.
`release-server.yml` runs the tests and publishes the image. The apps are released separately, see
[docs/building-apps.md](docs/building-apps.md#publishing-a-release).
