# Making it your own

Many things are a setting. The rest is code you can change, and these guides say where. Each one tells you what's a
setting and what isn't, names the files, shows how to check your change, and ends with a prompt for a coding agent.

| Guide | For example |
|---|---|
| [Name, logo and colours](guides/branding.md) | your own name, logo, accent colour, app id |
| [The home screen](guides/home-screen.md) | add, remove or reorder rows; kids' rows; anime; languages |
| [Picks by Claude](../extras/agent-picks/README.md) | rows Claude fills every week from what you've watched; [other AIs](guides/agent-picks.md) |
| [Choosing versions](guides/choosing-versions.md) | smaller files, no 4K on one TV, preferred languages, release groups |
| [Search sources](guides/search-sources.md) | Prowlarr or Jackett, switching a source off, writing a new one |
| [Access and hardening](guides/access-and-hardening.md) | who can reach the server, countries, sign-in limits, accounts |
| [Extras](guides/extras.md) | Plex history, ratings, subtitles, "Up next", notifications |
| [TV and app look](guides/tv-and-app-look.md) | text size, buttons, how much fits on a TV, previews without a device |
| [Building on top](guides/building-on-top.md) | a new endpoint, a new page, your own client |

## Just settings

Settings go in `.env`, and `docker compose up -d` applies them. [configuration.md](configuration.md) lists them all. Things set
per person or device are in the apps themselves, under Settings: quality, languages, subtitles, passthrough, download
limits.

## Changing code

What you need depends on what you change:

| You change | Then | People see it |
|---|---|---|
| `server/` (also the web app, home rows, ranking) | [run your own build](#running-your-own-server-code) | at once, in every app |
| `android/` or `desktop/` | build the apps, see [building-apps.md](building-apps.md) | after they install your build |

So look for a way to do it on the server first. A new home row, for instance, needs no new app.

Try a change before it reaches your server:

```bash
cd server
uv sync
uv run ruff check . && uv run pytest
uv run uvicorn app.main:app --reload --port 8100     # then open http://127.0.0.1:8100
```

`uv` is a tool that installs the right Python and the server's libraries into this folder, away from the rest of your
system. [Install it](https://docs.astral.sh/uv/getting-started/installation/) once; you don't need Python yourself.

The development server reads its settings from the environment or from `server/.env`. It has its own database in
`server/data/`, so make an account with `uv run python -m app.cli create-admin alex`. With a real TorBox key, playing
something there adds it to your account.

Some tests describe the standard behaviour, such as the order of the home rows. If you change that on purpose, change
the test too; the guides say which ones to expect.

## Running your own server code

The quick start uses a ready-made image. To run your own code, work in a clone of the repository:

```bash
git clone https://github.com/fazdamoa/ftbtv.git && cd ftbtv
```

Put your `.env` there, and a file `docker-compose.override.yml`, which git ignores:

```yaml
services:
  api:
    image: ftbtv-local
    build: ./server
```

Then `docker compose up -d --build`, now and after every change. The project name is the same, so it carries on with the accounts and
history you already have on that machine.

## Keeping your changes when you update

**Settings only.** Nothing to do: `.env` and `docker-compose.override.yml` are yours.

**Code changes: your own fork.** Fork the repository on GitHub and clone that instead. When the original has a new version:

```bash
git remote add upstream https://github.com/fazdamoa/ftbtv.git     # once
git fetch upstream && git merge upstream/main
```

Fix conflicts, run the tests, push, and on the server run `git pull && docker compose up -d --build`.

Small commits, and new code in new files, make merging easy. Before a merge, look for changes to
`server/app/models.py`: the database has [no migrations](../AGENTS.md#the-database), so your own columns need care.

### Which apps your server hands out

The server downloads the original's apps, which is right as long as you only changed the server. If you changed the apps, either

- [put your build on the server](building-apps.md#putting-them-on-your-server) and set `APPS_DOWNLOAD=false`, or
- publish it as a [release on your fork](building-apps.md#publishing-a-release) and set `APPS_REPO=<you>/ftbtv`.

Raise `versionCode` for each build, because apps only install higher numbers.

Android won't replace the original app with yours, because it's signed with another key. Everyone uninstalls once, or
you give yours [its own app id](guides/branding.md#an-app-id-of-your-own) so both can be installed.

The licence is [GPL-3.0](../LICENSE): if you give changed apps to other people, they're entitled to the changed
source. A public fork takes care of that.

## With a coding agent

[AGENTS.md](../AGENTS.md) tells Claude Code, Codex, Cursor and similar tools how this project is built and what must
not break. Most read it by themselves when you open the folder. Then paste the prompt from a guide and fill in the
blanks.

Don't paste keys, `.env` or video links into a chat. An agent doesn't need them to change the code.
