# Extras

**What you get:** Plex history, more ratings, better subtitles, and "Up next" at the right moment.

All of these are optional and off until you set them up. Details of the settings are in
[configuration.md](../configuration.md#optional-services).

## Plex history

If you also watch in Plex, a script copies what you've watched there to ftbtv every 15 minutes, along with the places
where Plex found the end credits. Setup, several people and Plex on another machine:
[extras/plex-sync/README.md](../../extras/plex-sync/README.md).

Watched titles then disappear from the discovery rows, Next up carries on where Plex stopped, and recommendations
follow both.

For another player (Jellyfin, Trakt, …) you can use the same way in. Write one JSON object per line:

```json
{"itemId": "s1399:1:3", "watched": true, "positionMs": 0, "durationMs": 3300000, "plays": 1, "at": 1767225600}
{"itemId": "m10331", "creditsMs": 90000}
```

`itemId` uses TMDB numbers ([IDs](../api.md#ids)) and `at` is in Unix seconds. The second kind of line gives the
length of the end credits. Import it with

```bash
docker compose exec -T api ftbtv import-plex /dev/stdin --user alex < watched.jsonl
```

Repeating it is harmless, and newer progress in ftbtv wins. The rules are at the top of
`server/app/playback/external.py`.

## Picks by Claude

A script asks Claude once a week what you'd like next, and puts the answer on your Home:
[extras/agent-picks/README.md](../../extras/agent-picks/README.md). For another agent, see
[agent-picks.md](agent-picks.md).

## Ratings

`MDBLIST_API_KEY` adds Rotten Tomatoes, IMDb and Metacritic. They're fetched when somebody opens a title and kept for
a week, or a day for new films (`FRESH` and `FRESH_RECENT` in `server/app/catalog/ratings.py`). Without a key, TMDB's
score is shown.

Another source belongs in a client of its own in `server/app/clients/` and in `map_mdblist()`'s place in `ratings.py`.
If it fills the existing fields of [`Ratings`](../api.md#types), the apps need no change.

The same key lets people put [MDBList lists on their Home](home-screen.md#add-a-list-from-mdblist). A free key allows 1,000
requests a day; ftbtv stops at 900 and lists leave 300 of those for ratings (`server/app/clients/mdblist.py`).

## Subtitles

Without an account, subtitles come from a public Stremio add-on and are matched by name. With the three
`OPENSUBTITLES_…` settings they're matched to the exact file, so the timing is right, within your account's daily
limit.

Language, size, colour and "find subtitles automatically" are set in each app. The server's part is in
`server/app/subtitles/service.py`. Files are kept in `/data/subtitles` in the container.

## Up next and the end credits

The card for the next episode appears when the credits start, if Plex told us when that is, and otherwise shortly
before the end. Autoplay is a setting in each app. The timing is code:

| What | Where | Default |
|---|---|---|
| Countdown before the next episode starts | `AUTOPLAY_SECONDS` in `PlayerViewModel.kt` | 10 s |
| Card without a countdown, when the credits aren't known | `UP_NEXT_LEAD_MS`, same file | 30 s before the end |
| Getting the next episode ready | `PREPARE_LEAD_MS`, same file | 5 min before the end |
| The same three in the browser | `checkUpNext()` and `showUpNext()` in `server/app/static/web/watch.js` | 25 s, 10 s, 300 s |
| When something counts as watched | the constants in `server/app/playback/finish.py` | 90 %, or only credits left |

`PlayerViewModel.kt` is in `android/core/ui/src/main/java/app/ftbtv/core/ui/vm/` and is used by Android and Windows,
so changing it means [building the apps](../building-apps.md). `finish.py` and `watch.js` are on the server.

## Notifications

There are none. Nothing tells you by email or push that a request is ready or that a new episode came in; the app
shows it when you open it.

If you want to add them, everything passes through two places in `server/app/acquisition/`: `_set_job()` in
`service.py`, called with `status="ready"` or `"failed"` when a request finishes, and `follows_once()` in `tasks.py`,
which adds new episodes. Send from there to a service such as ntfy or a webhook of your own, with these rules: do it
in the background with `spawn()`, so a slow service never holds up playback; ignore errors after logging them; read
the address from a setting that's empty by default; and send titles only, never links or keys.

## Check it

- Ratings and subtitles: open a well-known film, then start it and choose Subtitles. `docker compose logs api` shows errors.
- Plex: run `./plex-sync.sh` by hand. It prints how many titles it added, and My list → Recently watched shows them.
- Code: `cd server && uv run pytest tests/test_external.py tests/test_ratings.py tests/test_subtitles.py`. For the Up
  next timing, `UpNextTest` in `android/core/ui`; it runs with `./gradlew :core:ui:testDebugUnitTest`.

## Keep it when you update

Settings and `plex-sync.conf` are left alone. For code, use [your own
fork](../customising.md#keeping-your-changes-when-you-update).

## Prompt for a coding agent

> Read AGENTS.md and docs/guides/extras.md. Add notifications to the server: send a message to an ntfy topic when a
> request is ready or has failed, and when a new episode of a followed show has been added. Use a setting NTFY_URL
> that's empty by default, put the code in its own file, send in the background, and never let an error or a slow
> answer affect playback. Send the title only. Add the setting in the places AGENTS.md names, and tests with a
> made-up server.
