# Picks by an agent

**What you get:** rows on someone's Home, chosen by an AI agent or a script of yours.

ftbtv's own "Recommended for you" follows TMDB. This is for anything smarter: the agent runs outside ftbtv, on your
schedule, and only hands over a list. Every app shows the rows without an update. It's off unless you set it up.

**Want Claude to do it?** Follow [extras/agent-picks](../../extras/agent-picks/README.md), no programming needed. This
page is for connecting something else.

## How it works

1. Read what somebody has watched:

   ```bash
   docker compose exec -T api ftbtv export-viewing --user alex > viewing.json
   ```

   ```jsonc
   { "watched": [{ "itemId": "s1396", "kind": "show", "title": "Breaking Bad", "year": 2008, "contentRating": "TV-MA",
                   "genres": ["Drama"], "lastWatched": "2026-12-30", "stopped": false }],  // newest first
     "watchlist": [ /* the same without lastWatched and stopped */ ],
     "picks": [ /* what's on Home now */ ] }
   ```

2. Let the agent choose, and hand in the result:

   ```bash
   docker compose exec -T api ftbtv import-picks /dev/stdin --user alex < picks.json
   ```

   ```jsonc
   { "minRating": 65,                    // optional, in %
     "rows": [                           // at most 5, shown in this order
       { "id": "for-you",                // a-z, 0-9 and -
         "title": "Picked for you",
         "limit": 12,                    // at most 20; further items are spares
         "items": [                      // at most 40
           { "kind": "movie", "title": "Arrival", "year": 2016, "reason": "Quiet science fiction, like Contact." },
           { "itemId": "s1396", "reason": "…" } ] } ] }
   ```

   It prints `{"kept": [...], "dropped": [...]}`, with the reason for each title that was dropped.

A title is found by its TMDB id ([IDs](../api.md#ids)), or by name and year. Agents often get ids wrong, so name and
year is the safer choice.

## What ftbtv does with it

- Dropped: titles TMDB doesn't have, watched ones, ones on the watchlist, and duplicates.
- With `minRating`, every Rotten Tomatoes score must reach it. Without one IMDb decides, then TMDB. That needs
  `MDBLIST_API_KEY`; without the key only TMDB's score is used.
- Every import replaces all picks of that account. If none of the titles can be used, the old ones stay. `{"rows": []}`
  clears them.
- A title disappears from the row once it's watched. Films and shows from this year or last without a decent release are
  hidden until there is one.
- Picks older than 30 days are no longer shown.

The code is in `server/app/picks/`.

## The same rows for everyone

`import-picks --everyone` shows the rows to every account, except those that have picks of their own. `--user` is then
the account whose history they're checked against. What an account has watched itself is left out of what it sees. Everyone
can read the reasons, so don't let them say what somebody has watched.

## What do you feel like watching?

With moods prepared, Home asks this above the picks, and choosing Horror or Comedy shows its titles at once. (In the web app,
and in the other apps from version 1.4.0.) They are always for everyone. Hand them in regularly, e.g. every night:

```bash
docker compose exec -T api ftbtv import-picks /dev/stdin --moods --user alex < moods.json
```

The file is the same, with one row for each mood, whose `id` is the mood: `{"rows": [{"id": "horror", "items": [...]}]}`.
`ftbtv export-viewing` lists them under `moods`. A mood that's missing, or has no usable title, keeps what it had. The list is
`MOODS` in `server/app/picks/service.py`.

## A button for new picks

With an agent listening, Home has a **New picks** button next to the first row of picks, or on a TV left of the moods. (In
the web app, and in the other apps from version 1.4.0.) ftbtv never contacts the agent. The agent asks for work, so it needs no open port:

```bash
docker compose exec -T api ftbtv agent-next refresh-picks --user alex --wait 300
```

This waits up to 300 seconds. When the button is pressed it prints `{"id": 12, "action": "refresh-picks"}` within two
seconds; otherwise it prints `null`, and you run it again. Then make the picks as above, and say that it's finished:

```bash
docker compose exec -T api ftbtv agent-done 12 --user alex
docker compose exec -T api ftbtv agent-done 12 --user alex --error "A sentence for the person who asked."
```

- To make the button instant, listen for both: `agent-next refresh-picks prepare-picks`. ftbtv then asks for `prepare-picks`
  whenever no set is ready. Make one as usual and hand it in with `import-picks --next`: it waits, for at most 7 days, until
  somebody presses the button.
- `agent-next … --everyone` gives every account the button. Use it together with `import-picks --everyone`.
- The button shows while an agent is listening or working, and goes away 3 minutes after it was last heard from.
- It works 5 times a day for each account, or for all of them together with `--everyone`.
- For another kind of request, add its name to `Action` in `server/app/agent/service.py` and to
  [api.md](../api.md#agent), a button that asks for it, and a branch in your script. Requests carry a fixed name and no
  text, so nothing typed in an app ends up in an agent's prompt.

## Check it

`cd server && uv run pytest tests/test_picks.py tests/test_agent.py`, then open Home. A new import shows at once.

## Prompt for a coding agent

> Read AGENTS.md and docs/guides/agent-picks.md. Write a script outside the server that picks titles for the account
> NAME: read `ftbtv export-viewing`, choose with WHICH AGENT OR RULES, and hand the result to `ftbtv import-picks`.
> Show me the picks before you import them.
