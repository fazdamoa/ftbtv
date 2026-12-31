"""Which address the rate limits see: proxies are believed only when configured, and clients can't choose their own."""

import re
from pathlib import Path

import pytest
from httpx import ASGITransport, AsyncClient
from uvicorn.middleware.proxy_headers import ProxyHeadersMiddleware

from app.auth import service

CLIENT = "203.0.113.7"
PROXY = "172.20.0.5"  # a container on a Docker bridge network
DOCKERFILE = (Path(__file__).parents[1] / "Dockerfile").read_text()
DEFAULT = re.search(r"^ENV FORWARDED_ALLOW_IPS=(\S+)$", DOCKERFILE, re.M)[1]
TRUSTED = "172.16.0.0/12"  # what docs/reverse-proxy.md says to set


@pytest.fixture
def seen(monkeypatch):
    """seen(peer, headers) → the address the API uses for a request arriving from `peer`, behind the same uvicorn
    middleware as in the container."""
    from app.main import create_app

    got = []
    real = service.client_ip
    monkeypatch.setattr(service, "client_ip", lambda request: got.append(real(request)) or got[-1])
    app = ProxyHeadersMiddleware(create_app(), trusted_hosts=TRUSTED)

    async def _seen(peer: str, headers: dict | list | None = None) -> str:
        transport = ASGITransport(app=app, client=(peer, 40000))
        async with AsyncClient(transport=transport, base_url="http://test") as c:
            r = await c.post("/v1/auth/device/start", json={"deviceName": "tv"}, headers=headers)
        assert r.status_code == 200
        return got[-1]

    return _seen


def test_dockerfile_trusts_nobody():
    assert DEFAULT == "127.0.0.1"
    cmd = re.search(r"^CMD (.+)$", DOCKERFILE, re.M)[1]
    assert '"--http", "h11"' in cmd  # the parser with a limit on header size
    assert "--proxy-headers" in cmd and "--forwarded-allow-ips" not in cmd  # the flag would override the variable


async def test_no_proxy_headers_are_ignored(seen):
    for name in ("X-Forwarded-For", "CF-Connecting-IP", "X-Real-IP", "Forwarded"):
        assert await seen(CLIENT, {name: "198.51.100.1"}) == CLIENT, name


async def test_proxy_that_replaces_the_header(seen):
    """Caddy sends only the address it was connected from."""
    assert await seen(PROXY, {"X-Forwarded-For": CLIENT}) == CLIENT
    assert await seen(PROXY, {"X-Forwarded-For": "192.168.1.20"}) == "192.168.1.20"  # someone on the home network
    assert await seen(PROXY, {"X-Forwarded-For": CLIENT, "CF-Connecting-IP": "198.51.100.1"}) == CLIENT


async def test_proxy_that_appends_to_the_header(seen):
    """nginx's $proxy_add_x_forwarded_for keeps what the client sent in front: the last entry is the real one."""
    assert await seen(PROXY, {"X-Forwarded-For": f"198.51.100.1, {CLIENT}"}) == CLIENT
    assert await seen(PROXY, {"X-Forwarded-For": f"127.0.0.1, 172.20.0.9, {CLIENT}"}) == CLIENT
    assert await seen(PROXY, [("X-Forwarded-For", "198.51.100.1"), ("X-Forwarded-For", CLIENT)]) == CLIENT


async def test_named_header_only(seen, set_env):
    set_env(CLIENT_IP_HEADER="CF-Connecting-IP")
    assert await seen(PROXY, {"CF-Connecting-IP": CLIENT}) == CLIENT
    assert await seen(PROXY, {"CF-Connecting-IP": "2001:DB8::1"}) == "2001:db8::1"
    assert await seen(PROXY, {"CF-Connecting-IP": CLIENT, "X-Real-IP": "198.51.100.1"}) == CLIENT
    # missing, not an address, or several of them: fall back to the connection
    assert await seen(PROXY) == PROXY
    assert await seen(PROXY, {"CF-Connecting-IP": "anything\t"}) == PROXY
    assert await seen(PROXY, {"CF-Connecting-IP": f"{CLIENT}, 198.51.100.1"}) == PROXY
    assert await seen(PROXY, [("CF-Connecting-IP", "198.51.100.1"), ("CF-Connecting-IP", CLIENT)]) == PROXY


async def test_untrusted_proxy_is_logged_once(seen, caplog):
    service._warn_untrusted_proxy.cache_clear()
    for _ in range(3):
        assert await seen("192.168.7.2", {"X-Forwarded-For": CLIENT}) == "192.168.7.2"
    assert sum("FORWARDED_ALLOW_IPS" in r.message for r in caplog.records) == 1
    service._warn_untrusted_proxy.cache_clear()
    await seen(PROXY, {"X-Forwarded-For": CLIENT})
    assert sum("FORWARDED_ALLOW_IPS" in r.message for r in caplog.records) == 1


async def test_spoofed_header_doesnt_dodge_the_limit(client):
    codes = [
        (await client.post("/v1/auth/device/start", json={}, headers={"CF-Connecting-IP": f"198.51.100.{i}"}))
        for i in range(21)
    ]
    assert [r.status_code for r in codes] == [200] * 20 + [429]
