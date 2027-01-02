"""Requests to an agent outside ftbtv: offering, asking, taking, finishing, giving up, and the script that listens."""

import asyncio
import importlib.util
import json
from argparse import Namespace
from datetime import timedelta
from pathlib import Path
from types import SimpleNamespace

import pytest
from sqlalchemy import update

from app import cli
from app.agent import service as agent
from app.agent.models import AgentListener, AgentRequest
from app.db import sessionmaker
from app.models import utcnow
from app.picks import service as picks
from app.picks.models import NextPicks
from tests.test_catalog_support import H

ASK = {"action": "refresh-picks"}


async def listen(user, wait=0):
    return await agent.next_request(user.id, ["refresh-picks"], wait)


async def ask(client, user):
    return await client.post("/v1/agent/requests", json=ASK, headers=H(user))


async def state(client, user) -> dict:
    return (await client.get("/v1/agent", headers=H(user))).json()


async def age(model, column: str, by: timedelta) -> None:
    async with sessionmaker()() as db:
        await db.execute(update(model).values({column: utcnow() - by}))
        await db.commit()


async def finish(user, request_id, error=None) -> bool:
    async with sessionmaker()() as db:
        return await agent.finish(db, user.id, request_id, error)


async def test_only_offered_while_an_agent_listens(client, user, admin):
    assert await state(client, user) == {"actions": [], "requests": []}
    r = await ask(client, user)
    assert r.status_code == 409 and r.json()["type"] == "agent_offline"
    assert await listen(user) is None
    assert (await state(client, user))["actions"] == ["refresh-picks"]
    assert (await state(client, admin))["actions"] == []
    assert (await ask(client, admin)).status_code == 409
    await age(AgentListener, "seen_at", agent.LISTENING + timedelta(seconds=5))
    assert (await state(client, user))["actions"] == []


async def test_from_asking_to_done(client, user, admin):
    await listen(user)
    await listen(admin)
    r = await ask(client, user)
    assert r.status_code == 202 and r.json()["status"] == "queued"
    assert (await ask(client, user)).json()["id"] == r.json()["id"]  # a second press changes nothing
    assert await listen(admin) is None  # somebody else's
    taken = await listen(user)
    assert taken.id == r.json()["id"] and await listen(user) is None
    await age(AgentListener, "seen_at", timedelta(minutes=20))  # busy, so not asking for more
    s = await state(client, user)
    assert s["actions"] == ["refresh-picks"] and s["requests"][0]["status"] == "running"
    assert not await finish(admin, taken.id)
    assert await finish(user, taken.id)
    assert await state(client, user) == {
        "actions": ["refresh-picks"],  # still offered, though the agent hasn't asked for more yet
        "requests": [{"id": taken.id, **ASK, "status": "done", "message": None}],
    }
    assert not await finish(user, taken.id, "too late")


async def test_a_waiting_agent_gets_it_right_away(client, user, monkeypatch):
    monkeypatch.setattr(agent, "POLL", 0.01)
    waiting = asyncio.create_task(listen(user, wait=20))
    while not (await state(client, user))["actions"]:  # noqa: ASYNC110
        await asyncio.sleep(0.01)
    asked = (await ask(client, user)).json()
    assert (await asyncio.wait_for(waiting, 5)).id == asked["id"]


@pytest.mark.parametrize("taken", [False, True])
async def test_unfinished_requests_are_given_up(client, user, taken):
    await listen(user)
    first = (await ask(client, user)).json()
    if taken:
        await listen(user)
    await age(AgentRequest, "updated_at", timedelta(hours=1))
    r = (await state(client, user))["requests"][0]
    assert r["status"] == "failed" and r["message"]
    await listen(user)
    assert (await ask(client, user)).json()["id"] != first["id"]


async def test_limits(client, user):
    await listen(user)
    for _ in range(agent.ASKS_PER_DAY):
        assert (await ask(client, user)).status_code == 202
        assert await finish(user, (await listen(user)).id, "No\nluck.")
    assert (await state(client, user))["requests"][0]["message"] == "No luck."
    assert (await ask(client, user)).status_code == 429
    bad = await client.post("/v1/agent/requests", json={"action": "rm -rf"}, headers=H(user))
    assert bad.status_code == 400


