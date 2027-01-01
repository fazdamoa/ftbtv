"""MDBList lists: parsing, adding, Home rows, pages, failures, and what never leaves the server."""

from datetime import timedelta

import httpx
import pytest
import respx
from sqlalchemy import select, update

from app import ratelimit
from app.catalog import service as svc
from app.clients import mdblist
from app.db import sessionmaker
from app.deps import ProblemError
from app.lists import service
from app.lists.models import ListContents, UserList
from app.models import Progress, Title, User, utcnow
from tests.test_catalog_support import H

TMDB = "https://api.themoviedb.org/3"
MDB = "https://api.mdblist.com"
KEY = "test-mdblist-key"


def raw_list(list_id=14, name="Best of", slug="best-of", **kw) -> dict:
    return {
        "id": list_id,
        "user_name": "sam",
        "name": name,
        "slug": slug,
        "items": 3,
        "mediatype": "",
        "private": False,
        **kw,
    }


def raw_item(tmdb, kind="movie", **kw) -> dict:
    return {"id": tmdb, "mediatype": kind, "ids": {"tmdb": tmdb}, "adult": 0, **kw}


ITEMS = [raw_item(603), raw_item(1399, "show"), raw_item(155)]


@pytest.fixture(autouse=True)
def _reset(set_env):
    mdblist._client = None
    service.reset_state()
    svc.clear_memo()
    set_env(MDBLIST_API_KEY=KEY)
    yield
    mdblist._client = None
    service.reset_state()
    svc.clear_memo()


def _tmdb(request: httpx.Request) -> httpx.Response:
    _, _, kind, raw = request.url.path.split("/")[:4]
    title = (
        {"title": f"T{raw}", "release_date": "1999-01-01"}
        if kind == "movie"
        else {"name": f"T{raw}", "first_air_date": "2011-01-01"}
    )
    return httpx.Response(200, json={"id": int(raw), "poster_path": f"/{raw}.jpg", "seasons": [], **title})


@pytest.fixture
def mock():
    with respx.mock(assert_all_called=False) as m:
        m.info = m.get(f"{MDB}/lists/sam/best-of").respond(json=[raw_list()])
        m.by_id = m.get(f"{MDB}/lists/14").respond(json=[raw_list()])
        m.items = m.get(f"{MDB}/lists/14/items").respond(json=ITEMS)
        m.top = m.get(f"{MDB}/lists/top").respond(json=[raw_list(), raw_list(15, "Other", "other")])
        m.find = m.get(f"{MDB}/lists/search").respond(json=[raw_list()])
        m.titles = m.get(url__regex=rf"{TMDB}/(movie|tv)/\d+(\?.*)?$").mock(side_effect=_tmdb)
        m.get(url__startswith=TMDB).respond(json={"results": [], "total_pages": 1})
        yield m


async def add(client, user, what="https://mdblist.com/lists/sam/best-of"):
    return await client.post("/v1/lists", json={"list": what}, headers=H(user))


async def home_row(client, user) -> dict | None:
    rows = (await client.get("/v1/home", headers=H(user))).json()["rows"]
    return next((r for r in rows if r["id"] == "mdblist:14"), None)


async def age(hours: float) -> None:
    async with sessionmaker()() as db:
        await db.execute(update(ListContents).values(fetched_at=utcnow() - timedelta(hours=hours)))
        await db.commit()


# ── parsing ──────────────────────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("text", "ref"),
    [
        ("2194", "2194"),
        (" https://mdblist.com/lists/sam/best-of ", "sam/best-of"),
        ("mdblist.com/lists/sam/best-of/", "sam/best-of"),
        ("http://www.MDBList.com/lists/sam/best-of?sort=rank#x", "sam/best-of"),
    ],
)
def test_addresses(text, ref):
    assert service.parse_ref(text) == ref


@pytest.mark.parametrize(
    "text",
    [
        "", "0", "-5", "12345678901", "sam/best-of", "https://example.com/lists/sam/best-of",
        "https://mdblist.com.example.com/lists/sam/best-of", "https://sam@example.com/mdblist.com/lists/a/b",
        "https://mdblist.com/lists/../user", "https://mdblist.com/lists/sam/..", "https://mdblist.com/lists/sam/a%2Fb",
        "https://mdblist.com/lists/sam/a/b", "ftp://mdblist.com/lists/sam/best-of", "https://mdblist.com/lists/sam/a\nb",
    ],
)  # fmt: skip
def test_anything_else_is_refused(text):
    with pytest.raises(ProblemError) as e:
        service.parse_ref(text)
    assert e.value.status == 400


