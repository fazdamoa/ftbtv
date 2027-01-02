"""Admin commands: `docker compose exec api ftbtv …` on a server, `uv run python -m app.cli …` in development.

ftbtv create-admin <username> [--password-stdin]
ftbtv invite [--days 7]
ftbtv reset-password <username> [--password-stdin]
ftbtv import-taste <history.jsonl> --user <username> [--source plex]
ftbtv import-plex <watch-state.jsonl> --user <username>
ftbtv export-viewing --user <username>
ftbtv import-picks <picks.json> --user <username> [--everyone] [--next] | [--moods]
ftbtv agent-next <action>… --user <username> [--everyone] [--wait 300]
ftbtv agent-done <request id> --user <username> [--error "what to tell them"]
"""

import argparse
import asyncio
import getpass
import sys

from app.agent.service import AGENT_ACTIONS
from app.auth import service
from app.config import get_settings
from app.db import init_db, reset_engine, sessionmaker
from app.deps import ProblemError


def _read_password(from_stdin: bool) -> str:
    if from_stdin:
        return sys.stdin.readline().rstrip("\r\n")
    pw = getpass.getpass("Password: ")
    if getpass.getpass("Repeat password: ") != pw:
        raise SystemExit("Passwords don't match.")
    return pw


async def _create_admin(username: str, password: str) -> None:
    async with sessionmaker()() as db:
        user = await service.create_user(db, username, password, is_admin=True)
        await db.commit()
        print(f"Created admin {user.username!r} (id {user.id}).")


async def _invite(days: int) -> None:
    async with sessionmaker()() as db:
        inv = await service.create_invite(db, None, days)
        print(f"{get_settings().public_base_url.rstrip('/')}/join?code={inv.code}")
        print(f"For one person, until {service.iso(inv.expires_at)}.", file=sys.stderr)


async def _reset_password(username: str, password: str) -> None:
    async with sessionmaker()() as db:
        user = await service.find_user(db, username)
        if user is None:
            raise SystemExit(f"No such user: {username}")
        await service.set_password(db, user, password)
        await db.commit()
        n = await service.revoke_all_sessions(db, user.id)
        print(f"Password reset for {user.username!r}; {n} session(s) signed out.")


async def _import_taste(path: str, username: str, source: str) -> None:
    """JSON lines {kind: movie|show, tmdbId, plays, lastViewedAt (unix s), title} → taste_seeds (replaces this
    user's rows from `source`), then fetches TMDB details for each so their recommendations are stored."""
    import json
    from datetime import UTC, datetime

    from sqlalchemy import delete

    from app.catalog import recs
    from app.catalog import service as catalog
    from app.ids import parse_item_id
    from app.models import TasteSeed

    rows = []
    from pathlib import Path

    text = await asyncio.to_thread(Path(path).read_text, encoding="utf-8")
    for line in text.splitlines():
        if not line.strip():
            continue
        d = json.loads(line)
        kind = {"movie": "m", "show": "s"}.get(d.get("kind"))
        if not kind or not int(d.get("tmdbId") or 0):
            continue
        at = datetime.fromtimestamp(int(d.get("lastViewedAt") or 0), UTC).replace(tzinfo=None)
        rows.append(
            TasteSeed(item_id=f"{kind}{int(d['tmdbId'])}", source=source, plays=int(d.get("plays") or 1), last_at=at)
        )
    async with sessionmaker()() as db:
        user = await service.find_user(db, username)
        if user is None:
            raise SystemExit(f"No such user: {username}")
        await db.execute(delete(TasteSeed).where(TasteSeed.user_id == user.id, TasteSeed.source == source))
        seen: set[str] = set()
        for r in rows:
            if r.item_id not in seen:
                seen.add(r.item_id)
                r.user_id = user.id
                db.add(r)
        await db.commit()
        print(f"Imported {len(seen)} titles for {user.username!r} from {source}.")
    ok = 0
    for item_id in sorted(seen):
        try:
            async with sessionmaker()() as db:
                i = parse_item_id(item_id)
                kind = "movie" if i.kind == "movie" else "show"
                body = await catalog.fetch_title_body(kind, i.tmdb_id)  # always fresh: recommendations change
                await catalog._upsert_title(db, kind, i.tmdb_id, body, await catalog.get_title(db, kind, i.tmdb_id))
                await db.commit()
                ok += 1
        except Exception as e:  # noqa: BLE001
            print(f"  {item_id}: {type(e).__name__}", file=sys.stderr)
    recs.invalidate()
    print(f"TMDB details ready for {ok}/{len(seen)}.")


async def _import_plex(path: str, username: str) -> None:
    """Episode/movie watch state exported from Plex (extras/plex-sync) → progress. Safe to repeat."""
    from pathlib import Path

    from app.catalog import recs
    from app.playback import external

    records = external.parse_lines(await asyncio.to_thread(Path(path).read_text, encoding="utf-8"))
    async with sessionmaker()() as db:
        user = await service.find_user(db, username)
        if user is None:
            raise SystemExit(f"No such user: {username}")
        credits = await external.import_credits(db, records)
        r = await external.import_watch_state(db, user.id, records)
        finished = await external.sweep_finished(db)
        await db.commit()
    recs.invalidate()
    print(
        f"Plex → {user.username!r}: {r.read} read, {r.added} added, {r.updated} updated, {r.unchanged} unchanged, "
        f"{r.skipped} skipped; {credits} credits markers updated; {finished} now count as watched."
    )


