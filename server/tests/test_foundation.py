import pytest

from app.ids import ItemId, parse_item_id


def test_item_ids_roundtrip():
    for raw, kind in [("m603", "movie"), ("s1399", "show"), ("s1399:1", "season"), ("s1399:1:3", "episode")]:
        i = parse_item_id(raw)
        assert i.kind == kind and str(i) == raw
    assert parse_item_id("s1399:2:5") == ItemId("episode", 1399, 2, 5)
    for bad in ["", "x1", "m", "s1:", "m1:2", "s1:2:3:4"]:
        with pytest.raises(ValueError):
            parse_item_id(bad)


async def test_healthz(client):
    r = await client.get("/healthz")
    assert r.status_code == 200 and r.json()["ok"] is True


async def test_unauthenticated_is_problem_json(client):
    from fastapi import Depends

    from app.deps import current_user
    from app.main import create_app

    app = create_app()

    @app.get("/_probe")
    async def probe(u=Depends(current_user)):
        return {"id": u.id}

    from httpx import ASGITransport, AsyncClient

    async with AsyncClient(transport=ASGITransport(app=app), base_url="http://t") as c:
        r = await c.get("/_probe")
        assert r.status_code == 401 and r.headers["content-type"].startswith("application/problem+json")
