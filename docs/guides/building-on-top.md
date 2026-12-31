# Building on top

**What you get:** a new feature that works in every app, a page of your own in the web app, or a client of your own.

Nothing here is a setting. [api.md](../api.md) is the contract everything keeps to; read its Conventions first.

- [Add an endpoint, from server to screen](#add-an-endpoint-from-server-to-screen)
- [Add a page to the web app](#add-a-page-to-the-web-app)
- [Write a client](#write-a-client)

Before you start: a new *list* of titles doesn't need any of this. [Add a home row](home-screen.md), and every app
shows it.

## Add an endpoint, from server to screen

The example is "Surprise me": a random title from your watchlist that you haven't watched.

### 1. The contract

A line in the right table of `docs/api.md`, before any code:

```
| `GET /v1/surprise` | `Card`: a random unwatched title from the caller's watchlist. 404 `not_found` when there's none. |
```

Use existing types where you can. Field names are camelCase and times are in milliseconds.

### 2. The server

Routes live with their subject: titles in `catalog/routes.py`, playing in `playback/routes.py`. A new subject gets its
own package with a `router`, added to the list in `create_app()` in `main.py`. In `server/app/catalog/routes.py`:

```python
@router.get("/surprise", response_model=Card)
async def surprise(user: User = Depends(current_user), db: AsyncSession = Depends(get_db)):
    """A random title from the caller's watchlist that they haven't watched yet."""
    ids = set((await db.execute(select(WatchlistEntry.item_id).where(WatchlistEntry.user_id == user.id))).scalars())
    ids -= await recs.seen_titles(db, user.id)
    if not ids:
        raise ProblemError(404, "not_found", "Nothing to pick from", "Add something to your watchlist first.")
    card = await svc.card_for(db, user.id, random.choice(sorted(ids)))
    await db.commit()
    return card
```

with `import random`, and `recs` added to `from app.catalog import people, views`.

- `Depends(current_user)` is what makes it need a sign-in. Leaving it out makes the endpoint public. `admin_user` is
  for administrators.
- `response_model` turns `in_library` into `inLibrary`. New types derive from `ApiModel`; shared ones go in
  `schemas.py`.
- Errors are always `ProblemError`, with a type from the list in `api.md`. `detail` is shown to people, so write a
  sentence.
- `svc.card_for`, `svc.cards_for` and `svc.enrich_cards` fill in progress, watchlist and library. Reading a title can
  store it, so commit at the end.
- Something anyone could call too often gets `ratelimit.hit(...)`; `client_log.py` shows how.
- If you need to store something new, read [The database](../../AGENTS.md#the-database) first.

The test, in `server/tests/test_catalog.py`, where TMDB is replaced by stored answers:

```python
async def test_surprise_picks_an_unwatched_watchlist_title(client, user, tmdb):
    r = await client.get("/v1/surprise", headers=H(user))
    assert r.status_code == 404 and r.json()["type"] == "not_found"
    for item in ("m603", "s1399"):
        assert (await client.put(f"/v1/watchlist/{item}", headers=H(user))).status_code == 204
    await add_progress(user.id, "s1399:1:1", watched=True)
    r = await client.get("/v1/surprise", headers=H(user))
    assert r.status_code == 200 and r.json()["id"] == "m603" and r.json()["onWatchlist"] is True
    assert (await client.get("/v1/surprise")).status_code == 401
```

### 3. Kotlin, shared by Android and Windows

Paths are below `android/core/`. The Windows app compiles the same files.

| Step | File | Line |
|---|---|---|
| Type | `model/…/Types.kt` or `Endpoints.kt` | none here, `Card` exists. A new one is a `@Serializable data class` with a default for every field that can be missing, plus a JSON file in `model/src/test/resources/fixtures/` and a test in `DtoDecodingTest` |
| Interface | `data/…/api/FtbtvApi.kt` | `suspend fun surprise(): Card` |
| Request | `data/…/api/RetrofitFtbtvApi.kt`, in `FtbtvService` | `@GET("v1/surprise") suspend fun surprise(): Card` |
| | same file, in the class | `override suspend fun surprise() = call { service.surprise() }` |
| Demo switch | `data/…/api/SwitchableFtbtvApi.kt` | `override suspend fun surprise() = a.surprise()` |
| Demo and tests | `data/…/fake/FakeFtbtvApi.kt` | `override suspend fun surprise(): Card = op { watchlist.toList().mapNotNull { cardOf(it) }.randomOrNull() ?: notFound("surprise") }` |
| Repository | `data/…/repo/CatalogRepository.kt` | `suspend fun surprise(): Card = api.surprise()` |

For an answer without a body (204), use `Response<Unit>` and `unit { … }`, like `addToWatchlist`.

An older server doesn't know the endpoint and answers 404, so a new app should handle that calmly.

### 4. The ViewModel

One ViewModel serves all three interfaces. `PersonViewModel.kt` in `ui/…/vm/` is the smallest complete example: copy
its state (`loading`, `error`, the data), its `load()` with the error handling, and `retry()`, and call
`catalog.surprise()`. Then add:

- a factory in `ui/…/di/ViewModelFactories.kt`:
  `fun AppContainer.surpriseViewModel() = SurpriseViewModel(data.catalogRepository)`
- a destination in `ui/…/nav/Routes.kt`: `@Serializable data object Surprise : Route`

Test it like the others in `ViewModelsTest.kt`, with `FakeFtbtvApi(latencyMs = 0)`.

### 5. The screens

Each interface needs a `composable<Route.Surprise> { … }` and something that opens it. Look at how `Route.Person` is
done:

| | Navigation | Example screen | Menu |
|---|---|---|---|
| TV | `android/feature/tv/…/tv/TvApp.kt` | `detail/TvPersonScreen.kt` | `TopDest` in `shell/NavRail.kt` |
| Phone | `android/feature/mobile/…/mobile/nav/MobileRoutes.kt` | `detail/PersonScreen.kt` | the tabs in `MobileApp.kt` |
| Windows | `desktop/app/…/desktop/shell/Shell.kt` | `detail/PersonScreen.kt` | `shell/Sections.kt` |

[android/README.md](../../android/README.md#adding-a-screen) has the steps, and how to add the new screen to the
[screenshots](tv-and-app-look.md#look-at-a-change-without-a-device). On the TV something must have the focus when the
screen opens.

### 6. The web app

See below. A small feature can also start and stay there: it reaches everybody at once and needs no builds.

## Add a page to the web app

The web app is plain JavaScript modules in `server/app/static/web/`. There's nothing to install or compile. A page
takes three changes.

The page, in `pages.js`:

```js
export function surprise(ctx) {
  return load(ctx, async () => {
    const r = await API.apiRaw("/v1/surprise", { allow: [404] });
    if (!ctx.alive()) return;
    ctx.main.replaceChildren(h("div.page", h("h1", "Surprise me"),
      r.ok ? grid([r.data]) : h("p.muted", r.data.detail),
      h("button.btn", { type: "button", onclick: () => surprise(ctx) }, "Pick another")));
  });
}
```

Its address, in `ROUTES` in `app.js`:

```js
  ["/surprise", P.surprise],
```

And the same address in `APP_PATHS` in `server/app/webapp.py`, so that reloading the page works. Add it to
`test_shell_on_app_routes` in `server/tests/test_webapp.py` too. For a tab in the menu, add a line to `TABS` in
`app.js`; more than five don't fit on a phone.

- Build everything with `h("tag.class", {attributes}, children)` from `ui.js`. It puts text in as text. Never use
  `innerHTML` with something from the API: a title could then run code.
- `api()`, `post()`, `put()` and `del()` from `api.js` add the sign-in and renew it. `cached()` is for lists. Don't
  call `fetch` yourself for `/v1/…`.
- Check `ctx.alive()` after every `await`, and undo timers and listeners with `ctx.onLeave()`.
- The page's security policy allows no inline scripts and no scripts from other sites. A library has to be a file in
  this folder (see `mediabunny.js`), with its licence.
- A new `.js` or `.css` file in the folder is served by itself, under an address that changes with its content.

## Write a client

For another TV system, a command-line tool, or home automation. The example below is complete: it signs in as a TV
does, plays one title and reports progress. It uses only Python's standard library. Save it as `client.py` and run
`python3 client.py https://media.example.com m10331`.

**It plays for real:** the server may add that film to the TorBox account.

```python
"""The smallest useful ftbtv client: sign in like a TV, play one title, report progress."""
import json, sys, time, urllib.error, urllib.request

SERVER, ITEM = sys.argv[1].rstrip("/"), sys.argv[2]  # https://media.example.com m10331
tokens = {}


def call(method, path, body=None, retry=True):
    """→ (status, JSON or None). Refreshes the access token once when it has expired."""
    req = urllib.request.Request(SERVER + path, method=method, headers={"Content-Type": "application/json"})
    if tokens:
        req.add_header("Authorization", "Bearer " + tokens["accessToken"])
    try:
        with urllib.request.urlopen(req, json.dumps(body).encode() if body is not None else None) as r:
            status, raw = r.status, r.read()
    except urllib.error.HTTPError as e:
        status, raw = e.code, e.read()
    if status == 401 and tokens and retry:
        held = tokens["refreshToken"]
        tokens.clear()  # the refresh call goes out without a bearer token
        status, fresh = call("POST", "/v1/auth/refresh", {"refreshToken": held}, retry=False)
        if status != 200:
            sys.exit("Signed out. Sign in again.")
        tokens.update(fresh)  # store both at once: the old refresh token must never be used again
        return call(method, path, body, retry=False)
    return status, json.loads(raw) if raw else None


# 1. Sign in with a code, as a TV does
_, start = call("POST", "/v1/auth/device/start", {"deviceName": "My client"})
print(f"Open {start['verificationUrlComplete']} and approve {start['userCode']}", flush=True)
while not tokens:
    time.sleep(start["interval"])
    status, answer = call("POST", "/v1/auth/device/poll", {"deviceCode": start["deviceCode"]})
    if status == 200:
        tokens.update(answer)
    elif answer["type"] not in ("authorization_pending", "slow_down"):
        sys.exit(answer["title"])

# 2. Say honestly what this device can play; the server picks a file to match
device = {
    "model": "My client", "formFactor": "tv", "maxWidth": 1920, "maxHeight": 1080,
    "videoCodecs": ["h264", "hevc"], "hdr": [], "dolbyVisionProfiles": [],
    "audioDecode": ["aac", "ac3", "eac3", "mp3", "opus", "flac"], "audioPassthrough": [],
    "containers": ["mkv", "mp4"], "quality": "balanced",
}

# 3. Play. 202 = still being searched or added: follow the job, then ask again
while True:
    status, pb = call("POST", "/v1/play", {"itemId": ITEM, "device": device, "purpose": "local"})
    if status != 202:
        break
    job = pb["job"]
    while job["status"] not in ("ready", "failed"):
        time.sleep(pb["pollAfterMs"] / 1000)
        _, job = call("GET", f"/v1/jobs/{job['jobId']}")
    if job["status"] == "failed":
        sys.exit(job["message"])
if status != 200:
    sys.exit(pb.get("detail") or pb["title"])
print(pb["item"]["title"], "·", pb["source"]["label"], "· resume at", pb["resumePositionMs"], "ms", flush=True)

# 4. Give pb["streamUrl"] to a player that follows redirects. Never print or store the address it leads to.
# 5. Report progress: start, a tick every 10 s, pause, stop, end
report = {"itemId": pb["item"]["id"], "playSessionId": pb["playSessionId"], "durationMs": pb["durationMs"] or 0}
for event, position in (("start", 0), ("tick", 60_000), ("stop", 70_000)):
    call("POST", "/v1/progress", {**report, "positionMs": position, "event": event})
```

What a real client also has to get right:

**Signing in.** With a keyboard, use `POST /v1/auth/login`. Without one, use the code as above and show
`verificationUrlComplete` as a QR code. Poll at the given `interval`, not faster. A code works for ten minutes; then
start again.

**Tokens.** The access token lasts 15 minutes. The refresh token works **once**: the answer has a new one, and using
the old one again ends the session. So refresh one at a time, let other requests wait for it, and save both tokens
before you go on. If refreshing fails because the network is down, keep the old token and try later. Sign out only on
a 4xx answer other than 429. Store tokens where other programs can't read them.

**Device profile.** Everything depends on it. Claim something the device can't play, and it gets files that fail;
leave something out, and it gets worse ones or none. Ask the system instead of keeping a list per model.
`audioPassthrough` is what the connected receiver takes. The fields are in [api.md](../api.md#types), and [Choosing
versions](choosing-versions.md) explains what the server does with them.

**Playing.** `streamUrl` answers with a redirect (302) to TorBox. Always give the player that address and never the
one it leads to: that one expires, and it contains the owner's TorBox key, so don't log, show or store it. The player
opens `streamUrl` again when it seeks or reconnects.

| Answer from `streamUrl` | Do this |
|---|---|
| 404 `source_gone` | ask `/v1/play` again with this `sourceId` in `excludeSourceIds` |
| 410 `expired_token` | ask `/v1/play` again and continue at the same position |
| 502 `upstream_error` | wait a moment and try again |
| 401 | the session has ended: sign in |

A 404 `no_source` from `/v1/play` means nothing suitable is ready. Offer `POST /v1/requests`, which downloads it.

**Progress.** Send `start`, then `tick` every 10 seconds, `pause`, `stop` when leaving, and `end` at the end, with the
`playSessionId`. That drives Continue watching, Next up and "watched", on every device. Start at `resumePositionMs`.

**Next episode.** `next` in the answer is the following episode. Call `POST /v1/prepare` for it about five minutes
before the end, and it starts at once.

**Errors** are `application/problem+json`; show `detail`. Ignore fields and row ids you don't know, because more will
come.

**Address.** Let people type it, check `GET /healthz`, assume `https://`, and refuse plain `http://` except for
addresses on the local network, [like the other apps](../install.md#with-and-without-https).

A client in a browser on another address won't work, because the server doesn't allow requests from other sites (no
CORS headers). Add a page to the web app instead.

## Check it

```bash
cd server && uv run ruff check . && uv run pytest
cd ../android && ./gradlew testDebugUnitTest
cd ../desktop && ./gradlew test
```

One Gradle build at a time. To try a client without a TorBox account behind it, run the [development
server](../customising.md#changing-code) with a TMDB key, a made-up `TORBOX_API_KEY` and `TORRENTIO_URL=` (empty).
Signing in, browsing and finding titles all work, and `/v1/play` answers `no_source`.

## Keep it when you update

Work on [your own fork](../customising.md#keeping-your-changes-when-you-update), and put new code in new files where
you can. An endpoint touches many files by a line or two, so conflicts are common but easy. If others could use it,
offer it to the original project: [CONTRIBUTING.md](../../CONTRIBUTING.md). Choose a path the original is unlikely to
use later, such as `/v1/x/surprise`.

## Prompt for a coding agent

> Read AGENTS.md, docs/api.md and docs/guides/building-on-top.md. Add this feature: WHAT IT DOES, WHERE PEOPLE SEE IT.
> Start with the change to docs/api.md and show it to me before writing code. Then do the server with tests, the
> shared Kotlin code with the fake and a fixture, and the web page; do the TV, phone and Windows screens only if I ask
> for them. Older apps and servers must keep working. Run the server tests, and the Android and desktop tests if you
> changed android/core. Tell me what you couldn't test.
