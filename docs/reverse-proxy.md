# Reverse proxy

For your own domain without Cloudflare, or if a proxy already runs on the machine. The domain has to point at your server, and ports
80 and 443 have to reach it.

In `.env`, whichever proxy you use:

```bash
PUBLIC_BASE_URL=https://media.example.com
FTBTV_PORT=127.0.0.1:8000             # only the proxy can reach it
FORWARDED_ALLOW_IPS=172.16.0.0/12     # believe the visitor's address from the proxy (Docker's own networks)
```

Then `docker compose up -d`. The last line matters for the limit on password guesses: without it everybody shares one limit. Only
use it together with the line above it, and never set it to `*`.

## Caddy

Gets the certificate by itself. The whole `Caddyfile`:

```
media.example.com {
	reverse_proxy 127.0.0.1:8000
}
```

## Nginx

```nginx
server {
    listen 443 ssl;
    server_name media.example.com;
    # ssl_certificate and ssl_certificate_key, for example from certbot

    location / {
        proxy_pass http://127.0.0.1:8000;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

## Traefik, Nginx Proxy Manager and other proxies in Docker

They reach ftbtv over a Docker network, not over `127.0.0.1`. Add the proxy's network in `docker-compose.override.yml`, here
called `proxy`, and send the name to `http://api:8000`:

```yaml
services:
  api:
    networks: [default, proxy]
    labels:                      # Traefik only
      traefik.enable: "true"
      traefik.docker.network: proxy
      traefik.http.routers.ftbtv.rule: Host(`media.example.com`)
      traefik.http.routers.ftbtv.tls.certresolver: letsencrypt
      traefik.http.services.ftbtv.loadbalancer.server.port: 8000

networks:
  proxy:
    external: true
```

If the server's log says it's ignoring `X-Forwarded-For`, your network has another range: `docker network inspect proxy` shows it.
Put that in `FORWARDED_ALLOW_IPS`.

## Tailscale

A private network between your own devices, without a domain or open ports. Every device needs the Tailscale app.

1. Install Tailscale on the server. In its admin console, turn on MagicDNS and HTTPS certificates.
2. `sudo tailscale serve --bg 8000`. It prints an address like `https://box.tail1234.ts.net`.
3. Use the three lines above, with that address as `PUBLIC_BASE_URL`.
