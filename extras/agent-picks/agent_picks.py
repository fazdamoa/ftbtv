#!/usr/bin/env python3
"""Asks Claude Code what to watch next and puts the answer on someone's ftbtv Home.

    agent_picks.py [--dry-run | --listen] [--mood Horror] [--no-web] [--model M]

1. `ftbtv export-viewing` says what they've watched.
2. `claude -p` (Claude Code, with your own login) picks titles in three rows: for you, family, and one for the time of
   year when there's something to celebrate.
3. `ftbtv import-picks` checks them (they exist, aren't watched, are rated well enough) and shows them on Home.

With --mood it picks one row of that instead, above the others.

With --listen it does either whenever they press "New picks" or a mood in an app. It waits for up
to an hour and then ends, so cron starts it again with the current version. Only one runs at a time.

Settings: environment variables, or a file agent-picks.conf next to this script with NAME=value lines. See README.md.
Python's standard library only.
"""

import argparse
import datetime as dt
import fcntl
import json
import os
import shlex
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPEAT_WEEKS = 6  # don't suggest the same title again within this time
ROWS = {"for-you": 20, "family": 15, "seasonal": 12}  # titles per row, at most 20
MOOD_ROW = 12
SPARES = 8  # extra titles per row, for the ones that get dropped
CLAUDE_TIMEOUT = 1200
LISTEN_FOR = 3600  # seconds

SCHEMA = {
    "type": "object",
    "properties": {
        "seasonalTitle": {"type": "string"},
        "picks": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "row": {"enum": [*ROWS, "mood"]},
                    "kind": {"enum": ["movie", "show"]},
                    "title": {"type": "string"},
                    "year": {"type": "integer"},
                    "reason": {"type": "string"},
                },
                "required": ["row", "kind", "title", "year", "reason"],
            },
        },
    },
    "required": ["picks"],
}


def settings() -> dict[str, str]:
    conf: dict[str, str] = {}
    path = HERE / "agent-picks.conf"
    if path.exists():
        for word in shlex.split(path.read_text(encoding="utf-8"), comments=True):
            name, _, value = word.partition("=")
            conf[name] = value
    return {**conf, **os.environ}


def ftbtv(conf: dict[str, str], *args: str, stdin: str | None = None) -> dict | None:
    """Runs a command in ftbtv's api container and returns the JSON it prints."""
    default = f"docker compose --project-directory {shlex.quote(str(HERE.parent.parent))} exec -T api"
    cmd = [*shlex.split(conf.get("FTBTV_EXEC") or default), "python", "-m", "app.cli", *args]
    res = subprocess.run(cmd, input=stdin or "", capture_output=True, text=True, timeout=900)
    if res.returncode:
        sys.exit(f"ftbtv {args[0]} failed: {res.stderr.strip()[-2000:]}\n{res.stdout[-2000:]}")
    return json.loads(res.stdout)


def line(t: dict) -> str:
    about = ", ".join(filter(None, [t["kind"], t["contentRating"] or "unrated", "/".join(t["genres"][:3])]))
    watched = f", last watched {t['lastWatched']}" if t.get("lastWatched") else ""
    return f"{t['title']} ({t['year'] or '?'}; {about}{watched}{'; STOPPED WATCHING' if t.get('stopped') else ''})"


WEEKLY = """\
- for-you: for the adults, from their grown-up viewing.
- family: for children to watch with their parents. Base it on the children's titles they watch; if there are none,
  return none.
- seasonal: only if a holiday or season (Halloween, Christmas, summer, ...) is now or within about four weeks. Family or
  grown-up. Name the row in seasonalTitle, e.g. "For Halloween", 30 characters at most. If nothing is near, return
  none."""

MOOD = """\
They were asked "What do you feel like watching?" and chose: {mood}. They want to watch something now.
- mood: titles that are {mood} first and foremost, not ones that only touch on it. Choose the ones this household is
  most likely to enjoy, judged by what they liked of this kind and by the tone, pace and themes of the rest they watch.
  If they've watched little of it, start with its most accessible and best-loved titles.
- This choice comes before their notes and habits where those disagree, except for things they say they never want.
- For the adults, unless the choice itself is about family or children.
- Put the best ones for tonight first. Vary them: different decades, styles and countries, more films than series."""