def test_items_keep_their_order_and_drop_what_cant_be_shown():
    raw = [
        raw_item(603), raw_item(603, "show"), raw_item(603), raw_item(5, adult=1), raw_item(6, "season"), raw_item("7"),
        {"mediatype": "movie", "ids": None}, {"mediatype": "movie", "ids": {"imdb": "tt1"}}, raw_item(2),
    ]  # fmt: skip
    assert service.item_ids(raw) == ["m603", "s603", "m2"]
    assert len(service.item_ids([raw_item(n) for n in range(1, 900)])) == service.MAX_ITEMS


def test_private_and_broken_lists_are_never_shown():
    assert service.to_info(raw_list(private=True)) is None
    assert service.to_info({"name": "x"}) is None
    odd = service.to_info(raw_list(name="  Two\n lines ", slug="a/../b"))
    assert odd.name == "Two lines" and odd.url is None


# ── adding, ordering, removing ───────────────────────────────────────────────
async def test_add_shows_on_home_with_artwork_in_list_order(client, user, mock):
    r = await add(client, user)
    assert r.status_code == 200
    assert r.json() == {
        "id": 14, "name": "Best of", "owner": "sam", "items": 3, "mediaType": None, "added": True,
        "url": "https://mdblist.com/lists/sam/best-of",
    }  # fmt: skip
    row = await home_row(client, user)
    assert [c["id"] for c in row["items"]] == ["m603", "s1399", "m155"]
    assert row["title"] == "Best of" and row["style"] == "poster" and row["browse"] == "/v1/lists/14/items"
    assert all(c["images"]["poster"] for c in row["items"])
    mine = (await client.get("/v1/lists", headers=H(user))).json()
    assert mine["available"] and mine["max"] == 10 and [x["id"] for x in mine["lists"]] == [14]
    # again, by address or by id: no second row and no second request
    assert (await add(client, user)).json()["id"] == (await add(client, user, "14")).json()["id"] == 14
    assert mock.info.call_count == 1 and mock.items.call_count == 1 and not mock.by_id.called


async def test_lists_belong_to_an_account_and_contents_are_shared(client, user, mock):
    async with sessionmaker()() as db:
        other = User(username="bob", password_hash="x")
        db.add(other)
        await db.commit()
    await add(client, user)
    assert await home_row(client, other) is None
    assert (await client.get("/v1/lists/14/items", headers=H(other))).status_code == 404
    await add(client, other)
    assert mock.items.call_count == 1
    assert (await client.delete("/v1/lists/14", headers=H(user))).status_code == 204
    assert await home_row(client, user) is None and await home_row(client, other) is not None
    await client.delete("/v1/lists/14", headers=H(other))
    async with sessionmaker()() as db:
        assert (await db.execute(select(ListContents))).first() is None


async def test_watched_titles_stay_and_are_marked(client, user, mock):
    async with sessionmaker()() as db:
        db.add(Progress(user_id=user.id, item_id="m603", watched=True, position_ms=0, duration_ms=1))
        await db.commit()
    await add(client, user)
    items = (await home_row(client, user))["items"]
    assert items[0]["id"] == "m603" and items[0]["progress"]["watched"]


async def test_order_and_limit(client, user, mock):
    async with sessionmaker()() as db:
        db.add_all(UserList(user_id=user.id, list_id=n, name=f"L{n}", position=n) for n in range(1, 11))
        await db.commit()
    assert (await add(client, user)).status_code == 409
    assert (await client.put("/v1/lists/order", json={"ids": [3, 999, 1, 3]}, headers=H(user))).status_code == 204
    got = [x["id"] for x in (await client.get("/v1/lists", headers=H(user))).json()["lists"]]
    assert got == [3, 1, 2, 4, 5, 6, 7, 8, 9, 10]


async def test_what_cant_be_added(client, user, mock):
    mock.get(f"{MDB}/lists/20").respond(404, json={"error": "Not found"})
    mock.get(f"{MDB}/lists/21").respond(json=[raw_list(21, private=True)])
    mock.get(f"{MDB}/lists/22").respond(json=[raw_list(22)])
    mock.get(f"{MDB}/lists/22/items").respond(json=[])
    assert [(await add(client, user, x)).status_code for x in ("20", "21", "22", "nonsense")] == [404, 404, 404, 400]
    assert (await client.get("/v1/lists", headers=H(user))).json()["lists"] == []


