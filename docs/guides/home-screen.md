# The home screen

**What you get:** the rows you want, in the order you want.

The server decides what's on the home screen. Every app and the web app draw what it sends, also rows they've never
heard of. So these changes need no new apps.

## What's a setting

| You want | Setting in `.env` |
|---|---|
| A row with what one person has watched, for everybody else | `CURATOR_USERNAME`, `CURATOR_ROW_TITLE` |
| Shows in other languages | `TV_LANGUAGES=en,ko,es`; empty (`TV_LANGUAGES=`) for all |
| Titles and descriptions in your language | `TMDB_LANGUAGE` |
| Release lists, and the age limit of the kids' rows, for your country | `TMDB_REGION` |

People can also tidy up themselves: "Stop watching" takes a title off Continue watching, Next up and Coming soon
(hold OK on a TV, or the Edit card at the end of the row; long-press on a phone; right-click or the ⋮ button on a computer).

## How it's put together

`build_home()` in `server/app/catalog/views.py` makes the rows in this order. A row without titles is left out.

| Row id | Title | Comes from |
|---|---|---|
| `continue`, `nextUp` | Continue watching, Next up | your progress (`_continue_ids`, `_next_up_ids`) |
| `picks:<id>` | from the import | titles chosen by [an agent or script of yours](agent-picks.md) (`app/picks`) |
| `curator` | your `CURATOR_ROW_TITLE` | `curator_picks()` in `catalog/recs.py` |
| `recommended` | Recommended for you | `recommended()` in `catalog/recs.py` |
| `watchlist` | Watchlist | your watchlist |
| `upcoming` | Coming soon | next episodes of shows you follow or watch (`_upcoming_ids`) |
| `mdblist:<id>` | the list's name | lists people added themselves (`app/lists`) |
| the rest | Trending, Popular, Kids, Top rated | the list `TMDB_ROWS`; "Recommended for the kids" goes before `kidsMovies` |

The big banner on top (`_hero`) shows up to four titles from your first two rows, then trending ones.

Some titles are left out on purpose:

- what you've watched, or have seen five minutes of, in all `TMDB_ROWS` rows (`seen_titles` in `recs.py`)
- films and shows from this year or last without a decent release yet (`acquisition/availability.py`)
- news, reality, soaps and talk shows (`TV_NOISE_GENRES`)
- anime films in the rows for grown-ups; see below

## Add a list from MDBList