def build_prompt(
    viewing: dict, suggested: list[str], notes: str, min_rating: int, country: str, mood: str | None = None
) -> str:
    def block(lines: list[str]) -> str:
        return "\n".join(lines) or "(none)"

    wanted = "\n".join(f"- {row}: {n + SPARES}" for row, n in ({"mood": MOOD_ROW} if mood else ROWS).items())
    recent = "for-you titles" if not mood else "titles"
    return f"""You are choosing films and TV series for one household's streaming app. Today is \
{dt.date.today():%A %d %B %Y}.{f" They live in {country}." if country else ""}

Return about this many titles per row, best first. Some will be dropped by a check afterwards, so don't return fewer:
{wanted}

{MOOD.format(mood=mood) if mood else WEEKLY}

Rules:
- Fit to their taste comes first: choose what this household will enjoy most. Newness and ratings only decide between
  titles that fit equally well.
- Never choose anything under WATCHED, ON THE WATCHLIST or ALREADY SUGGESTED.
- Real, released titles only, with the exact title and original release year as on themoviedb.org.
- At most three {recent} may be from the last twelve months. If you can search the web, use it to find ones that fit,
  not to chase what's popular. Take the rest from the full range of their taste. Nothing older than 1990 unless it
  stands out.
- Every Rotten Tomatoes score (critics and audience) must be {min_rating}% or more; lower ones are dropped.
- Each line under WATCHED is one title, newest first. Treat them alike. STOPPED WATCHING means they gave up on it.
- Mix well-known and less obvious titles, films and series. No sequels to things they haven't watched.
- reason: one short sentence for the viewer, naming the titles they watched that it connects to. Don't spoil anything.

WATCHED:
{block([line(t) for t in viewing["watched"]])}

ON THE WATCHLIST:
{block([line(t) for t in viewing["watchlist"]])}

ALREADY SUGGESTED:
{block(suggested)}

THEIR NOTES (what they saw elsewhere, likes and dislikes):
{notes or "(none)"}
"""


def ask_claude(prompt: str, web: bool, model: str | None, state: Path) -> dict:
    # Without the API key it uses the Claude Code login, so a stray key can't start billing by the token
    env = {k: v for k, v in os.environ.items() if k != "ANTHROPIC_API_KEY"}
    cmd = ["claude", "-p", "--output-format", "json", "--no-session-persistence", "--json-schema", json.dumps(SCHEMA)]
    cmd += ["--tools", "WebSearch", "--allowedTools", "WebSearch"] if web else ["--tools", ""]
    if model:
        cmd += ["--model", model]
    res = subprocess.run(cmd, input=prompt, capture_output=True, text=True, timeout=CLAUDE_TIMEOUT, env=env, cwd=state)
    if res.returncode:
        sys.exit(f"claude failed ({res.returncode}): {res.stderr.strip() or res.stdout[:500]}")
    out = json.loads(res.stdout)
    return out.get("structured_output") or json.loads(out["result"])


def picks_file(answer: dict, min_rating: int, mood: str | None = None) -> dict:
    titles = {
        "for-you": "Picked for you",
        "family": "Picked for the family",
        "seasonal": (answer.get("seasonalTitle") or "").strip()[:60] or "For the season",
        "mood": f"In the mood for: {mood}",
    }
    rows = []
    for row, limit in ({"mood": MOOD_ROW} if mood else ROWS).items():
        items = [
            {"kind": p["kind"], "title": p["title"][:300], "year": p["year"], "reason": p["reason"][:400]}
            for p in answer["picks"]
            if p["row"] == row
        ]
        if items:
            rows.append({"id": row, "title": titles[row], "limit": limit, "items": items[:40]})
    return {"minRating": min_rating, "rows": rows}


