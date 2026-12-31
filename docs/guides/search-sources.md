# Search sources

**What you get:** more places to search, fewer of them, or one of your own.

## What's a setting

The server asks two sources and puts the results together:

- **Comet**, which runs next to it and asks many sites itself. Add sources here first: it can use Prowlarr, Jackett
  and others without any code. [Settings → Search](../configuration.md#search-comet) shows how, in
  `docker-compose.override.yml`.
- **Torrentio**, a public service, asked directly. `TORRENTIO_URL=` (empty) in `.env` turns it off; [decision
  8](../decisions.md) says why it's there. Comet asks it too, which `SCRAPE_TORRENTIO: "false"` in
  the same file stops.

Run `docker compose up -d` afterwards. How long the server waits for each is under [Rarely
needed](../configuration.md#rarely-needed).

If Prowlarr or Jackett runs on the same machine, `localhost` doesn't work in Comet's settings, because inside the
container that's the container itself. Use the machine's address on your network.

What the sources return is then filtered, ranked and compared with what TorBox has ready. If you find too much or the
wrong things, look at [Choosing versions](choosing-versions.md) instead.

## Write your own

For a source Comet doesn't know. A provider gets a title and returns raw results. Parsing, ranking, checking TorBox
and picking the file happen after that, the same for all.

The interface is `Provider` in `server/app/acquisition/providers/__init__.py`: a `name`, and an async
`search(item, title_meta)` that returns a list of `RawResult`. `torrentio.py` next to it is the best example: it
speaks the protocol of Stremio add-ons. For another add-on that answers in the same way,
`TorrentioProvider(base="https://…")` may be all you need.

A complete provider, for a made-up service. Save it as `providers/myindex.py`:

```python
"""My index: GET <myindex_url>/search?imdb=tt0063350[&s=1&e=4] → [{"hash", "name", "bytes", "seeders"}]."""

import logging

import httpx

from app.acquisition.providers import RawResult, TitleMeta
from app.config import get_settings
from app.ids import ItemId

log = logging.getLogger("ftbtv.acquisition.myindex")


class MyIndexProvider:
    name = "myindex"

    def __init__(self, base: str | None = None, transport=None):
        base = (base or get_settings().myindex_url).rstrip("/")
        self._http = httpx.AsyncClient(base_url=base, timeout=15, transport=transport)

    async def search(self, item: ItemId, title_meta: TitleMeta) -> list[RawResult]:
        if not title_meta.imdb_id:
            return []
        params = {"imdb": title_meta.imdb_id}
        if item.kind == "episode":
            params |= {"s": item.season, "e": item.episode}
        try:
            r = await self._http.get("/search", params=params)
            r.raise_for_status()
            rows = r.json()
        except (httpx.HTTPError, ValueError) as e:  # a source that's down means no results, never a failed play
            log.warning("myindex failed for %s: %s", item, type(e).__name__)  # not the URL: it may hold a key
            return []
        return [
            RawResult(x["hash"].lower(), x["name"], x.get("bytes"), seeders=x.get("seeders"), provider=self.name)
            for x in rows
            if len(x.get("hash") or "") == 40 and x.get("name")
        ]


_provider: MyIndexProvider | None = None


def get_myindex() -> MyIndexProvider:
    global _provider
    if _provider is None:
        _provider = MyIndexProvider()
    return _provider
```

Then:

1. Add `myindex_url: str = ""` to `Settings` in `server/app/config.py`.
2. Add the provider in `get_providers()`, only when that setting is filled in, like Torrentio.
3. Describe it in `docs/configuration.md`. The server gets everything in `.env`, so that's all.

Keep in mind:

- Every play waits for all providers, up to their timeouts. Stay under 15 seconds.
- Limit how often you ask a public service. `_wait()` in `torrentio.py` does one request per second.
- `raw_title` must be the full release name, because everything is read from it. Results whose name doesn't match the
  title are dropped, except from Comet, which checks that itself. The infohash must be 40 hexadecimal characters.
- `size` is the size of the film or episode. For a season pack, leave it out unless you know the size of that
  episode's file.
- Don't add releases to TorBox from a provider, and never put a key in a log line.

## Check it

Give the provider a made-up answer, so the test needs no network:

```python
import httpx

from app.acquisition.providers import TitleMeta
from app.acquisition.providers.myindex import MyIndexProvider
from app.acquisition.search import build_candidates
from app.ids import parse_item_id


async def test_results_reach_the_ranking():
    rows = [{"hash": "A" * 40, "name": "Night.of.the.Living.Dead.1968.1080p.BluRay.x264-GRP", "bytes": 8 * 10**9}]
    provider = MyIndexProvider("https://index.test", httpx.MockTransport(lambda r: httpx.Response(200, json=rows)))
    meta = TitleMeta(kind="movie", tmdb_id=10331, imdb_id="tt0063350", title="Night of the Living Dead", year=1968)
    raws = await provider.search(parse_item_id("m10331"), meta)
    assert [c.raw.infohash for c in build_candidates(raws, meta)] == ["a" * 40]
```

On your server, `docker compose logs comet` shows what each of Comet's sources
found, and the server's log has a line `search …: 120 raw → 45 candidates` for each search.

## Keep it when you update

`docker-compose.override.yml` and `.env` are yours. A provider of your own is one new file and a few lines elsewhere, so it
rarely conflicts; see [your own fork](../customising.md#keeping-your-changes-when-you-update). After an update, look
at [Comet's settings](https://github.com/g0ldyy/comet/blob/v2.59.0/.env-sample) if a source stopped working: names can
change between versions.

## Prompt for a coding agent

> Read AGENTS.md and docs/guides/search-sources.md. Add a search source for SERVICE, whose API is described at LINK.
> First check whether Comet already supports it, and if so give me the lines for docker-compose.override.yml instead of
> code. Otherwise write a provider like torrentio.py with its own setting, a rate limit and a timeout, and tests with
> made-up answers for a film, an episode, a season pack and an error. If it needs a key, read it from a setting and
> keep it out of logs and errors. Don't add anything to TorBox.
