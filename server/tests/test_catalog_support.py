"""Shared helpers for the catalog tests: TMDB fixtures, a respx router and synthetic shows."""

import json
from datetime import UTC, datetime, timedelta
from pathlib import Path

import httpx

FIX = Path(__file__).parent / "fixtures" / "tmdb"
BASE = "https://api.themoviedb.org/3"


def load(name: str) -> dict:
    return json.loads((FIX / f"{name}.json").read_text())


def day(offset: int) -> str:
    return (datetime.now(UTC).date() + timedelta(days=offset)).isoformat()


def install_real(mock) -> dict:
    """Routes for every captured fixture. Returns the routes by name."""
    r = {
        "movie": mock.get("/movie/603").mock(return_value=httpx.Response(200, json=load("movie_603"))),
        "show": mock.get("/tv/1399").mock(return_value=httpx.Response(200, json=load("tv_1399"))),
        "trendingMovies": mock.get("/trending/movie/day").respond(json=load("trending_movie_week")),
        "trendingShows": mock.get("/trending/tv/day").respond(json=load("trending_tv_week")),
        "popularMovies": mock.get("/movie/popular").respond(json=load("movie_popular")),
        "popularShows": mock.get("/tv/popular").respond(json=load("tv_popular")),
        "topRatedMovies": mock.get("/movie/top_rated").respond(json=load("movie_top_rated")),
        "topRatedShows": mock.get("/tv/top_rated").respond(json=load("tv_top_rated")),
        "genresMovie": mock.get("/genre/movie/list").respond(json=load("genre_movie_list")),
        "genresTv": mock.get("/genre/tv/list").respond(json=load("genre_tv_list")),
        "search": mock.get("/search/multi").respond(json=load("search_multi_dune")),
        "discoverMovie": mock.get("/discover/movie").respond(json=load("discover_movie_878")),
        "discoverTv": mock.get("/discover/tv").respond(json=load("tv_popular")),
    }
    for n in (0, 1, 2):
        r[f"season{n}"] = mock.get(f"/tv/1399/season/{n}").respond(json=load(f"tv_1399_season_{n}"))
    # any other season of GoT: empty-ish, aired long ago
    for n in range(3, 9):
        r[f"season{n}"] = mock.get(f"/tv/1399/season/{n}").respond(
            json={"season_number": n, "name": f"Season {n}", "episodes": [ep(1399, n, 1, "2015-01-01")]}
        )
    # logos for hero candidates
    mock.get(url__regex=rf"{BASE}/(movie|tv)/\d+/images.*").respond(
        json={"logos": [{"file_path": "/logo.png", "iso_639_1": "en", "vote_average": 5, "vote_count": 1}]}
    )
    return r


def ep(show: int, season: int, number: int, air: str | None, name: str | None = None) -> dict:
    return {
        "id": show * 1000 + season * 100 + number,
        "season_number": season,
        "episode_number": number,
        "air_date": air,
        "name": name or f"Ep {season}x{number}",
        "overview": "",
        "still_path": f"/still{season}{number}.jpg",
        "runtime": 45,
        "show_id": show,
    }


def fake_show(mock, tmdb: int, seasons: dict[int, list[str | None]], *, status="Returning Series", name="Fake Show"):
    """Mock a show whose season N has episodes airing on the given dates. Returns the show route."""
    body = {
        "id": tmdb,
        "name": name,
        "original_name": name,
        "first_air_date": (seasons.get(1) or [None])[0],
        "status": status,
        "in_production": status == "Returning Series",
        "genres": [{"id": 18, "name": "Drama"}],
        "original_language": "en",
        "vote_average": 7.5,
        "poster_path": "/p.jpg",
        "backdrop_path": "/b.jpg",
        "episode_run_time": [45],
        "images": {"logos": [{"file_path": "/fakelogo.png", "iso_639_1": "en", "vote_average": 1}]},
        "external_ids": {"imdb_id": f"tt{tmdb}", "tvdb_id": tmdb + 1},
        "credits": {"cast": []},
        "videos": {"results": []},
        "content_ratings": {"results": [{"iso_3166_1": "US", "rating": "TV-14"}]},
        "recommendations": {"results": []},
        "last_episode_to_air": None,
        "next_episode_to_air": None,
        "seasons": [
            {"season_number": n, "name": f"Season {n}", "episode_count": len(d), "air_date": d[0] if d else None}
            for n, d in seasons.items()
        ],
    }
    aired_eps = [(n, i + 1) for n, d in seasons.items() if n > 0 for i, a in enumerate(d) if a and a <= day(0)]
    if aired_eps:
        s, e = max(aired_eps)
        body["last_episode_to_air"] = {"season_number": s, "episode_number": e, "air_date": seasons[s][e - 1]}
    upcoming = [(n, i + 1) for n, d in seasons.items() if n > 0 for i, a in enumerate(d) if a and a > day(0)]
    if upcoming:
        s, e = min(upcoming)
        body["next_episode_to_air"] = {"season_number": s, "episode_number": e, "air_date": seasons[s][e - 1]}
    route = mock.get(f"/tv/{tmdb}").respond(json=body)
    for n, dates in seasons.items():
        mock.get(f"/tv/{tmdb}/season/{n}").respond(
            json={
                "season_number": n,
                "name": f"Season {n}",
                "air_date": dates[0] if dates else None,
                "episodes": [ep(tmdb, n, i + 1, a) for i, a in enumerate(dates)],
            }
        )
    return route


def H(user) -> dict:
    return {"X-Dev-User": str(user.id)}
