#!/usr/bin/env python3
"""Asks Claude Code what to watch next and puts the answer on someone's ftbtv Home.

    agent_picks.py [--moods | --listen] [--dry-run] [--no-web] [--model M]

1. `ftbtv export-viewing` says what they've watched.
2. `claude -p` (Claude Code, with your own login) picks titles in three rows: for you, family, and one for the time of
   year when there's something to celebrate.
3. `ftbtv import-picks` checks them (they exist and aren't watched) and shows them on Home.

With --moods it fills "What do you feel like watching?" instead: a row for each mood, for everyone on the server.

With --listen it does 1 to 3 for the "New picks" button in the apps: ftbtv keeps one set ready, so a press shows it at
once, and asks for another. It waits for up to an hour and then ends,
so cron starts it again with the current version. Only one runs at a time.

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
SPARES = 4  # extra titles per row, for the ones that get dropped
MOOD_ROW, MOOD_SPARES = 12, 3
MOOD_REPEAT_DAYS = 4
MODEL = "sonnet"  # quick, and good enough for this
CLAUDE_TIMEOUT = 1200
LISTEN_FOR = 3600  # seconds


def schema(rows: list[str]) -> dict:
    """What Claude has to answer with."""
    pick = {
        "row": {"enum": rows},
        "kind": {"enum": ["movie", "show"]},
        "title": {"type": "string"},
        "year": {"type": "integer"},
        "reason": {"type": "string"},
    }
    picks = {"type": "array", "items": {"type": "object", "properties": pick, "required": list(pick)}}
    return {
        "type": "object",
        "properties": {"seasonalTitle": {"type": "string"}, "picks": picks},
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

MOODS = """\
The app asks "What do you feel like watching?" Each row is one answer, and somebody who taps it wants to start now:
{moods}

- A title belongs in a row only if it is that first and foremost, not if it merely touches on it.
- Within a row, choose what this household is most likely to enjoy: by what they liked of that kind, and by the tone,
  pace and themes of the rest they watch. Where they've watched little of it, take its most accessible, best-loved ones.
- Family night is for children and parents together. The rest is for adults.
- Vary each row: different decades, styles and countries, and more films than series.
- Put a title in two rows only if it's among the best for both."""

OPEN_REASON = "naming the titles they watched that it connects to"
# Everyone on the server reads it, and what somebody watched is nobody else's business
SHARED_REASON = "saying what makes it worth watching. Never mention or hint at what anybody has watched"


def build_prompt(
    viewing: dict,
    suggested: list[str],
    notes: str,
    min_rating: int | None,
    country: str,
    *,
    moods: dict[str, str] | None = None,
    everyone: bool = False,
) -> str:
    def block(lines: list[str]) -> str:
        return "\n".join(lines) or "(none)"

    wanted = {m: MOOD_ROW + MOOD_SPARES for m in moods} if moods else {r: n + SPARES for r, n in ROWS.items()}
    about = MOODS.format(moods="\n".join(f"- {i}: {name}" for i, name in moods.items())) if moods else WEEKLY
    quality = (
        "- Only titles that are well liked by critics and viewers alike. Use your own judgement; nothing checks it."
    )
    if min_rating:
        quality = f"- Every Rotten Tomatoes score (critics, audience) must be {min_rating}%+; others get dropped."
    return f"""You are choosing films and TV series for one household's streaming app. Today is \
{dt.date.today():%A %d %B %Y}.{f" They live in {country}." if country else ""}

Return about this many titles per row, best first. Some will be dropped by a check afterwards, so don't return fewer:
{block([f"- {row}: {n}" for row, n in wanted.items()])}

{about}

Rules:
- Fit to their taste comes first: choose what this household will enjoy most. Newness and ratings only decide between
  titles that fit equally well.
- Never choose anything under WATCHED, ON THE WATCHLIST or ALREADY SUGGESTED.
- Real, released titles only, with the exact title and original release year as on themoviedb.org.
- At most three titles in a row may be from the last twelve months. If you can search the web, use it to find ones that
  fit, not to chase what's popular. Take the rest from the full range of their taste. Nothing older than 1990 unless it
  stands out.
{quality}
- Each line under WATCHED is one title, newest first. Treat them alike. STOPPED WATCHING means they gave up on it.
- Mix well-known and less obvious titles, films and series. No sequels to things they haven't watched.
- reason: one short sentence for the viewer, {SHARED_REASON if everyone or moods else OPEN_REASON}. Don't spoil
  anything.

WATCHED:
{block([line(t) for t in viewing["watched"]])}

ON THE WATCHLIST:
{block([line(t) for t in viewing["watchlist"]])}

ALREADY SUGGESTED:
{block(suggested)}

THEIR NOTES (what they saw elsewhere, likes and dislikes):
{notes or "(none)"}
"""