async def _export_viewing(username: str) -> None:
    """What this user has watched, as JSON on stdout, for an agent that chooses picks."""
    import json

    from app.picks import service as picks

    async with sessionmaker()() as db:
        user = await service.find_user(db, username)
        if user is None:
            raise SystemExit(f"No such user: {username}")
        print(json.dumps(await picks.export_viewing(db, user.id), ensure_ascii=False))


async def _import_picks(
    path: str, username: str, everyone: bool = False, moods: bool = False, later: bool = False
) -> None:
    """Picks from an agent (format: app/picks/service.py) → rows on this user's Home. Prints what was kept as JSON."""
    import json
    from pathlib import Path

    from pydantic import ValidationError

    from app.picks import service as picks

    try:
        text = await asyncio.to_thread(Path(path).read_text, encoding="utf-8")
        data = (picks.MoodsIn if moods else picks.PicksIn).model_validate_json(text)
    except ValidationError as e:
        raise SystemExit(f"Not a picks file: {e}") from None
    async with sessionmaker()() as db:
        user = await service.find_user(db, username)
        if user is None:
            raise SystemExit(f"No such user: {username}")
        if moods:
            result = await picks.import_moods(db, user.id, data)
        else:
            result = await picks.import_picks(db, user.id, data, everyone=everyone, later=later)
    print(json.dumps(result, ensure_ascii=False))
    if result["dropped"] and not result["kept"]:
        raise SystemExit("None of the picks could be used; Home still has the previous ones.")


async def _agent_next(username: str, actions: list[str], wait: float, everyone: bool = False) -> None:
    """Waits for something this user asks an agent for. Prints {"id", "action"}, or null when nothing came."""
    import json

    from app.agent import service as agent

    async with sessionmaker()() as db:
        user = await service.find_user(db, username)
    if user is None:
        raise SystemExit(f"No such user: {username}")
    r = await agent.next_request(user.id, actions, wait, everyone)
    print(json.dumps({"id": r.id, "action": r.action} if r else None))


async def _agent_done(username: str, request_id: int, error: str | None) -> None:
    import json

    from app.agent import service as agent

    async with sessionmaker()() as db:
        user = await service.find_user(db, username)
        if user is None:
            raise SystemExit(f"No such user: {username}")
        if not await agent.finish(db, user.id, request_id, error):
            raise SystemExit("That request isn't running.")
    print(json.dumps({"ok": True}))


async def _run(args: argparse.Namespace) -> None:
    await init_db()
    try:
        if args.cmd == "create-admin":
            await _create_admin(args.username, _read_password(args.password_stdin))
        elif args.cmd == "invite":
            await _invite(args.days)
        elif args.cmd == "reset-password":
            await _reset_password(args.username, _read_password(args.password_stdin))
        elif args.cmd == "import-taste":
            await _import_taste(args.path, args.user, args.source)
        elif args.cmd == "import-plex":
            await _import_plex(args.path, args.user)
        elif args.cmd == "export-viewing":
            await _export_viewing(args.user)
        elif args.cmd == "import-picks":
            await _import_picks(args.path, args.user, args.everyone, args.moods, args.next)
        elif args.cmd == "agent-next":
            await _agent_next(args.user, args.actions, args.wait, args.everyone)
        elif args.cmd == "agent-done":
            await _agent_done(args.user, args.id, args.error)
    except ProblemError as e:
        raise SystemExit(f"{e.title}: {e.detail}" if e.detail else e.title) from None
    finally:
        await reset_engine()


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="ftbtv", description="ftbtv admin")
    sub = p.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("create-admin", help="create an admin user")
    c.add_argument("username")
    c.add_argument("--password-stdin", action="store_true", help="read the password from the first stdin line")
    i = sub.add_parser("invite", help="print an invite link for one person")
    i.add_argument("--days", type=int, default=7)
    r = sub.add_parser("reset-password", help="set a new password and sign out all sessions")
    r.add_argument("username")
    r.add_argument("--password-stdin", action="store_true")
    t = sub.add_parser("import-taste", help="import outside watch history (e.g. Plex) to seed recommendations")
    t.add_argument("path")
    t.add_argument("--user", required=True)
    t.add_argument("--source", default="plex")
    x = sub.add_parser("import-plex", help="merge watch state exported from Plex into progress (repeatable)")
    x.add_argument("path")
    x.add_argument("--user", required=True)
    v = sub.add_parser("export-viewing", help="print what somebody has watched as JSON, for an agent")
    v.add_argument("--user", required=True)
    k = sub.add_parser("import-picks", help="replace the picks on somebody's Home (see docs/guides/agent-picks.md)")
    k.add_argument("path")
    k.add_argument("--user", required=True)
    whose = k.add_mutually_exclusive_group()
    whose.add_argument("--everyone", action="store_true", help="show them to every account")
    whose.add_argument("--moods", action="store_true", help='these are for "What do you feel like watching?"')
    k.add_argument("--next", action="store_true", help="keep them ready for when somebody asks for new picks")
    n = sub.add_parser("agent-next", help="wait for a request to an agent (see docs/guides/agent-picks.md)")
    n.add_argument("actions", nargs="+", choices=AGENT_ACTIONS)
    n.add_argument("--user", required=True)
    n.add_argument("--everyone", action="store_true", help="take requests from every account")
    n.add_argument("--wait", type=int, default=300, help="seconds, at most 600")
    d = sub.add_parser("agent-done", help="say that such a request is finished")
    d.add_argument("id", type=int)
    d.add_argument("--user", required=True)
    d.add_argument("--error", help="it failed: a sentence for the person who asked")
    return p


def main(argv: list[str] | None = None) -> None:
    asyncio.run(_run(build_parser().parse_args(argv)))


if __name__ == "__main__":
    main()
