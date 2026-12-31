# Cloudflare

For using ftbtv away from home with your own domain. The domain's DNS has to be on Cloudflare; the free plan is enough. Only the
app's data goes through Cloudflare. The video comes straight from TorBox.

| | [Tunnel](#tunnel) | [Proxied](#proxied) |
|---|---|---|
| Works behind any router, no open port | yes | no, needs port 443 |
| Certificate on your server | not needed | needed (free, from Cloudflare) |
| Runs next to ftbtv | one more container | nothing |

If you're not sure, take the tunnel. It's fewer steps.

## Tunnel

1. In the [Cloudflare dashboard](https://dash.cloudflare.com), open **Networking → Tunnels** and choose **Create a tunnel**.
   Cloudflare shows an install command. Don't run it, but copy the long text in it that starts with `ey`: that's the token.
2. In `.env`:

   ```bash
   PUBLIC_BASE_URL=https://media.example.com
   FTBTV_PORT=127.0.0.1:8000
   CLIENT_IP_HEADER=cf-connecting-ip
   TUNNEL_TOKEN=ey...
   ```

3. Next to `docker-compose.yml`, make a file `docker-compose.override.yml`:

   ```yaml
   services:
     cloudflared:
       image: cloudflare/cloudflared:latest
       command: tunnel --no-autoupdate run
       restart: unless-stopped
       environment:
         TUNNEL_TOKEN: ${TUNNEL_TOKEN}
   ```

4. `docker compose up -d`
5. In the dashboard, open the tunnel's **Routes** tab: **Add route → Published application**. Enter your name
   (`media.example.com`), leave the path empty, and set the Service URL to `http://api:8000`.

**Already running cloudflared** on this machine, outside Docker? Skip steps 1 and 3, and use the Service URL `http://127.0.0.1:8000`.

## Proxied

Cloudflare connects to port 443 on your server, and the server answers with a certificate from Cloudflare.

1. **DNS**: add an `A` record for `media.example.com` with your server's public address, and leave it **Proxied** (orange cloud).
2. **Certificate**: in **SSL/TLS → Origin Server**, choose **Create Certificate** and keep the defaults. Save the two texts next to
   `docker-compose.yml` as `certs/origin.pem` (certificate) and `certs/origin.key` (private key). The server runs as user 1000 and
   has to be able to read them:

   ```bash
   sudo chown -R 1000 certs && sudo chmod 600 certs/origin.key
   ```

3. **Encryption**: in **SSL/TLS → Overview**, set the mode to **Full (strict)**. With *Flexible*, everything between Cloudflare
   and your server would be unencrypted, passwords and TorBox links included.
4. In `.env`:

   ```bash
   PUBLIC_BASE_URL=https://media.example.com
   FTBTV_PORT=443
   CLIENT_IP_HEADER=cf-connecting-ip
   ```

5. Next to `docker-compose.yml`, make a file `docker-compose.override.yml`:

   ```yaml
   services:
     api:
       environment:
         UVICORN_SSL_CERTFILE: /certs/origin.pem
         UVICORN_SSL_KEYFILE: /certs/origin.key
       volumes:
         - ./certs:/certs:ro
   ```

6. `docker compose up -d`
7. **Firewall**: let only [Cloudflare's addresses](https://www.cloudflare.com/ips/) reach port 443, in your provider's firewall or
   your router. Otherwise somebody who finds your server's address can go around Cloudflare, and around the limit on password guesses.

Is something else already using port 443? Then let that send the name to ftbtv: see [Reverse proxy](reverse-proxy.md).

## The visitor's address

Behind Cloudflare, the server sees Cloudflare's address instead of the visitor's. `CLIENT_IP_HEADER=cf-connecting-ip` tells it where
to find the real one, which the limit on password guesses needs. Take the line out again if you stop using Cloudflare: without
Cloudflare in front, anyone can make that header up.

## Hide the admin page

Optional: with Cloudflare Access, a stranger can't even see the admin sign-in. Cloudflare first sends you a code by email.

1. Open **Zero Trust** in the dashboard. The first time it asks for a team name and a plan; choose **Free**.
2. **Access controls → Applications → Create new application → Self-hosted and private**.
3. Add two public hostnames: `media.example.com` with the path `admin`, and `media.example.com` with the path `admin/*`.
4. Add a policy: action **Allow**, include **Emails**, your address.
5. In a private window, check that `/admin` and `/admin/login` both show Cloudflare's page, and `/get` doesn't.

**Only protect `/admin`, never the whole address.** The apps can't get past Cloudflare's login page.

To let in only some countries, see [Access and hardening](guides/access-and-hardening.md#only-some-countries).

Cloudflare renames these pages now and then. Its own guides:
[tunnels](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/get-started/create-remote-tunnel/),
[origin certificates](https://developers.cloudflare.com/ssl/origin-configuration/origin-ca/),
[Access](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/self-hosted-public-app/).
