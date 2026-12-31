"""Reviews: TMDB review mapping (avatar quirk, plain text, truncation), newest-first paging, cache, episodes."""

import httpx
import pytest
import respx

from app.catalog import reviews
from app.db import sessionmaker
from app.models import Title
from tests.test_catalog_support import BASE, H, install_real, load

TMDB = "https://api.themoviedb.org/3"


@pytest.fixture(autouse=True)
def _reset():
    import app.clients.mdblist as mdb_mod

    mdb_mod._client = None


def rv(i: int, created: str, **kw) -> dict:
    return {
        "id": f"r{i}",
        "author": kw.get("author", f"user{i}"),
        "author_details": {
            "name": "",
            "username": f"user{i}",
            "avatar_path": kw.get("avatar"),
            "rating": kw.get("rating"),
        },
        "content": kw.get("content", f"Review {i}"),
        "created_at": created,
        "updated_at": created,
        "url": f"https://www.themoviedb.org/review/r{i}",
    }


def test_avatar_quirk():
    assert reviews.avatar_url("/abc.jpg") == "https://image.tmdb.org/t/p/w185/abc.jpg"
    assert reviews.avatar_url("/https://secure.gravatar.com/avatar/x.jpg") == "https://secure.gravatar.com/avatar/x.jpg"
    assert reviews.avatar_url(None) is None and reviews.avatar_url("") is None


def test_plain_text():
    src = (
        "## Verdict\r\n\r\n**Great** film, _really_. See [my blog](https://x.example).<br/>"
        "<em>Loved</em> it &amp; more\n\n> quoted line\n\n---\n![img](https://x/y.png)`code`"
    )
    out = reviews.plain_text(src)
    assert out == "Verdict\n\nGreat film, really. See my blog.\nLoved it & more\n\nquoted line\n\ncode"


def test_truncation():
    long = ("word " * 1000).strip()
    m = reviews.map_review(rv(1, "2020-01-01T00:00:00.000Z", content=long))
    assert len(m.content) <= 2000 and m.content.endswith("…")
    assert m.created_at == "2020-01-01T00:00:00Z"
    short = reviews.map_review(rv(2, "2020-01-01T00:00:00Z", content="x" * 2000))
    assert short.content == "x" * 2000


def test_mapping_fields():
    m = reviews.map_review(rv(3, "2021-05-05T10:00:00Z", rating=8, avatar="/https://gravatar.com/a.png"))
    d = m.model_dump()
    assert d == {
        "author": "user3",
        "avatar": "https://gravatar.com/a.png",
        "rating": 8.0,
        "content": "Review 3",
        "url": "https://www.themoviedb.org/review/r3",
        "createdAt": "2021-05-05T10:00:00Z",
        "source": "tmdb",
    }
    assert reviews.map_review(rv(4, "2021-01-01T00:00:00Z", content="  <p></p> ")) is None


async def test_newest_first_across_pages():
    pages = {
        1: [rv(i, f"2010-01-{i + 1:02d}T00:00:00Z") for i in range(20)],
        2: [rv(20 + i, f"2015-01-{i + 1:02d}T00:00:00Z") for i in range(20)],
        3: [rv(40 + i, f"2020-01-{i + 1:02d}T00:00:00Z") for i in range(4)],
    }
    with respx.mock() as m:
        route = m.get(f"{TMDB}/movie/603/reviews").mock(
            side_effect=lambda req: httpx.Response(
                200,
                json={
                    "page": int(req.url.params["page"]),
                    "total_pages": 3,
                    "results": pages[int(req.url.params["page"])],
                },
            )
        )
        async with sessionmaker()() as db:
            t = Title(kind="movie", tmdb_id=603, title="The Matrix")
            out = await reviews.reviews_for(db, t)
            await db.commit()
            assert sorted(int(c.request.url.params["page"]) for c in route.calls) == [1, 2, 3]
            assert route.calls[0].request.url.params["language"] == "en-US"
            assert len(out) == 10
            assert [r.created_at[:10] for r in out[:4]] == ["2020-01-04", "2020-01-03", "2020-01-02", "2020-01-01"]
            assert out[4].created_at.startswith("2015-01-20")
            # cached for 12 h in tmdb_cache: no more calls
            again = await reviews.reviews_for(db, t)
            assert [r.author for r in again] == [r.author for r in out] and route.call_count == 3


async def test_tmdb_failure_gives_empty():
    with respx.mock() as m:
        m.get(f"{TMDB}/movie/603/reviews").respond(500)
        async with sessionmaker()() as db:
            assert await reviews.reviews_for(db, Title(kind="movie", tmdb_id=603, title="x")) == []


async def test_detail_endpoint(client, user):
    with respx.mock(base_url=BASE, assert_all_called=False) as m:
        install_real(m)
        mr = m.get("/movie/603/reviews").respond(
            json={
                "page": 1,
                "total_pages": 1,
                "results": [rv(1, "2013-03-15T04:12:36Z"), rv(2, "2019-03-09T21:08:28Z")],
            }
        )
        tr = m.get("/tv/1399/reviews").respond(
            json={"page": 1, "total_pages": 1, "results": [rv(9, "2019-05-20T00:00:00Z")]}
        )
        movie = (await client.get("/v1/items/m603", headers=H(user))).json()
        show = (await client.get("/v1/items/s1399", headers=H(user))).json()
        ep = (await client.get("/v1/items/s1399:1:1", headers=H(user))).json()
        movie2 = (await client.get("/v1/items/m603", headers=H(user))).json()
    assert [r["author"] for r in movie["reviews"]] == ["user2", "user1"]
    assert movie2["reviews"] == movie["reviews"] and mr.call_count == 1
    assert [r["author"] for r in show["reviews"]] == ["user9"] and tr.call_count == 1
    assert ep["reviews"] == []
    assert load("movie_603")["id"] == 603