def ask_claude(prompt: str, rows: list[str], web: bool, model: str, state: Path) -> dict:
    # Without the API key it uses the Claude Code login, so a stray key can't start billing by the token
    env = {k: v for k, v in os.environ.items() if k != "ANTHROPIC_API_KEY"}
    cmd = ["claude", "-p", "--output-format", "json", "--no-session-persistence", "--model", model, "--effort", "low"]
    cmd += ["--json-schema", json.dumps(schema(rows))]
    cmd += ["--tools", "WebSearch", "--allowedTools", "WebSearch"] if web else ["--tools", ""]
    res = subprocess.run(cmd, input=prompt, capture_output=True, text=True, timeout=CLAUDE_TIMEOUT, env=env, cwd=state)
    if res.returncode:
        sys.exit(f"claude failed ({res.returncode}): {res.stderr.strip() or res.stdout[:500]}")
    out = json.loads(res.stdout)
    return out.get("structured_output") or json.loads(out["result"])


def picks_file(answer: dict, min_rating: int | None, moods: dict[str, str] | None = None) -> dict:
    titles = moods or {
        "for-you": "Picked for you",
        "family": "Picked for the family",
        "seasonal": (answer.get("seasonalTitle") or "").strip()[:60] or "For the season",
    }
    rows = []
    for row, title in titles.items():
        items = [
            {"kind": p["kind"], "title": p["title"][:300], "year": p["year"], "reason": p["reason"][:400]}
            for p in answer["picks"]
            if p["row"] == row
        ]
        if items:
            rows.append({"id": row, "title": title, "limit": MOOD_ROW if moods else ROWS[row], "items": items[:40]})
    return {"minRating": min_rating, "rows": rows}


def is_on(value: str | None) -> bool:
    return (value or "").strip().lower() in ("1", "true", "yes", "on")


def listen(conf: dict[str, str], args: argparse.Namespace, user: str, state: Path) -> None:
    everyone = ["--everyone"] if is_on(conf.get("EVERYONE")) else []
    args.web = False  # somebody is waiting, and searching takes minutes
    with (state / f"listen-{user}.lock").open("w") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return  # the one cron started earlier is still at it
        end = time.monotonic() + LISTEN_FOR
        while time.monotonic() < end:
            asked = ftbtv(
                conf, "agent-next", "refresh-picks", "prepare-picks", "--user", user, *everyone, "--wait", "300"
            )
            if not asked:
                continue
            done = ["agent-done", str(asked["id"]), "--user", user]
            try:
                refresh(conf, args, user, state, later=asked["action"] == "prepare-picks")
            except (Exception, SystemExit) as e:  # the details are for the log, not for the app
                print(f"failed: {type(e).__name__}: {str(e)[:2000]}", flush=True)
                done += ["--error", "Claude couldn't choose anything this time. Try again later."]
            sys.stdout.flush()  # so the log is complete while waiting for the next one
            ftbtv(conf, *done)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = ap.add_mutually_exclusive_group()
    mode.add_argument("--moods", action="store_true", help='fill "What do you feel like watching?"')
    mode.add_argument("--listen", action="store_true", help='wait for "New picks" to be pressed in an app')
    ap.add_argument("--dry-run", action="store_true", help="print Claude's picks, change nothing")
    ap.add_argument("--no-web", dest="web", action="store_false", help="don't let Claude search the web")
    ap.add_argument("--model", help=f"a Claude model, e.g. opus (default: {MODEL})")
    args = ap.parse_args()
    conf = settings()
    user = conf.get("FTBTV_USER") or sys.exit("agent-picks: set FTBTV_USER to an ftbtv username")
    base = conf.get("XDG_STATE_HOME") or Path.home() / ".local/state"
    state = Path(conf.get("STATE_DIR") or Path(base) / "ftbtv-agent-picks")
    state.mkdir(parents=True, exist_ok=True, mode=0o700)
    if args.listen:
        listen(conf, args, user, state)
    else:
        refresh(conf, args, user, state)