def listen(conf: dict[str, str], args: argparse.Namespace, user: str, state: Path) -> None:
    with (state / f"listen-{user}.lock").open("w") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return  # the one cron started earlier is still at it
        end = time.monotonic() + LISTEN_FOR
        while time.monotonic() < end:
            asked = ftbtv(conf, "agent-next", "refresh-picks", "mood-picks", "--user", user, "--wait", "300")
            if not asked:
                continue
            done = ["agent-done", str(asked["id"]), "--user", user]
            try:
                refresh(conf, args, user, state, asked.get("mood"))
            except (Exception, SystemExit) as e:  # the details are for the log, not for the app
                print(f"failed: {type(e).__name__}: {str(e)[:2000]}", flush=True)
                done += ["--error", "Claude couldn't choose anything this time. Try again later."]
            sys.stdout.flush()  # so the log is complete while waiting for the next one
            ftbtv(conf, *done)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = ap.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true", help="print Claude's picks, change nothing")
    mode.add_argument("--listen", action="store_true", help='wait for "New picks" to be pressed in an app')
    ap.add_argument("--mood", help="only one row, of this: Horror, Comedy, ...")
    ap.add_argument("--no-web", dest="web", action="store_false", help="don't let Claude search the web")
    ap.add_argument("--model", help="a Claude model, e.g. opus or sonnet")
    args = ap.parse_args()
    conf = settings()
    user = conf.get("FTBTV_USER") or sys.exit("agent-picks: set FTBTV_USER to an ftbtv username")
    base = conf.get("XDG_STATE_HOME") or Path.home() / ".local/state"
    state = Path(conf.get("STATE_DIR") or Path(base) / "ftbtv-agent-picks")
    state.mkdir(parents=True, exist_ok=True, mode=0o700)
    if args.listen:
        listen(conf, args, user, state)
    else:
        refresh(conf, args, user, state, args.mood)


def refresh(conf: dict[str, str], args: argparse.Namespace, user: str, state: Path, mood: str | None) -> None:
    """Asks Claude once and puts the answer on Home."""
    min_rating = int(conf.get("MIN_RATING") or 65)
    print(f"--- {dt.datetime.now():%F %T} {user}{f' ({mood})' if mood else ''}", flush=True)

    viewing = ftbtv(conf, "export-viewing", "--user", user)
    if not viewing["watched"]:
        sys.exit("Nothing watched yet, so there's nothing to go by.")
    history = state / f"suggested-{user}.jsonl"
    since = (dt.date.today() - dt.timedelta(weeks=REPEAT_WEEKS)).isoformat()
    past = [json.loads(x) for x in history.read_text(encoding="utf-8").splitlines()] if history.exists() else []
    suggested = [f"{p['title']} ({p['year']})" for p in past if p["date"] >= since]
    notes = state / f"notes-{user}.txt"
    prompt = build_prompt(
        viewing,
        suggested,
        notes.read_text(encoding="utf-8").strip() if notes.exists() else "",
        min_rating,
        conf.get("COUNTRY") or "",
        mood,
    )
    web = args.web and not mood  # somebody is waiting for a mood, and searching takes minutes
    picks = picks_file(ask_claude(prompt, web, args.model, state), min_rating, mood)
    if args.dry_run:
        print(json.dumps(picks, indent=2, ensure_ascii=False))
        return
    if not picks["rows"]:
        sys.exit("Claude returned no picks; Home still has the previous ones.")
    how = ["--add"] if mood else []
    result = ftbtv(conf, "import-picks", "/dev/stdin", "--user", user, *how, stdin=json.dumps(picks))
    for p in result["kept"]:
        print(f"{p['row']}: {p['title']} ({p['year']}, {p.get('score')}): {p['reason']}")
    for p in result["dropped"]:
        print(f"dropped: {p['title']} ({p['year']}): {p['why']}")
    with history.open("a", encoding="utf-8") as f:
        for p in result["kept"]:
            entry = {"date": dt.date.today().isoformat(), **{k: p[k] for k in ("itemId", "title", "year")}}
            f.write(json.dumps(entry, ensure_ascii=False) + "\n")


if __name__ == "__main__":
    main()
