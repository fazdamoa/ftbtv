"""POST /v1/client-log: a player log from the web app, written to the server's log."""

import logging

from app import client_log


def H(user):
    return {"X-Dev-User": str(user.id)}


def entry(caplog) -> str:
    (rec,) = [r for r in caplog.records if r.name == "ftbtv.client"]
    return rec.getMessage()


async def test_logged_under_its_own_name(client, user, caplog):
    caplog.set_level(logging.INFO)
    r = await client.post("/v1/client-log", json={"log": "UA: x\n[10:00:00] video: playing 1.0"}, headers=H(user))
    assert r.status_code == 204 and r.content == b""
    assert entry(caplog) == "log sent by alice:\n  | UA: x\n  | [10:00:00] video: playing 1.0"


async def test_cant_forge_log_lines(client, user, caplog):
    caplog.set_level(logging.INFO)
    fake = "2026-01-01 00:00:00,000 INFO ftbtv.auth: forged"
    evil = f"a\r{fake}\r\n{fake}\n\n\x85{fake} {fake}\x0b\x0c\x1b[2J\x00‮\tend \ud800"
    r = await client.post("/v1/client-log", content=json_ascii(evil), headers=H(user))
    assert r.status_code == 204
    head, *lines = entry(caplog).splitlines()
    assert head == "log sent by alice:"
    assert len(lines) == 4 and all(x.startswith("  | ") for x in lines)
    assert all(x.isprintable() for x in lines)
    assert lines[-1].endswith("???[2J?? end ?")


async def test_secrets_are_redacted(client, user, caplog):
    caplog.set_level(logging.INFO)
    text = "GET https://cdn.example/dl/1?token=SECRET&x=1 then /s/AAA.BBB and /sub/CCC-DDD"
    await client.post("/v1/client-log", json={"log": text}, headers=H(user))
    line = entry(caplog)
    assert not any(s in line for s in ("SECRET", "AAA", "BBB", "CCC", "DDD"))
    assert "?token=<redacted>&x=1" in line


async def test_validation_and_size(client, user):
    assert (await client.post("/v1/client-log", json={"log": "x"})).status_code == 401
    for kw in (
        {"json": {}},
        {"json": {"log": 5}},
        {"json": ["log"]},
        {"content": b"not json"},
        {"json": {"log": "x" * (client_log.MAX_CHARS + 1)}},
        {"content": b'{"log": "' + b"x" * client_log.MAX_BODY + b'"}'},
    ):
        from app import ratelimit

        ratelimit.reset()
        r = await client.post("/v1/client-log", headers=H(user), **kw)
        assert r.status_code == 400 and r.json()["type"] == "validation"
    ok = await client.post("/v1/client-log", json={"log": "é" * client_log.MAX_CHARS}, headers=H(user))
    assert ok.status_code == 204


async def test_rate_limited_per_user(client, user, admin):
    codes = [
        (await client.post("/v1/client-log", json={"log": "x"}, headers=H(user))).status_code
        for _ in range(client_log.MAX_PER_HOUR + 1)
    ]
    assert codes == [204] * client_log.MAX_PER_HOUR + [429]
    assert (await client.post("/v1/client-log", json={"log": "x"}, headers=H(admin))).status_code == 204


def json_ascii(text: str) -> bytes:
    import json

    return json.dumps({"log": text}).encode()