def refresh(conf: dict[str, str], args: argparse.Namespace, user: str, state: Path, later: bool = False) -> None:
    """Asks Claude once and puts the answer on Home, or keeps it ready for `later`."""
    min_rating = int(conf.get("MIN_RATING") or 0) or None
    everyone = is_on(conf.get("EVERYONE"))
    print(f"--- {dt.datetime.now():%F %T} {user}{' moods' if args.moods else ' next' if later else ''}", flush=True)

    viewing = ftbtv(conf, "export-viewing", "--user", user)
    if not viewing["watched"]:
        sys.exit("Nothing watched yet, so there's nothing to go by.")
    moods = viewing["moods"] if args.moods else None
    history = state / f"suggested-{'moods-' if moods else ''}{user}.jsonl"
    remember = dt.timedelta(days=MOOD_REPEAT_DAYS) if moods else dt.timedelta(weeks=REPEAT_WEEKS)
    since = (dt.date.today() - remember).isoformat()
    past = [json.loads(x) for x in history.read_text(encoding="utf-8").splitlines()] if history.exists() else []
    suggested = list(dict.fromkeys(f"{p['title']} ({p['year']})" for p in past if p["date"] > since))
    notes = state / f"notes-{user}.txt"
    prompt = build_prompt(
        viewing,
        suggested,
        notes.read_text(encoding="utf-8").strip() if notes.exists() else "",
        min_rating,
        conf.get("COUNTRY") or "",
        moods=moods,
        everyone=everyone,
    )
    model = args.model or conf.get("MODEL") or MODEL
    web = args.web and not moods
    picks = picks_file(ask_claude(prompt, list(moods or ROWS), web, model, state), min_rating, moods)
    if args.dry_run:
        print(json.dumps(picks, indent=2, ensure_ascii=False))
        return
    if not picks["rows"]:
        sys.exit("Claude returned no picks; Home still has the previous ones.")
    how = ["--moods"] if moods else ["--everyone"] if everyone else []
    if later:
        how.append("--next")
    result = ftbtv(conf, "import-picks", "/dev/stdin", "--user", user, *how, stdin=json.dumps(picks))
    for p in result["kept"]:
        score = f", {p['score']}" if p.get("score") else ""
        print(f"{p['row']}: {p['title']} ({p['year']}{score}): {p['reason']}")
    for p in result["dropped"]:
        print(f"dropped: {p['title']} ({p['year']}): {p['why']}")
    with history.open("a", encoding="utf-8") as f:
        for p in result["kept"]:
            entry = {"date": dt.date.today().isoformat(), **{k: p[k] for k in ("itemId", "title", "year")}}
            f.write(json.dumps(entry, ensure_ascii=False) + "\n")
    print(f"done {dt.datetime.now():%T}", flush=True)


if __name__ == "__main__":
    main()