async def test_one_agent_for_everyone(client, user, admin):
    await agent.next_request(user.id, ["refresh-picks"], 0, everyone=True)
    assert (await state(client, admin))["actions"] == ["refresh-picks"]
    asked = (await ask(client, admin)).json()
    assert (await ask(client, user)).json()["id"] == asked["id"]  # the same one, whoever asks
    assert (await agent.next_request(user.id, ["refresh-picks"], 0, everyone=True)).id == asked["id"]
    assert await finish(user, asked["id"])
    for who in (user, admin):
        assert (await state(client, who))["requests"][0]["status"] == "done"
    for _ in range(agent.ASKS_PER_DAY - 1):
        assert (await ask(client, user)).status_code == 202
        assert await finish(user, (await agent.next_request(user.id, ["refresh-picks"], 0, everyone=True)).id)
    assert (await ask(client, admin)).status_code == 429  # one limit for all
    await listen(user)  # from now on only for its own account
    assert (await state(client, admin))["actions"] == []


async def test_a_set_that_is_ready_shows_at_once(client, user, admin):
    both = ["refresh-picks", "prepare-picks"]

    async def work():
        r = await agent.next_request(user.id, both, 0, everyone=True)
        return r and (r.id, r.action)

    async def keep_ready(name):
        async with sessionmaker()() as db:
            await db.merge(NextPicks(user_id=user.id, rows=[{"id": name, "title": name, "items": []}], everyone=True))
            await db.commit()

    async def shown(who):
        async with sessionmaker()() as db:
            return [r["id"] for r in await picks.current(db, who.id)]

    first = await work()
    assert first[1] == "prepare-picks"  # nothing ready yet: that comes first
    assert await finish(user, first[0], "No luck.") and await work() is None  # not again right away
    await age(AgentRequest, "updated_at", agent.PREPARE_RETRY)
    again = await work()
    assert again[1] == "prepare-picks"
    await keep_ready("one")
    assert await finish(user, again[0])
    assert (await state(client, admin))["requests"] == []  # apps don't see any of this
    await age(AgentListener, "seen_at", timedelta(days=1))
    assert (await state(client, admin))["actions"] == ["refresh-picks"]  # works once without the agent
    await work()

    assert (await ask(client, admin)).json()["status"] == "done"
    assert await shown(admin) == await shown(user) == ["one"]
    preparing = await work()
    assert preparing[1] == "prepare-picks"
    r = (await ask(client, user)).json()  # pressed again before the next set is there
    assert r["status"] == "queued"
    await keep_ready("two")
    assert await finish(user, preparing[0])
    assert await work() is None  # answered with that set
    assert (await state(client, user))["requests"][0]["status"] == "done" and await shown(user) == ["two"]
    assert (await work())[1] == "prepare-picks"

    await keep_ready("old")
    await age(NextPicks, "updated_at", picks.NEXT_MAX_AGE)
    assert (await ask(client, user)).json()["status"] == "queued"
    bad = await client.post("/v1/agent/requests", json={"action": "prepare-picks"}, headers=H(user))
    assert bad.status_code == 400


async def test_cli(client, user, capsys):
    await cli._agent_next(user.username, ["refresh-picks"], 0)
    assert json.loads(capsys.readouterr().out) is None
    asked = (await ask(client, user)).json()
    await cli._agent_next(user.username, ["refresh-picks"], 0)
    assert json.loads(capsys.readouterr().out) == {"id": asked["id"], **ASK}
    await cli._agent_done(user.username, asked["id"], None)
    with pytest.raises(SystemExit, match="isn't running"):
        await cli._agent_done(user.username, asked["id"], None)
    with pytest.raises(SystemExit, match="No such user"):
        await cli._agent_next("nobody", ["refresh-picks"], 0)


@pytest.mark.parametrize("error", [None, SystemExit("claude failed: /home/alex/secret")])
def test_the_script_answers_every_request(tmp_path, monkeypatch, error):
    path = Path(__file__).parents[2] / "extras/agent-picks/agent_picks.py"
    spec = importlib.util.spec_from_file_location("agent_picks", path)
    script = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(script)
    calls, now = [], [0]
    monkeypatch.setattr(script, "time", SimpleNamespace(monotonic=lambda: now[0]))

    def ftbtv(conf, *args):
        cli.build_parser().parse_args(args)  # the server knows these commands
        calls.append(args)
        if args[0] == "agent-next":
            return {"id": 7, **ASK} if len(calls) == 1 else None
        now[0] = script.LISTEN_FOR + 1
        return {"ok": True}

    def refresh(*args, later):
        assert not later
        if error:
            raise error

    monkeypatch.setattr(script, "ftbtv", ftbtv)
    monkeypatch.setattr(script, "refresh", refresh)
    script.listen({}, Namespace(), "alex", tmp_path)
    done = calls[-1]
    assert done[:4] == ("agent-done", "7", "--user", "alex") and ("--error" in done) == bool(error)
    assert "secret" not in " ".join(done)
