"""Internet-facing hardening: headers, rate limits, hidden API docs, tokens kept out of the access log."""

import logging

from app.main import _RedactTokens


async def test_api_docs_hidden_by_default(client):
    for path in ("/docs", "/redoc", "/openapi.json"):
        assert (await client.get(path)).status_code == 404


async def test_security_headers(client):
    r = await client.get("/healthz")
    assert r.headers["strict-transport-security"] == "max-age=31536000"  # this host only, not its subdomains
    assert r.headers["x-content-type-options"] == "nosniff"
    assert r.headers["referrer-policy"] == "no-referrer"


async def test_device_start_rate_limited_per_ip(client, cf_header):
    codes = [
        (
            await client.post(
                "/v1/auth/device/start", json={"deviceName": "tv"}, headers={"CF-Connecting-IP": "203.0.113.9"}
            )
        ).status_code
        for _ in range(21)
    ]
    assert codes[:20] == [200] * 20 and codes[20] == 429
    other = await client.post(
        "/v1/auth/device/start", json={"deviceName": "tv"}, headers={"CF-Connecting-IP": "203.0.113.10"}
    )
    assert other.status_code == 200


async def test_register_rate_limited_per_ip(client, cf_header):
    body = {
        "inviteCode": "NOPE-NOPE-NOPE",
        "username": "bob",
        "password": "x" * 12,
        "deviceName": "p",
        "deviceKind": "phone",
    }
    codes = [
        (await client.post("/v1/auth/register", json=body, headers={"CF-Connecting-IP": "203.0.113.5"})).status_code
        for _ in range(11)
    ]
    assert codes[:10] == [400] * 10 and codes[10] == 429


async def test_password_spraying_across_usernames_is_limited(client, cf_header):
    ip = {"CF-Connecting-IP": "198.51.100.7"}
    codes = []
    for i in range(31):  # a different username every time, so the per-username limit never triggers
        r = await client.post(
            "/v1/auth/login",
            json={"username": f"user{i}", "password": "wrong-password", "deviceName": "x", "deviceKind": "phone"},
            headers=ip,
        )
        codes.append(r.status_code)
    assert codes[:30] == [401] * 30 and codes[30] == 429


def test_access_log_redacts_stream_and_subtitle_tokens():
    f = _RedactTokens()
    rec = logging.LogRecord(
        "uvicorn.access",
        logging.INFO,
        "",
        0,
        '%s - "%s %s HTTP/%s" %d',
        ("1.2.3.4:0", "GET", "/s/AQAAAKsAAA.kJNnvbc3g", "1.1", 302),
        None,
    )
    f.filter(rec)
    assert "AQAAAKsAAA" not in rec.getMessage() and "/s/<redacted>" in rec.getMessage()
    rec2 = logging.LogRecord("uvicorn.access", logging.INFO, "", 0, "%s", ("GET /sub/abc.def-ghi",), None)
    f.filter(rec2)
    assert rec2.getMessage() == "GET /sub/<redacted>"