No code needed. With `MDBLIST_API_KEY` set, everybody can add up to 10 public lists from
[mdblist.com](https://mdblist.com) to their own Home: **Settings → Lists** in every app. Search by name, or paste the
list's address. Watched titles stay in these rows, marked as watched, because somebody chose the list.

A list's contents are fetched twice a day at most and shared by everybody who added it. The limits are at the top of
`server/app/lists/service.py`.

## Add a row from TMDB

One line in `TMDB_ROWS`: id, title, `movie` or `show`, sort order, TMDB genre number or `None`, and the link behind
"See all".

```python
    ("crimeMovies", "Crime movies", "movie", "popular", 80, "/v1/browse/movie?genre=80"),
```

The sort order is one of `BROWSE_SORTS`. With a genre, `trending` means the same as `popular`. Genre numbers come from
`GET /v1/genres`, or [TMDB's list](https://developer.themoviedb.org/reference/genre-movie-list); films and shows have
different ones. The id must be new, and stay the same from then on.

## Remove or move a row

Delete or move its line in `TMDB_ROWS`, or its `Row(...)` in `build_home()` for the personal ones. Two things to know:

- "Recommended for the kids" is added when the loop reaches `kidsMovies`. Without that line it disappears too.
- The banner takes its trending titles from `trendingMovies` and `trendingShows`. Without them, new accounts have no
  banner.

## Add a row of your own

For titles that don't come from a TMDB list, collect ids and turn them into cards. This adds "Recently added", with
the newest titles in the library:

```python
async def _recently_added_ids(db: AsyncSession, limit: int = ROW_LIMIT) -> list[str]:
    q = select(Title.kind, Title.tmdb_id).where(Title.library_added_at.is_not(None))
    rows = await db.execute(q.order_by(Title.library_added_at.desc()).limit(limit))
    return [f"{'m' if kind == 'movie' else 's'}{tmdb}" for kind, tmdb in rows.all()]
```

In `build_home()`, get the ids next to the others and add them to the `cards_map` call:

```python
        added_ids = await _recently_added_ids(db)
        cards = await svc.cards_map(db, user.id, cont_ids + next_ids + wl_ids + soon_ids + added_ids)
```

and put the row in the list where you want it. `browse` can be any path that answers with pages of cards, or left out:

```python
        Row(id="recentlyAdded", title="Recently added", style="poster", items=pick(added_ids), browse="/v1/library"),
```

`style` is `poster` or `landscape`. The library is shared, so this row looks the same for everybody. For something
personal, add `user_id == user.id` to a query on `Progress`, `WatchlistEntry` or `Follow`. Every query here runs each
time somebody opens the home screen, so keep it quick.

The ids `continue` and `nextUp` have special behaviour in the apps (a tap plays at once, a long press offers "Mark as
watched"). The rest are ordinary rows.

## Other limits

All in `views.py` unless noted: titles per row `ROW_LIMIT` (20), banner size `HERO_MAX` and `HERO_PERSONAL_MAX`, how
long a dropped show stays in Next up `NEXT_UP_ACTIVE` (120 days), how far Coming soon looks ahead `UPCOMING_DAYS`
(30), the NEW badge `NEW_EPISODE_DAYS` (7), allowed age ratings per country `KIDS_CERTIFICATIONS`. In `recs.py`: how
many recommendations one title may cause, `PER_SEED_MAX`.

To show watched titles again, replace the line `unseen = [...]` in `build_home()` with `unseen = fetched[rid]`.

Your own list (`GET /v1/mylist`) is built by `build_my_list()` in the same file.

## Anime

Japanese, Chinese and Korean animation would otherwise fill the lists for people who don't watch it. Search always
finds it, and anime films are also under the genre Animation and in the kids' film row.

- **Shows** depend on the language only: `TV_LANGUAGES=en,ja` lets in anime and all other Japanese series.
- **Films** are filtered in code, in three places: `movie_keep()` in `views.py` (Trending, Popular, Top rated), the
  check with `ANIME_LANGUAGES` in `score()` in `recs.py` (Recommended), and the one in `curator_ids()` in `recs.py`
  (the curator's row, films and shows). To allow them, make `movie_keep` return `True` and delete the other two
  checks.

## Check it

```bash
cd server && uv run pytest tests/test_catalog.py tests/test_recs.py
```

These tests spell out the standard rows, so some fail when you change them, and you update them:

- a row added, removed or moved: `TMDB_ROW_IDS` at the home tests, `test_home_personal_rows` and
  `test_home_tolerates_tmdb_failure` in `tests/test_catalog.py`
- anime allowed: `test_anime_kept_out_of_grown_up_movie_lists`, and in `tests/test_recs.py`
  `test_curator_row_is_what_the_curator_watched_for_everyone`

Then look at it in a browser with the [development server](../customising.md#changing-code); a TMDB key is enough. Add
the new row id to the list in [api.md](../api.md).

Put it on your server with [`docker compose up -d --build`](../customising.md#running-your-own-server-code). Recommendations are kept for up to an hour, but
the restart clears that.

## Keep it when you update

Work on [your own fork](../customising.md#keeping-your-changes-when-you-update). Put the function for a new row in a
file of its own, such as `server/app/catalog/my_rows.py`. Then only a few lines in `views.py` can ever conflict.

## Prompt for a coding agent

> Read AGENTS.md and docs/guides/home-screen.md. Change the home screen like this: ROWS TO ADD, REMOVE OR MOVE. Do it
> on the server only; the apps draw any row the server sends. Put new queries in their own file, update the tests that
> spell out the rows, add a test for each new row, and update the row list in docs/api.md. Run ruff and the whole
> server test suite. Then tell me how to put it on my server, and don't do that yourself.
