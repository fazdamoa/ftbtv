# Troubleshooting

```bash
docker compose ps               # what's running
docker compose logs -f api      # what the server is doing (Ctrl+C to stop)
docker compose logs comet       # what each search source found
```

**Before you post a log or a screenshot**, remove API keys and video links: a TorBox link contains your key.

## Starting

**"required variable … is missing in .env"**: fill it in, and run the command in the folder with `docker-compose.yml`.

**"ftbtv refuses to start"** in the log: the lines after it say what to change in `.env`.

**"port is already allocated"** or **"address already in use"**: another program uses port 8000. See
[Another port](install.md#another-port).

**"permission denied" from Docker**: use `sudo docker compose …`, or add yourself to the `docker` group and log in again:
`sudo usermod -aG docker $USER`.

**"Your kernel does not support memory limit capabilities"**: harmless. Some Raspberry Pi systems have memory accounting
switched off, so Docker leaves the containers' memory limits out and everything else works. To have them, add
`cgroup_enable=memory cgroup_memory=1` to the end of the one line in `/boot/firmware/cmdline.txt` and restart the Pi.

**TorBox refuses the key**: copy it again from [torbox.app/settings](https://torbox.app/settings), and check that the
plan is a paid, active one; the free plan has no API access.

**No titles, no pictures**: the TMDB key is wrong. The log says so.

## The address doesn't work

Look on the server first: `curl http://127.0.0.1:8000/healthz` should print `"ok":true`. If it does, the problem is on the way to it.

- **Works on the server but not on other devices**: `PUBLIC_BASE_URL` has to be the machine's own address, not `localhost`. A firewall
  on the machine may also be blocking port 8000 (`sudo ufw allow 8000`).
- **Works on mobile data but not at home**: your router can't reach its own public address from inside. Look for
  "NAT loopback" or "hairpin NAT" in its settings, or use a [tunnel](cloudflare.md#tunnel).
- **Cloudflare error 1033**: the tunnel isn't connected. See `docker compose logs cloudflared`; a wrong token says so.
- **Cloudflare error 502** with a tunnel: the route's Service URL isn't exactly `http://api:8000`.
- **Cloudflare error 521 or 522**: Cloudflare can't reach port 443 on your server. Check the firewall and `FTBTV_PORT`.
- **Cloudflare error 525 or 526**: something is wrong with the certificate in `certs/`, see [cloudflare.md](cloudflare.md#proxied).
- **The app says the address must use https**: plain http only works for addresses on your own network, see
  [install.md](install.md#with-and-without-https).

## Signing in

**"Too many wrong passwords. Try again in 15 minutes."**: after five wrong ones, sign-in is blocked for a while, also
with the right password. It clears by itself; `docker compose restart api` on the server clears it at once.

**Everybody is blocked at the same time**: the server sees all visitors as one address, so your own proxy isn't passing
on the real one, or the server hasn't been told to use it. The log then says it's ignoring `X-Forwarded-For`. See
[reverse-proxy.md](reverse-proxy.md) or [cloudflare.md](cloudflare.md#the-visitors-address).

**Forgot the password**: `docker compose exec api ftbtv reset-password <name>`.

**The TV's code is refused**: codes work for ten minutes. Check the clock on the server (`date`).

## Memory

**A container keeps restarting, or searches fail when several people use it**: it may have reached its memory limit.
[configuration.md](configuration.md#memory) says how to check and raise it.

## Playing

**"Nothing found" for one title**: no release that TorBox has ready suits this device. Try **Request**, which downloads
one, or **Versions** to see what there is. Very new films often have nothing usable yet.

**"Nothing found" for everything**: search is failing. The public search sites
Comet asks are sometimes down; waiting usually helps. `docker compose logs comet` shows how many results each one gave.

**"Worker … exited with code 1" in Comet's log**: normal, once or twice, in the first two minutes after its first start.

**TorBox errors**: check [torbox.app](https://torbox.app) for the state of your plan and of their service. TorBox also
limits how many torrents may be downloading at once; requests wait until there's room.

**Stutters**: the video doesn't pass through your server, so look at the device's own connection. In the app, set
Quality to a lower one, or choose a smaller file under **Versions**.

**No surround sound**: turn on audio passthrough in the app's settings, and check that the TV passes it on to the
receiver.

**It doesn't play in the browser**: the web app plays what the browser itself can decode. The Android and Windows apps
play far more.

## Apps

**`/get` says the server has no app**: it downloads them when it starts, which takes a few minutes, and tries again every hour if that
failed. `docker compose logs api | grep ftbtv.apps` says how it went. Or get them from the
[Releases page](https://github.com/fazdamoa/ftbtv/releases) yourself.

**"App not installed" on Android**: the installed app was signed with another key, for example one you built yourself.
Uninstall it, then install the new one and sign in again.

**Windows protected your PC**: the installer isn't code-signed. Choose **More info**, then **Run anyway**.

## Still stuck

[Open an issue](https://github.com/fazdamoa/ftbtv/issues) and include what you did, what happened, and the log lines from that moment,
without keys and links.
