# Server setup

The [quick start](../README.md#quick-start) gets a server running. This page has the details.

- [The address](#the-address) · [Installing the apps](#installing-the-apps) · [Accounts](#accounts)
- [Updating](#updating) · [Replacing the TorBox key](#replacing-the-torbox-key) · [Moving or removing it](#moving-or-removing-it)

## The address

`PUBLIC_BASE_URL` in `.env` is the address people type into the apps. Every link the server makes starts with it, so it has to
be the one you really use.

| Where you use it | `PUBLIC_BASE_URL` | You also need |
|---|---|---|
| At home | `http://192.168.1.20:8000` (the machine's own address) | nothing |
| Just this machine, to try it | `http://localhost:8000` | nothing |
| Everywhere | `https://media.example.com` | a domain with HTTPS: [Cloudflare](cloudflare.md) or a [reverse proxy](reverse-proxy.md) |
| Everywhere, only your own devices | `https://box.tail1234.ts.net` | [Tailscale](reverse-proxy.md#tailscale) on every device |

`hostname -I` or `ip -4 addr` on the machine shows its address. Give it a fixed one in your router, so it doesn't change.

### With and without HTTPS

Plain `http://` works for addresses on your own network: `localhost`, names ending in `.local` or without a dot, and private
addresses (`10.…`, `172.16.…`–`172.31.…`, `192.168.…`, `169.254.…`, and Tailscale's `100.64.…`–`100.127.…`).

For any other address the apps insist on HTTPS, and the server doesn't start without it. Passwords and links with your TorBox
key would otherwise be readable on the way. **Don't forward port 8000 to the internet**; use one of the ways above.

On plain http, anyone on your Wi-Fi could read along, so only do that on a network where you trust everybody.

### Another port

`FTBTV_PORT=8080` in `.env`, and the same port in `PUBLIC_BASE_URL`.

## Installing the apps

Open `<address>/get` on the device.

| Device | How |
|---|---|
| Android phone or tablet | Download the APK from `<address>/get` and allow the install |
| Android TV, Google TV, Fire TV | Install **Downloader** from the TV's app store and enter `<address>/install` |
| Windows | Download the EXE from `<address>/get`. It isn't code-signed, so Windows asks once: **More info → Run anyway** |
| Everything else | The web app at `<address>`. On an iPad or iPhone: **Share → Add to Home Screen** |

The app asks for the server's address first. On a TV you sign in by scanning a code with your phone.

The server downloads the APK and EXE from this project's Releases when it starts, a few hundred MB, so they can be missing for the
first few minutes. Installed apps get their updates from your server as well. `APPS_DOWNLOAD=false` turns that off.

## Accounts

```bash
docker compose exec api ftbtv create-admin alex      # another administrator
docker compose exec api ftbtv invite                 # a link for one person, valid for 7 days (--days 3)
docker compose exec api ftbtv reset-password alex    # also signs them out everywhere
```

`<address>/admin` does the same in a browser, and shows devices and history. There you can also sign out a device or disable an
account.

A disabled account stops working within half a minute, but **a device may still hold a link with your TorBox key in it**. So
when you stop trusting someone, or lose a device, also replace the key.

## Replacing the TorBox key

1. Make a new API key in [TorBox's settings](https://torbox.app/settings). The old one, and every link made with it, stops
   working.
2. Put it in `.env` and run `docker compose up -d`.

Whatever is playing at that moment stops and can be resumed. Other programs that use the same account need the new key too.

## Updating

```bash
docker compose pull && docker compose up -d
```

That gets the newest server, and the server then gets the newest apps. `docker-compose.yml` itself rarely changes; when it does,
the [release notes](https://github.com/fazdamoa/ftbtv/releases) say so.

To stay on one version, or go back to one, put its number in `docker-compose.yml`: `ghcr.io/fazdamoa/ftbtv:1.0.0`.

Comet is pinned to a build that's known to work, because its author publishes only a moving `latest`. PostgreSQL has to stay on
version 18: another major version can't read the existing files.

## Moving or removing it

Accounts, watch history and app files are in the Docker volume `ftbtv_data`. Comet's search results are in `ftbtv_comet-db`,
which fills up again by itself.

To copy your data to another machine:

```bash
docker compose stop api
docker compose cp api:/data ./ftbtv-data       # on the old machine; copy this folder and .env to the new one

docker compose create                         # on the new machine
docker run --rm -v ftbtv_data:/data -v "$PWD/ftbtv-data:/from:ro" alpine sh -c 'cp -a /from/. /data/ && chown -R 1000:1000 /data'
docker compose up -d
```

To remove everything, **including all accounts and history**: `docker compose down -v`.