# ── search ───────────────────────────────────────────────────────────────────
async def test_search_and_popular_are_cached_and_mark_yours(client, user, mock):
    await add(client, user)
    top = (await client.get("/v1/lists/search", headers=H(user))).json()["items"]
    assert [(x["id"], x["added"]) for x in top] == [(14, True), (15, False)]
    for q in ("Best  OF", "best of"):
        assert (await client.get("/v1/lists/search", params={"q": q}, headers=H(user))).json()["items"][0]["id"] == 14
    assert mock.find.call_count == 1 and mock.top.call_count == 1
    await client.delete("/v1/lists/14", headers=H(user))
    assert not (await client.get("/v1/lists/search", headers=H(user))).json()["items"][0]["added"]


async def test_rate_limits(client, user, mock):
    for _ in range(40):
        ratelimit.record("list-search", str(user.id))
    assert (await client.get("/v1/lists/search", headers=H(user))).status_code == 429
    for _ in range(30):
        ratelimit.record("list-add", str(user.id))
    assert (await add(client, user)).status_code == 429


# ── when something is missing or broken ──────────────────────────────────────
async def test_without_a_key(client, user, set_env):
    set_env(MDBLIST_API_KEY="")
    assert (await client.get("/v1/lists", headers=H(user))).json() == {"available": False, "max": 10, "lists": []}
    for r in (await add(client, user), await client.get("/v1/lists/search", headers=H(user))):
        assert (
            r.status_code == 503 and "lists_unavailable" in r.json()["type"] and "MDBLIST_API_KEY" in r.json()["detail"]
        )


async def test_home_never_asks_mdblist_itself(client, user, mock):
    """An old copy is shown at once and refreshed behind the scenes; a failure keeps it and isn't retried right away."""
    await add(client, user)
    await age(13)
    mock.items.respond(500)
    for _ in range(2):
        assert len((await home_row(client, user))["items"]) == 3
        await service.drain()
    assert mock.items.call_count == 2  # adding, then one failed refresh
    service.reset_state()
    mock.items.respond(json=[raw_item(155)])
    await home_row(client, user)
    await service.drain()
    assert [c["id"] for c in (await home_row(client, user))["items"]] == ["m155"]


async def test_a_list_that_disappears_keeps_its_titles(client, user, mock):
    await add(client, user)
    await age(13)
    mock.items.respond(404, json={"error": "List Not found"})
    await home_row(client, user)
    await service.drain()
    assert len((await home_row(client, user))["items"]) == 3
    assert (await client.get("/v1/lists/14/items", headers=H(user))).json()["items"]


async def test_titles_tmdb_doesnt_have_are_left_out(client, user, mock):
    def some(request):
        return httpx.Response(404, json={}) if "/155" in request.url.path else _tmdb(request)

    mock.titles.mock(side_effect=some)
    await add(client, user)
    n = mock.titles.call_count
    assert [c["id"] for c in (await home_row(client, user))["items"]] == ["m603", "s1399"]
    await service.drain()
    assert mock.titles.call_count == n  # not asked again on every visit


async def test_pages(client, user, mock):
    mock.items.respond(json=[raw_item(n) for n in range(1, 91)])
    await add(client, user)
    got = []
    for p in (1, 2, 3):
        body = (await client.get(f"/v1/lists/14/items?page={p}", headers=H(user))).json()
        assert body["totalPages"] == 3 and body["page"] == p
        got += [c["id"] for c in body["items"]]
    assert got == [f"m{n}" for n in range(1, 91)]
    assert (await client.get("/v1/lists/14/items?page=99", headers=H(user))).status_code == 400
    async with sessionmaker()() as db:
        assert len((await db.execute(select(Title))).scalars().all()) == 90


async def test_ratings_keep_part_of_the_daily_budget(client, user, mock):
    mdblist.get_mdblist()._roll()
    mdblist.get_mdblist().calls_today = mdblist.DAILY_CAP - mdblist.LISTS_RESERVE
    r = await add(client, user)
    assert r.status_code == 503 and "tomorrow" in r.json()["detail"] and not mock.info.called


async def test_the_key_stays_here(client, user, mock, caplog):
    mock.info.mock(side_effect=httpx.ConnectError(f"boom ?apikey={KEY}"))
    r = await add(client, user)
    assert r.status_code == 502 and KEY not in r.text and KEY not in caplog.text
    assert all(c.request.url.host in ("api.mdblist.com", "api.themoviedb.org") for c in mock.calls)
