# Access and hardening

**What you get:** fewer people who can even reach your server, and control over those who can.

A fresh installation is already careful: accounts by invite, sign-in limits, and nothing reachable but port 8000.
[SECURITY.md](../../SECURITY.md) describes that, and what it can't protect: **every signed-in device can find your
TorBox key.** So the choice of who gets an account matters more than anything on this page.

| You want | Where |
|---|---|
| No access from outside at all | [Home network](../install.md#the-address) or [Tailscale](../reverse-proxy.md#tailscale) |
| Hide the admin portal | [Cloudflare Access](#hide-the-admin-portal) |
| Only visitors from your country | [A Cloudflare rule](#only-some-countries) |
| Stop a person or a device | [below](#stop-a-person-or-a-device) |
| Stricter sign-in limits, shorter sessions | [below](#sign-in-limits-and-sessions) |

The two Cloudflare parts only work if every visitor comes [through Cloudflare](../cloudflare.md), with a tunnel or proxied. With a
proxy of your own the traffic doesn't pass Cloudflare, so its rules do nothing.

## Hide the admin portal

[Hide the admin page](../cloudflare.md#hide-the-admin-page) has the steps. Cloudflare
then asks for a code sent to your email address before anybody sees the sign-in page.

- Use the path `admin`. It covers everything below it as well.
- Never protect the whole address or `/v1`: the apps can't answer Cloudflare's question.
- The apps' own admin functions (making invites) use `/v1/admin/…` and aren't behind Access. They need the sign-in of
  an administrator.

## Only some countries

This blocks everyone outside the countries you name. In the Cloudflare dashboard, open your domain, then **Security →
Security rules → Create rule → Custom rules**. The free plan has room for five. Choose **Edit expression** and enter,
with your own name and countries:

```
(http.host eq "media.example.com" and not ip.src.country in {"GB" "IE"})
```

Action: **Block**. The codes are two capital letters, [ISO 3166](https://www.iso.org/obp/ui/#search): `GB`, not `UK`.
The host part keeps your other websites out of it. Test it: open the address with a VPN set to another country and you
should get Cloudflare's block page, while at home everything still works.

What it breaks:

- **Travelling.** Abroad, nothing works for your people: signing in, browsing or starting something. Films downloaded
  before still play. A SIM card from home usually counts as home, a hotel's Wi-Fi doesn't. You can add the country for
  a while, but you need to get into the Cloudflare dashboard for that, not into ftbtv.
- **VPNs.** Somebody whose VPN comes out elsewhere is blocked, also when they're at home.
- **Mistakes in the country.** It's looked up from the address, and that's now and then wrong, mostly with mobile and
  satellite providers. The person sees Cloudflare's page, and the apps only say that they can't reach the server.
- The video isn't affected. It comes from TorBox, which doesn't know your rule. A film that's already playing stops at
  the next moment the player asks your server for its link again, for example after a seek.

It isn't a lock either: a VPN in the right country gets past it. It does keep away most of the automated scanning.

**Use Block, not Managed Challenge or JS Challenge**, for anything the apps use. Only a browser can solve those. For
the same reason leave **Bot Fight Mode** off for the domain: Cloudflare says it may challenge apps, and a rule can't
make an exception.

## Sign-in limits and sessions

| What | Where | Default |
|---|---|---|
| How long a device stays signed in unused | `REFRESH_TOKEN_DAYS` | 90 days |
| How long a stream link works | `STREAM_TOKEN_HOURS` | 12 hours |
| Wrong passwords for one name from one address | `LOGIN_MAX_FAILURES` | 5 in 15 minutes |
| Wrong passwords from one address | `IP_LOGIN_MAX_FAILURES` | 30 in 15 minutes |
| Wrong passwords for one name from anywhere | `ACCOUNT_LOGIN_MAX_FAILURES` | 20 in an hour |
| New accounts from one address | `limit=10` in `auth/routes.py` and `auth/join.py` | 10 an hour |

The first two are settings, given in [`.env`](../configuration.md#rarely-needed). Don't go much below
12 hours for links: a film paused longer than that has to be started again. The others are constants in
`server/app/auth/service.py`. Lower limits stop guessing sooner, but a stranger can then also lock your people out
more easily. Don't raise them.

All of them count per address, so they're only as good as the address the server sees. If everybody shares one limit,
or you run your own proxy, read [Reverse proxy](../reverse-proxy.md). Set
`CLIENT_IP_HEADER` only behind Cloudflare: with anything else, an attacker can invent a new address for each try.

## Stop a person or a device

- **One device**: the admin portal, the person's page, sign out that device. People can do it themselves under
  Settings.
- **A person**: disable the account in the admin portal. It stops within half a minute, also in the apps. The history
  stays, and you can enable it again.
- **A forgotten or leaked password**: `docker compose exec api ftbtv reset-password <name>`. It signs them out everywhere.
- **Any time you no longer trust someone, or a device is lost or stolen: replace the TorBox key too.** They may have
  kept it. [How to do that](../install.md#replacing-the-torbox-key).

The server's own secret key is something else: it signs sign-ins and links. If a copy of the server's data leaked, replace the TorBox
key and make a new secret key too. The apps recover by themselves:
`docker compose exec api rm /data/secret_key && docker compose restart api`.

## The machine itself

- Keep `.env` and `secrets/` readable for you only: `chmod 600 .env`.
- Update the system and Docker, and [the server](../install.md#updating) now and then.
- Sign in over SSH with a key and not a password, if the machine is on the internet.
- Don't open port 8000 to the internet. Behind a proxy or tunnel, set `FTBTV_PORT=127.0.0.1:8000`. Docker's ports go around `ufw`.

## Check it

1. From outside, on mobile data without Wi-Fi: open the address, `/admin`, and an app.
2. Enter a wrong password six times for a name that doesn't exist. The sixth time it should tell you to wait. Then
   sign in from another connection. If that's blocked as well, the server doesn't see the real addresses.

If you changed code in `auth/`:
`cd server && uv run pytest tests/test_auth.py tests/test_auth_join.py tests/test_hardening.py tests/test_client_ip.py`.

## Keep it when you update

Cloudflare's rules live at Cloudflare, and `.env` is left alone. Changed constants need
[your own fork](../customising.md#keeping-your-changes-when-you-update).

## Prompt for a coding agent

> Read AGENTS.md, SECURITY.md and docs/guides/access-and-hardening.md. Check how my server is reached and protected,
> without reading the values in .env and without changing anything. Look at which ports are
> published, whether the client address header fits the way in, and the permissions of .env and secrets/. Give
> me a list with the most important thing first, and for each point what to do and what it would break. For
> Cloudflare, write out the steps and the rule for me to enter; my countries are COUNTRIES. Never ask me for a key.
