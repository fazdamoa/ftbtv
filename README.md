<div align="center">
  <img src="design/logo/emblem.svg" alt="" width="72">
  <h1>ftbtv</h1>
  <p>A self-hosted, Plex-style app for <a href="https://torbox.app">TorBox</a>. Pick a film or show, press play, and the server
  finds a release, adds it to TorBox and streams it.</p>
</div>

![Home screen](docs/images/app-home-rows.jpg)

- Browse everything on TMDB, not just what you've already added
- Finds releases with [Comet](https://github.com/g0ldyy/comet) and Torrentio, and picks one your device can play
- Continue watching, next up, watchlist, trailers, subtitles
- Adds new episodes of the shows you follow
- Invite-only accounts and an admin page
- Video goes straight from TorBox to your device, not through your server

**Apps:** Android / Android TV (APK), Windows (EXE) and a web app. The APK and EXE are on the
[Releases page](https://github.com/fazdamoa/ftbtv/releases), and your own server offers them too.

> [!IMPORTANT]
> The server uses one TorBox account: yours. TorBox puts its API key in every video link, so **anyone you invite can find
> your key**. TorBox's [terms](https://torbox.app/terms) also don't allow sharing an account without their permission.

## Quick start

You need [Docker](https://docs.docker.com/engine/install/) on a 64-bit machine (Intel/AMD or ARM) with about 2 GB of memory, a
[TorBox API key](https://torbox.app/settings) (paid plan) and a free
[TMDB API key](https://www.themoviedb.org/settings/api).

1. Get [docker-compose.yml](docker-compose.yml) and [.env.example](.env.example):

   ```bash
   mkdir ftbtv && cd ftbtv
   curl -fsSLO https://raw.githubusercontent.com/fazdamoa/ftbtv/main/docker-compose.yml
   curl -fsSL -o .env https://raw.githubusercontent.com/fazdamoa/ftbtv/main/.env.example
   ```

2. Fill in `.env`: your two keys, and the address of this machine.

   ```bash
   TORBOX_API_KEY=...
   TMDB_API_KEY=...
   PUBLIC_BASE_URL=http://192.168.1.20:8000
   ```

3. Start it:

   ```bash
   docker compose up -d
   ```

## First run

In these steps, replace `192.168.1.20` with your server's address.

1. **Create your account.** It asks for a password (at least 10 characters), and makes you the administrator:

   ```bash
   docker compose exec api ftbtv create-admin yourname
   ```

2. **Sign in.** The web app is at `http://192.168.1.20:8000`.

3. **Install the apps.** Your server hands them out; it downloads them when it first starts, so give it a few minutes.

   | Device | Open this on the device |
   |---|---|
   | Android phone | `http://192.168.1.20:8000/get`, download the APK and allow the install |
   | Android TV | `http://192.168.1.20:8000/install`, in the **Downloader** app from the TV's app store |
   | Windows | `http://192.168.1.20:8000/get`, download the EXE. Windows warns once: **More info → Run anyway** |

4. **Point the app at your server.** On first start it asks for the server address: enter `http://192.168.1.20:8000`, then sign in. On
   a TV, you can scan the code on the screen with your phone instead of typing a password.

5. **Add other people** in the admin portal, `http://192.168.1.20:8000/admin`. Sign in with the same account and create an invite link
   for each person. It also shows devices and watch history, and lets you disable accounts.

At home that's all: no domain or certificate needed. To use it away from home, you need a domain with HTTPS, for example
[through Cloudflare](docs/cloudflare.md).

<details>
<summary>Rather answer a few questions?</summary>

[install.sh](install.sh) does the quick start and creates your account. Read it first if you like; it's short.

```bash
curl -fsSLO https://raw.githubusercontent.com/fazdamoa/ftbtv/main/install.sh
bash install.sh
```

</details>

## Updating

```bash
docker compose pull && docker compose up -d
```

## Documentation

| | |
|---|---|
| [Server setup](docs/install.md) | addresses, installing the apps, inviting people, updating |
| [Where to run it](docs/hosting.md) | at home, or on a free or cheap cloud server |
| [Cloudflare](docs/cloudflare.md) | your own domain, proxied or with a tunnel |
| [Reverse proxy](docs/reverse-proxy.md) | Caddy, Nginx, Traefik, Tailscale |
| [Settings](docs/configuration.md) | everything you can put in `.env` |
| [Troubleshooting](docs/troubleshooting.md) | when something doesn't work |
| [Picks by Claude](extras/agent-picks/README.md) | optional: Claude suggests what to watch next, on your Home, every week |
| [Customising](docs/customising.md) | home rows, which releases it picks, search sources, branding, your own features |
| [How it works](docs/architecture.md) | and the [API](docs/api.md) |
| [Building the apps](docs/building-apps.md) | only if you want to change them |

Using a coding agent? Point it at [AGENTS.md](AGENTS.md).

## Contributing

Issues and pull requests are welcome, see [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems
[privately](SECURITY.md).

## Licence

[GPL-3.0](LICENSE). Third-party parts are listed in [THIRD-PARTY.md](THIRD-PARTY.md).

<!-- Required by TMDB; keep this sentence as it is. -->
This product uses the TMDB API but is not endorsed or certified by TMDB.

ftbtv hosts no content and isn't affiliated with TorBox, TMDB, Plex or any other service named here.
