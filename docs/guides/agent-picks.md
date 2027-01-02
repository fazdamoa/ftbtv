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

## Check it

`cd server && uv run pytest tests/test_picks.py`, then open Home. A new import shows at once.

## Prompt for a coding agent

> Read AGENTS.md and docs/guides/agent-picks.md. Write a script outside the server that picks titles for the account
> NAME: read `ftbtv export-viewing`, choose with WHICH AGENT OR RULES, and hand the result to `ftbtv import-picks`.
> Show me the picks before you import them.
