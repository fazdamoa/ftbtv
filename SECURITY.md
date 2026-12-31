# Security

## Reporting a problem

Please don't open a public issue for a security problem. Use **Security → Report a vulnerability** on this repository's
GitHub page, which only the maintainers can read. Say what an attacker could do and how to reproduce it. Leave out real
keys and links.

Only the newest version gets fixes.

## What to know when you run a server

**Devices can see your TorBox key.** TorBox's video links contain it, so every signed-in device, and everything a link
passes through (a Chromecast, for example), can read it. With the key somebody can use your TorBox account. If you stop
trusting a person or a device: disable the account in the admin portal **and** replace the key at TorBox. See
[docs/install.md](docs/install.md#replacing-the-torbox-key).

**`.env` is the keys to everything**: TorBox, TMDB and the tunnel. Make it
readable by you only (`chmod 600 .env`). The server's data contains accounts (passwords hashed with Argon2) and everybody's watch history.

**Being in the `docker` group is as good as being root** on that machine. That's true of Docker in general.

**The admin portal** is at `/admin` on the same address as everything else. It has its own sign-in, for administrators
only, with limits on guessing. With Cloudflare you can put [Access in front of
it](docs/cloudflare.md#hide-the-admin-page).

**App files** come from the Releases of this repository, over HTTPS, and are compared
with that release's checksums. That catches damaged files, not a malicious release: whoever controls the repository
controls both. Installed apps check for themselves: Android and Windows both refuse an update that wasn't signed by whoever
built the installed app, so a server can't push a program of its own.

## How it's protected

- Only the server's one port is reachable. The containers have no root rights on the machine, and read-only file systems.
- Plain http is refused for any address that isn't on your own network.
- Accounts are by invite. Invites work once and expire.
- Sign-in attempts are limited per address and per account. Which address counts is explained in
  [docs/architecture.md](docs/architecture.md#limits-per-address).
- The size of requests, and what each account can ask for in a short time are limited as well, and so are the memory and
  the number of processes of each container.
- Sessions use short-lived tokens with rotating refresh tokens. Using an old one again ends the session.
- Pages have a strict content security policy, and forms are protected against being sent from other sites.
- Stream tokens and keys are left out of the server's log.
