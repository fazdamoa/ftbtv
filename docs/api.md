# ftbtv API v1

The contract between the server and its clients (the web app, the Android app and the Windows app). A change to the API
changes this file in the same commit. Base URL: your server's address, e.g. `https://media.example.com` (development:
`http://127.0.0.1:<port>`).

## Conventions
- JSON bodies and camelCase field names. Timestamps are ISO-8601 UTC strings. Durations/positions are in **ms**.
- Auth: `Authorization: Bearer <accessToken>` on everything except `/healthz`, `/v1/auth/login|register|refresh|device/start|device/poll`,
  `/s/{token}`, `/sub/{token}`, the HTML pages (`/`, `/link`, `/join`, `/get`, …), `/install*` and `/downloads/*`.
  Malformed bodies return 400 `validation`.
- Request bodies are at most 128 KB (413 `validation`) and must arrive within 30 s (408); multipart is refused (415).
  Ids and other numbers are bounded; anything outside is 400 `validation` or 404.
- Errors: `application/problem+json` `{ "type": "<slug>", "title": "...", "status": 400, "detail": "..." }`.
  Error slugs used below: `unauthorized`, `forbidden`, `not_found`, `validation`, `rate_limited`, `invalid_credentials`,
  `invite_invalid`, `token_reused`, `authorization_pending`, `slow_down`, `expired_token`, `access_denied`,
  `no_source`, `source_gone`, `subtitles_unavailable`, `lists_unavailable`, `upstream_error` (502: TorBox, TMDB or MDBList failing; `detail` says what to do and is
  meant to be shown). A 429 `rate_limited` has a `detail` for people ("Too many wrong passwords. Try again in
  15 minutes.") and, when the server knows it, `Retry-After` in seconds.
- Pagination: query `page` (1-based). Response `{ "items": [...], "page": 1, "totalPages": 7 }`.
- Image URLs are absolute (`https://image.tmdb.org/t/p/<size>/<path>`) at fixed sizes: poster `w500`, backdrop
  `w1280`, logo `w500`, still `w300`, profile `w185`. Clients may swap the size segment (`original`, `w780`, …).

## IDs
`m603` movie · `s1399` show · `s1399:1` season · `s1399:1:3` episode (TMDB ids). The same IDs are used for progress,
watchlist, play, etc. Opaque IDs: `sourceId`, `jobId`, `sessionId`, `playSessionId`.

## Types

```jsonc
// Images: any field may be null
Images { "poster": str?, "backdrop": str?, "logo": str?, "still": str? }

Progress { "positionMs": int, "durationMs": int, "watched": bool, "percent": float /*0..100*/, "updatedAt": str }

Card {                       // used in every list/row
  "id": "m603" | "s1399" | "s1399:1:3",
  "kind": "movie" | "show" | "episode",
  "title": str,              // episode: episode name; show title in `subtitle`
  "subtitle": str?,          // e.g. "S1 · E3 · Game of Thrones", or year
  "year": int?,
  "overview": str?,
  "rating": float?,          // TMDB vote average 0..10
  "images": Images,
  "progress": Progress?,     // for this user; shows: null
  "inLibrary": bool,         // has at least one version stored (episodes: this episode; shows: any episode)
  "onWatchlist": bool,
  "airDate": str?,           // episodes: "YYYY-MM-DD"
  "isNew": bool              // Next up only: the episode aired in the last 7 days (apps show a NEW badge)
}

Person { "id": "p6384"?, "name": str, "character": str?, "image": str? }   // id: TMDB person → GET /v1/people/{id}

PersonDetail {
  "id": "p6384", "name": str, "image": str? /*h632 headshot*/, "biography": str?,
  "birthday": str?, "deathday": str?, "age": int? /*now, or at death*/, "placeOfBirth": str?,
  "knownFor": str? /*"Acting" | "Directing" | …*/, "imdbId": str?,
  "credits": [Card]          // max 100, best known first; subtitle "<role> · <year>"; no talk/news/self appearances
}

SeasonSummary { "id": "s1399:1", "number": int, "name": str, "episodeCount": int, "airDate": str?,
                "poster": str?, "watchedCount": int, "rating": float? /*TMDB, 0..10*/ }

ItemDetail {
  ...Card fields,           // progress of a show: watched once every aired episode is (specials aside), else null
  "originalTitle": str?, "tagline": str?, "genres": [str], "runtimeMin": int?, "contentRating": str?,
  "releaseDate": str?,       // movie release / show first air date / episode air date
  "status": str?,            // show: "Returning Series" | "Ended" | ...
  "trailerYoutubeKey": str?,
  "cast": [Person],          // max 20
  "seasons": [SeasonSummary]?,   // show only, season 0 (specials) last
  "nextUp": Card?,           // show: the episode a Play button should start; movie: null
  "followed": bool?,         // show only
  "similar": [Card],         // max 20
  "showId": str?, "seasonNumber": int?, "episodeNumber": int?,  // episode only
  "ratings": Ratings?,       // movie/show (episodes: the show's); null when no source is configured/known
  "reviews": [Review],       // movie/show only, max 10, newest first; [] for episodes
  "pickReason": str?         // why it's in one of this account's `picks:<id>` rows or a mood; null when it isn't
}

Ratings {                    // any field null when unknown. Source: MDBList (RT/IMDb/Metacritic) + TMDB
  "tomatometer": int?,       // Rotten Tomatoes critics %, 0..100
  "tomatometerState": "fresh" | "rotten" | null,      // fresh ≥ 60
  "audienceScore": int?,     // Rotten Tomatoes audience (Popcornmeter) %, 0..100
  "audienceState": "upright" | "spilled" | null,      // upright ≥ 60
  "imdb": float?,            // 0..10
  "metacritic": int?,        // 0..100
  "tmdb": float?,            // 0..10
  "criticCount": int?,       // reviews behind tomatometer
  "audienceCount": int?      // ratings behind audienceScore, rounded down by Rotten Tomatoes: show as "5,000+"
}

Review {                     // TMDB user reviews (RT critic quotes aren't available legitimately)
  "author": str, "avatar": str?, "rating": float? /*0..10*/, "content": str /*plain text, ≤ 2000 chars*/,
  "url": str?, "createdAt": str, "source": "tmdb"
}

Episode {                   // in season listings
  "id": "s1399:1:3", "number": int, "title": str, "overview": str?, "airDate": str?, "aired": bool,
  "runtimeMin": int?, "images": Images, "progress": Progress?, "inLibrary": bool, "rating": float? /*TMDB, 0..10*/
}

DeviceProfile {             // detected on device; send on play/sources
  "model": str,                         // Build.MODEL, informational
  "formFactor": "tv" | "phone" | "tablet",
  "maxWidth": int, "maxHeight": int,    // display mode, e.g. 3840x2160
  "videoCodecs": ["h264","hevc","av1","vp9","mpeg2"],     // hardware-decodable
  "hdr": ["hdr10","hdr10plus","hlg","dv"],                // display + decoder support
  "dolbyVisionProfiles": [5, 8],         // decodable DV profiles (7/8 fall back to HDR10 if absent)
  "audioDecode": ["aac","ac3","eac3","dts","dtshd","truehd","flac","opus","mp3"],  // incl. FFmpeg ext
  "audioPassthrough": ["ac3","eac3","dts","dtshd","truehd"],
  "containers": ["mkv","mp4","webm","ts"],
  "quality": "best" | "balanced" | "dataSaver"   // user setting; default tv=best, phone=balanced,
  "maxSizeBytes": int?                          // downloads: files larger than this are unplayable (reason says so)
}

SourceInfo {
  "sourceId": str,           // opaque; pass back to /v1/play
  "label": str,              // "2160p · DV · HDR10 · TrueHD Atmos 7.1"
  "releaseName": str,
  "sizeBytes": int?,
  "resolution": "2160p"|"1080p"|"720p"|"480p"|"unknown",
  "videoCodec": str?, "hdr": [str], "audio": [str], "container": str?,
  "cached": bool,            // instantly available on TorBox
  "inLibrary": bool,         // already a stored version
  "playable": bool,          // direct-playable on the given device/purpose
  "reason": str?,            // why not playable, human readable
  "rank": int
}

Job { "jobId": str, "itemId": str, "kind": "play"|"request"|"follow",
      "status": "queued"|"searching"|"downloading"|"ready"|"failed",
      "message": str?, "progress": float? /*0..1 download*/, "createdAt": str, "updatedAt": str }

User { "id": int, "username": str, "isAdmin": bool }
Tokens { "accessToken": str, "refreshToken": str, "expiresIn": int /*s*/, "user": User }
Session { "sessionId": str, "deviceName": str, "deviceKind": "phone"|"tv"|"tablet"|"web",
          "createdAt": str, "lastSeenAt": str, "current": bool }
```

## Auth
| Method & path | Body → Response |
|---|---|
| `POST /v1/auth/register` | `{inviteCode, username, password, deviceName, deviceKind}` → `Tokens`. 400 `invite_invalid`. Password ≥ 10 chars, not a common/leaked password, not repetitive, not containing the username (400 `validation`, `detail` says why). |
| `POST /v1/auth/login` | `{username, password, deviceName, deviceKind}` → `Tokens`. 401 `invalid_credentials`. 429 `rate_limited` (5 fails / 15 min per username+IP; 30 / 15 min per IP; 20 / hour per username from any IP, which blocks even the right password until it clears). IP: the connection's address, X-Forwarded-For from a trusted proxy, or the header named by `CLIENT_IP_HEADER`. |
| `POST /v1/auth/refresh` | `{refreshToken}` → `Tokens` (rotated). Reusing an old refresh token ⇒ 401 `token_reused` **and the session is revoked**. That includes several requests at once with the same token: one wins, the others count as reuse. So refresh one at a time. |
| `POST /v1/auth/logout` | → 204 (revokes current session) |
| `POST /v1/auth/device/start` | `{deviceName}` → `{deviceCode, userCode /*"ABCD-1234"*/, verificationUrl /*…/link*/, verificationUrlComplete /*…/link?code=ABCD-1234*/, expiresIn: 600, interval: 5}` |
| `POST /v1/auth/device/poll` | `{deviceCode}` → `Tokens` once approved (deviceKind `tv`); else 400 `authorization_pending` / `slow_down` / `expired_token` / `access_denied` |
| `POST /v1/auth/device/approve` | (authed) `{userCode}` → 204. 404 if unknown/expired. |
| `GET /link` | HTML page: log in + enter code (for when no phone app). `?code=` prefills. |
| `GET/POST /join` | HTML page: create an account from an invite code in the browser (no app needed; doesn't sign in). `?code=` prefills, and a code that can't be used says so on opening (which counts towards the limit). Same rules and IP limit as register. Admin portal invite links point here. |
| `GET /v1/me` | → `User` |
| `POST /v1/me/password` | `{currentPassword, newPassword}` → 204. Signs out every other session. 400 `invalid_credentials` (current password wrong; wrong ones count towards the sign-in limits), 400 `validation` (new password, as in register), 429 `rate_limited`. |
| `GET /v1/me/sessions` · `DELETE /v1/me/sessions/{sessionId}` | → `[Session]` · 204 |
| `POST /v1/admin/invites` | (admin) `{expiresInDays: 7}` → `{code, expiresAt}` |
| `GET /v1/admin/users` | (admin) → `[User + {createdAt, lastSeenAt, disabled}]` |
| `PATCH /v1/admin/users/{id}` | (admin) `{disabled?: bool, isAdmin?: bool}` → User |

Access token: JWT HS256, 15 min, claims `sub` (user id), `sid` (session id), `adm`. Refresh: opaque 32-byte
random string, stored hashed (SHA-256), 90-day sliding expiry. A revoked or disabled session invalidates its access tokens
(checked per request via the `sid`, cached ≤ 30 s).

## Catalog
| Method & path | Response |
|---|---|
| `GET /v1/home` | `{ "hero": [Card] /*≤8, with backdrop+logo*/, "rows": [Row] }` (both empty when TMDB can't be reached and the user has no rows of their own; say so), `Row { "id": str, "title": str, "style": "poster"|"landscape", "items": [Card], "browse": str? /*path for "see all"*/ }`. Row ids, in order, empty rows omitted: `continue` (landscape, progress, episodes and movies), `nextUp` (landscape), `picks:<id>` (chosen outside ftbtv for this account or for everyone, [agent-picks.md](guides/agent-picks.md); minus what's been watched), `curator` (title from `CURATOR_ROW_TITLE`: what the account `CURATOR_USERNAME` watched, imported history + ftbtv, newest first; not shown to that account, minus what the viewer has seen; no kids titles or anime; off when `CURATOR_USERNAME` is empty), `recommended` (TMDB recommendations of this user's watched titles: ftbtv progress incl. synced Plex watch state; library as fallback), `watchlist`, `upcoming` ("Coming soon", landscape: the next episode of shows you follow, have on your watchlist or watched in the last 120 days, airing within 30 days, soonest first; not stopped shows; cards carry `airDate`), `trendingMovies`, `trendingShows`, `popularMovies`, `popularShows`, `recommendedKids` (like `recommended`, family and kids titles only), `kidsMovies` (Family genre, limited to the age ratings for children of `TMDB_REGION`, e.g. G and PG in the US; US ratings where TMDB has too few for the region), `kidsShows` (Kids genre), `topRatedMovies`, `topRatedShows`. TV lists keep original languages in `TV_LANGUAGES` (default `en`) and drop news/talk/soap/reality. Titles from this year or last with no good release (see availability) are left out of TMDB rows and Browse. TMDB rows also leave out titles the user has watched or got 5+ min into (a show once any episode is). `nextUp`: the next aired episode of shows with watched episodes (`isNew` when it aired in the last 7 days), most recent first; a show last watched over 120 days ago only if that episode aired since. Plex watch state reaches `progress` via `python -m app.cli import-plex` (optional, `extras/plex-sync`). |
| `GET /v1/mylist` | `{ "rows": [Row] }` for the My list tab, empty rows omitted: `continue` (as on Home), `watchlist` (poster, browse `/v1/watchlist`), `following` (landscape show cards; `subtitle` "Next: S3 · E4" with that episode's `airDate`, else "Ended" / "Returning series"; soonest first), `history` (poster: recently watched movies and shows, incl. Plex, newest first). |
| `GET /v1/browse/{movie\|show}?sort=popular\|trending\|topRated\|topRatedRecent\|new&genre={tmdbGenreId}&page=` | paged `Card` |
| `GET /v1/genres` | `{ "movie": [{id, name}], "show": [{id, name}] }` |
| `GET /v1/search?q=&page=` | paged `Card` (movies + shows mixed, TMDB relevance; people results excluded) |
| `GET /v1/library?kind=movie\|show&sort=added\|title\|year&page=` | paged `Card` (titles in library) |
| `GET /v1/items/{id}` | `ItemDetail` (movie, show or episode) |
| `GET /v1/items/{showId}/seasons/{n}` | `{ "season": SeasonSummary + {overview}, "episodes": [Episode] }` |
| `GET /v1/people/{personId}` | `PersonDetail` (`p<tmdbId>`, from a cast `Person.id`). 404 `not_found` for unknown ids. |
| `GET /v1/watchlist?page=` · `PUT /v1/watchlist/{id}` · `DELETE /v1/watchlist/{id}` | paged `Card` · 204 · 204 |
| `PUT /v1/follows/{showId}` · `DELETE /v1/follows/{showId}` · `GET /v1/follows` | 204 · 204 · `[Card]`. Following = new episodes are fetched automatically when they air. |

## Moods
"What do you feel like watching?": rows prepared ahead by an agent outside ftbtv, the same for every account
([agent-picks.md](guides/agent-picks.md)). Empty unless the server's owner runs one.

| Method & path | Response |
|---|---|
| `GET /v1/moods` | `{ "moods": [{ "id": str, "name": str }] }`, those with titles, in order. Show the question above the first `picks:<id>` row; nothing when empty. |
| `GET /v1/moods/{id}` | `{ "id": str, "name": str, "items": [Card] }`, minus what this account has watched, so `items` can be empty. Answers from what's stored. 404 `not_found` nothing prepared. |

## Agent
Asking an agent outside ftbtv for something, e.g. new `picks:<id>` rows ([agent-picks.md](guides/agent-picks.md)). Off
unless the server's owner runs one. The server only keeps the request; the agent comes to collect it with
`ftbtv agent-next`.

```jsonc
AgentRequest { "id": int, "action": "refresh-picks" /*more may come: ignore unknown ones*/,
               "status": "queued" | "running" | "done" | "failed", "message": str? /*why it failed, to show*/ }
```

| Method & path | Response |
|---|---|
| `GET /v1/agent` | `{ "actions": [str], "requests": [AgentRequest] }`. `actions`: what an agent is listening for on this account's behalf; offer a button only for these (also while new picks are ready without it). `requests`: the latest one per action; with an agent that serves everyone, whoever asked. While one is `queued` or `running`, ask again every few seconds; once `done`, fetch what it changed (`refresh-picks`: `GET /v1/home`). Unfinished ones become `failed` after 30 min waiting or 45 min running. |
| `POST /v1/agent/requests` | `{ "action": str }` → **202** `AgentRequest`; the unfinished one if there is one. `done` straight away when new picks were ready: fetch Home. 409 `agent_offline` nothing is listening, 429 after 5 a day per account (or for all together, with an agent that serves everyone), 400 unknown action. |

## Lists (MDBList)
Public lists from [mdblist.com](https://mdblist.com), added per account. Each is a row on `GET /v1/home`: `id`
`mdblist:<id>`, `title` its name, `style` `poster`, `browse` `/v1/lists/<id>/items`, after `upcoming`, in the account's order.
Watched titles stay in. Needs `MDBLIST_API_KEY`.

```jsonc
MdbList { "id": int, "name": str, "owner": str?, "items": int, "mediaType": "movie" | "show" | null /*both*/,
          "url": str?, "added": bool /*on this account's Home*/ }
```

| Method & path | Response |
|---|---|
| `GET /v1/lists` | `{ "available": bool, "max": 10, "lists": [MdbList] }`, in order. `available: false`: the server has no MDBList key; say so instead of offering a search. |
| `GET /v1/lists/search?q=` | `{ "items": [MdbList] }` (≤ 30), popular lists without `q`. 40 in 10 minutes per user. |
| `POST /v1/lists` | `{ "list": "<id>" or "https://mdblist.com/lists/<user>/<list>" }` → `MdbList`, also when it's there already. Takes up to some seconds (artwork of the first titles). 400 `validation` not an id or address, 404 `not_found` unknown, private or empty, 409 `validation` at the maximum. 30 an hour per user. |
| `PUT /v1/lists/order` | `{ "ids": [int] }` → 204. Lists left out follow in their old order. |
| `DELETE /v1/lists/{id}` | 204 |
| `GET /v1/lists/{id}/items?page=` | paged `Card` in the list's order (the first 500 titles), only for lists the account has. Titles TMDB doesn't know are left out, so pages may be shorter. |

Without a key, or when the day's MDBList requests are used up, these return 503 `lists_unavailable` with a `detail` to show.

## Playback
| Method & path | Body → Response |
|---|---|
| `POST /v1/play` | `{ itemId, device: DeviceProfile, purpose: "local"|"cast"|"download", sourceId?: str, excludeSourceIds?: [str] }` → **200** `Playback` · **202** `{ "status": "pending", "job": Job, "pollAfterMs": 2000 }` (still searching/adding, poll `GET /v1/jobs/{id}` then re-POST /v1/play) · **404** `no_source` (nothing cached & playable; `detail` explains; app offers "Request") · show/season ids resolve to their next-up episode. |
| `POST /v1/prepare` | `{ itemId /*movie or episode*/, device, purpose }` (as /v1/play) → **202**, no body. Gets the item ready in the background without starting a play (no play history): picks or adds its source exactly as /v1/play would (cached releases only) and mints the CDN link, so the following /v1/play and `/s/` answer at once. Apps call it for `next` during the last minutes of an episode. Repeats while one is running are ignored. |
| `POST /v1/items/{id}/sources` | `{ device, purpose }` (purpose as for /v1/play) → `{ "sources": [SourceInfo] }`, library versions + fresh search results, ranked, playable first. Used for the "Versions" sheet. May take a few seconds. |
| `POST /v1/requests` | `{ itemId }` → `Job`, at most 60 / hour per user (downloads the best uncached-but-playable release in the background) |
| `GET /v1/requests` | → `[Job]` (this user's recent jobs) |
| `GET /v1/jobs/{jobId}` | → `Job` |
| `GET\|HEAD /s/{token}` | **302** `Location: <TorBox CDN URL>`. 410 `expired_token`. 404 `source_gone` (version missing and can't be healed: app should re-call /v1/play with `excludeSourceIds`). No auth header; the token is the credential (HMAC-SHA256, contains version id, session id, expiry = now + 12 h). |
| `POST /v1/progress` | `{ itemId, playSessionId?, positionMs, durationMs /*both ≤ 48 h*/, event: "start"|"tick"|"pause"|"stop"|"end" }` → 204. App sends `tick` every 10 s while playing. At most 300 reports in 10 minutes per user (429). Watched when position ≥ 90 % of duration, or only end credits are left (Plex's credits marker for the item + 30 s when synced, else ≤ 10 min left of a movie / ≤ 3 min of an episode, once ≥ 75 % in; `server/app/playback/finish.py`) or `end`. Also feeds the admin play history: reports with a `playSessionId` update that play; without one (a downloaded file, often synced later) they continue or start an `offline` entry. |
| `PUT /v1/watched/{id}` · `DELETE /v1/watched/{id}` | mark watched/unwatched → 204. Show/season ids apply to all **aired** episodes. Unmarked episodes no longer count for `upcoming`. |
| `PUT /v1/dismissed/{id}` · `DELETE /v1/dismissed/{id}` | "Stop watching": take a movie or show (an episode id means its show) off `continue`, `nextUp` and `upcoming` until it's watched again (progress newer than the dismissal), followed or put on the watchlist / undo → 204. Also stops it seeding `recommended`. |

**Downloads** (`purpose: "download"`): the app sends its own profile with `maxWidth`/`maxHeight` capped to the chosen
download resolution and `maxSizeBytes` set (defaults 1080p / 10 GB). Ordering: highest resolution, then the biggest
file within the cap (2 GB steps), then rank. `streamUrl` is valid 72 h instead of 12 h; the client downloads it
directly (range requests; resuming re-hits `/s/`, which re-resolves the CDN link). A `sourceId` bypasses the limits.

```jsonc
Playback {
  "status": "ready",
  "playSessionId": str,
  "streamUrl": str,                 // https://…/s/<token>
  "expiresAt": str,                 // when streamUrl stops working; re-POST /v1/play after
  "mimeType": "video/x-matroska" | "video/mp4" | "video/webm" | "video/mp2t",
  "source": SourceInfo,
  "resumePositionMs": int,          // 0 if none or watched
  "durationMs": int?,               // from probe, if known
  "item": Card,                     // for the player overlay; episodes include show title in subtitle
  "showLogo": str?,
  "next": Card?,                    // next episode (aired), for auto-play/"Up next"
  "creditsMs": int?                 // length of the end credits, measured from the end of the file (Plex's credits
                                    // marker, extras/plex-sync); null when unknown. Apps start the Up next countdown there.
}
```

## Subtitles (OpenSubtitles)
Source: the OpenSubtitles API when the server has credentials (hash matching, daily quota in `downloadsRemaining`),
otherwise Stremio's keyless OpenSubtitles add-on (`STREMIO_SUBTITLES_URL`; release-name matching only, so `hashMatch`
is always false, `downloads` is 0 and `downloadsRemaining` is null). With neither, these return 503
`subtitles_unavailable`. A fetch of an id from a source that's no longer active returns 404 `not_found` (search again).

| Method & path | Body → Response |
|---|---|
| `GET /v1/subtitles/status` | → `{ "enabled": bool, "downloadsRemaining": int? }` |
| `POST /v1/subtitles/search` | `{ itemId, playSessionId?, languages: ["en"] /*ISO 639-1; default: user's preferred*/ }` → `{ "results": [SubtitleResult] }`, best first: hash match (exact file, computed server-side from the playing version when `playSessionId` is given) > same release name > download count. Excludes machine-translated. |
| `POST /v1/subtitles/fetch` | `{ subtitleId, itemId }` → `SubtitleFile`. Downloads (counts against the daily quota once; cached on the server afterwards) |
| `GET /sub/{token}` | the subtitle as UTF-8 SubRip (`application/x-subrip`). No auth header; signed token like `/s/`, valid 24 h |

```jsonc
SubtitleResult { "subtitleId": str /*opaque*/, "language": str, "label": str /*"English · hash match"*/, "release": str?,
                 "hashMatch": bool, "hearingImpaired": bool, "forced": bool, "downloads": int, "uploadedAt": str? }
SubtitleFile   { "url": str, "mimeType": "application/x-subrip", "language": str, "label": str }
```
Errors: search with a show/season id → 400 `validation`; OpenSubtitles quota or rate limit → 429 `rate_limited`;
unconvertible file → 502 `upstream_error`; `/sub/` bad token → 401, expired → 410 `expired_token`.
`languages` defaults to `["en"]`.

The app side-loads `SubtitleFile.url` as a subtitle track (Media3 `SubtitleConfiguration`) and keeps the playback position.

## App & misc
| Method & path | Response |
|---|---|
| `GET /healthz` | `{ "ok": true, "version": str }`. Apps check it when a server address is entered. |
| `POST /v1/client-log` | `{ "log": str /*≤ 20,000 characters*/ }` → 204. A client's player log for whoever runs the server to read: written to the server log under `ftbtv.client`, every line prefixed, control characters replaced, link tokens removed. 400 `validation`, 429 `rate_limited` (10 / hour per user). |
| `GET /v1/app/update?versionCode=&platform=` | `{ "latest": { "versionCode": int, "versionName": str, "url": str, "sha256": str, "notes": str?, "signature": str? } \| null }`. `signature`: the contents of the `.sig` file next to a Windows installer (Ed25519, see `docs/building-apps.md`). The server only passes it on; the app checks it with the key it was built with and refuses an update without a valid one, so a server can't push a program of its own. `platform`: `android` (default) or `windows` (own versionCode line, `url` → `/downloads/windows/{file}`); anything else is 400 `validation` |
| `GET /downloads/{file}` | static APKs (`ftbtv-<versionCode>-<versionName>.apk`) |
| `GET /downloads/windows/{file}` | Windows installer (`ftbtv-windows-*.exe`), `Content-Disposition: attachment` |
| `GET /` and `/search`, `/browse`, `/mylist`, `/settings`, `/list`, `/signin`, `/title/{id}`, `/person/{id}`, `/watch/{id}` | The web app's HTML shell (`server/app/webapp.py`; the app runs client-side against this API). Files at `/assets/{version}/{name}` (immutable), `/manifest.webmanifest`. Install pages: `/get`, `/get/{device}` (they show the server address the apps ask for on first run). |
| `GET /install`, `/install/windows` | 302 to the newest APK / Windows installer (a readable HTML page with status 404 if none); public. |
| any other address | 404 `not_found`; browsers (`Accept: text/html`, outside `/v1`) get an HTML page, or for an address with a trailing slash a redirect to the one without. |
