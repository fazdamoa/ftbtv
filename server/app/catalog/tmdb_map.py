"""Pure functions mapping TMDB JSON to our fields and API types. No I/O."""

from datetime import UTC, datetime
from typing import Any

from app.clients.tmdb import image_url
from app.config import get_settings
from app.ids import movie_id, show_id
from app.schemas import Card, Images

ONGOING_STATUSES = {"Returning Series", "In Production", "Planned", "Pilot"}
ANIMATION_GENRE = 16


def today() -> str:
    return datetime.now(UTC).date().isoformat()


def aired(air_date: str | None) -> bool:
    return bool(air_date) and air_date <= today()


def year_of(date: str | None) -> int | None:
    if date and len(date) >= 4 and date[:4].isdigit():
        return int(date[:4])
    return None


def image_languages(language: str) -> str:
    """TMDB's include_image_language for a setting like "de-DE": that language, English and textless images."""
    lang = language.split("-")[0].lower()
    return ",".join(dict.fromkeys([lang, "en", "null"]))


def pick_logo(images: dict | None, language: str = "en") -> str | None:
    """Best-voted logo in this language, else in English, else one without a language."""
    logos = (images or {}).get("logos") or []

    def best(lang):
        cands = [lg for lg in logos if lg.get("iso_639_1") == lang and lg.get("file_path")]
        cands.sort(key=lambda lg: (lg.get("vote_average") or 0, lg.get("vote_count") or 0), reverse=True)
        return cands[0]["file_path"] if cands else None

    return best(language.split("-")[0].lower()) or best("en") or best(None)


def pick_trailer(videos: dict | None) -> str | None:
    """Official YouTube trailer; falls back to any YouTube trailer."""
    vids = [v for v in (videos or {}).get("results") or [] if v.get("site") == "YouTube" and v.get("key")]
    trailers = [v for v in vids if v.get("type") == "Trailer"]
    official = [v for v in trailers if v.get("official")]
    for group in (official, trailers):
        if group:
            # TMDB lists newest first; prefer the earliest published official trailer (the "main" one).
            return sorted(group, key=lambda v: v.get("published_at") or "")[0]["key"]
    return None


def movie_certification(body: dict, region: str) -> str | None:
    by_region = {r.get("iso_3166_1"): r for r in (body.get("release_dates") or {}).get("results") or []}
    for reg in (region, "US"):
        entries = [d for d in (by_region.get(reg) or {}).get("release_dates") or [] if d.get("certification")]
        if entries:
            # Prefer theatrical (3), then limited (2), then anything.
            entries.sort(key=lambda d: {3: 0, 2: 1}.get(d.get("type"), 2))
            return entries[0]["certification"]
    return None


def tv_certification(body: dict, region: str) -> str | None:
    by_region = {r.get("iso_3166_1"): r.get("rating") for r in (body.get("content_ratings") or {}).get("results") or []}
    for reg in (region, "US"):
        if by_region.get(reg):
            return by_region[reg]
    return None


def _person(c: dict) -> dict:
    return {
        "id": c.get("id"),
        "name": c.get("name"),
        "character": c.get("character") or None,
        "profile": c.get("profile_path"),
    }


def _min_result(r: dict, default_kind: str) -> dict | None:
    mt = r.get("media_type") or default_kind
    if mt not in ("movie", "tv") or not r.get("id"):
        return None
    return {
        "kind": "movie" if mt == "movie" else "show",
        "tmdb": r["id"],
        "title": r.get("title") or r.get("name") or "",
        "year": year_of(r.get("release_date") or r.get("first_air_date")),
        "overview": r.get("overview") or None,
        "rating": r.get("vote_average"),
        "poster": r.get("poster_path"),
        "backdrop": r.get("backdrop_path"),
        "lang": r.get("original_language"),
        "genres": [g for g in r.get("genre_ids") or [] if isinstance(g, int)],
    }


def title_fields(kind: str, body: dict, region: str) -> dict[str, Any]:
    """Columns of `titles` from a TMDB detail body (with append_to_response)."""
    is_movie = kind == "movie"
    ext = body.get("external_ids") or {}
    genres = [{"id": g["id"], "name": g["name"]} for g in body.get("genres") or []]
    date = body.get("release_date") if is_movie else body.get("first_air_date")
    if is_movie:
        runtime = body.get("runtime") or None
    else:
        ert = body.get("episode_run_time") or []
        runtime = ert[0] if ert else ((body.get("last_episode_to_air") or {}).get("runtime") or None)
    cast = [_person(c) for c in ((body.get("credits") or {}).get("cast") or [])[:20]]
    similar = [
        m
        for m in (
            _min_result(r, "movie" if is_movie else "tv")
            for r in (body.get("recommendations") or {}).get("results") or []
        )
        if m
    ][:20]
    extra: dict[str, Any] = {"cast": cast, "trailer": pick_trailer(body.get("videos")), "similar": similar}
    if not is_movie:
        extra["inProduction"] = bool(body.get("in_production"))
        extra["lastEpisode"] = _ep_ref(body.get("last_episode_to_air"))
        extra["nextEpisode"] = _ep_ref(body.get("next_episode_to_air"))
        extra["seasonRatings"] = ratings_by(body.get("seasons"), "season_number")
    tvdb = ext.get("tvdb_id")
    return {
        "imdb_id": (body.get("imdb_id") or ext.get("imdb_id")) or None,
        "tvdb_id": int(tvdb) if tvdb else None,
        "title": body.get("title") or body.get("name") or "",
        "original_title": body.get("original_title") or body.get("original_name"),
        "year": year_of(date),
        "overview": body.get("overview") or None,
        "tagline": body.get("tagline") or None,
        "runtime_min": runtime,
        "genres": genres,
        "rating": body.get("vote_average"),
        "content_rating": movie_certification(body, region) if is_movie else tv_certification(body, region),
        "release_date": date or None,
        "status": body.get("status"),
        "poster_path": body.get("poster_path"),
        "backdrop_path": body.get("backdrop_path"),
        "logo_path": pick_logo(body.get("images"), get_settings().tmdb_language),
        "original_language": body.get("original_language"),
        "is_anime": body.get("original_language") == "ja" and any(g["id"] == ANIMATION_GENRE for g in genres),
        "extra": extra,
    }


def ratings_by(rows: list[dict] | None, number: str) -> dict[str, float]:
    """{season or episode number: TMDB vote average}; TMDB's 0 means nobody has voted."""
    return {str(r[number]): round(r["vote_average"], 1) for r in rows or [] if r.get("vote_average")}


def _ep_ref(ep: dict | None) -> dict | None:
    if not ep:
        return None
    return {"season": ep.get("season_number"), "episode": ep.get("episode_number"), "airDate": ep.get("air_date")}


def season_fields(s: dict) -> dict[str, Any]:
    return {
        "number": s["season_number"],
        "name": s.get("name"),
        "overview": s.get("overview") or None,
        "poster_path": s.get("poster_path"),
        "air_date": s.get("air_date") or None,
        "episode_count": s.get("episode_count") or len(s.get("episodes") or []),
    }


def episode_fields(e: dict) -> dict[str, Any]:
    return {
        "season": e["season_number"],
        "number": e["episode_number"],
        "tmdb_id": e.get("id"),
        "name": e.get("name"),
        "overview": e.get("overview") or None,
        "still_path": e.get("still_path"),
        "air_date": e.get("air_date") or None,
        "runtime_min": e.get("runtime") or None,
    }


def card_from_min(m: dict) -> Card:
    """Card from a `_min_result` dict (stored similar items)."""
    cid = movie_id(m["tmdb"]) if m["kind"] == "movie" else show_id(m["tmdb"])
    return Card(
        id=cid,
        kind=m["kind"],
        title=m["title"],
        subtitle=str(m["year"]) if m.get("year") else None,
        year=m.get("year"),
        overview=m.get("overview"),
        rating=m.get("rating"),
        images=Images(poster=image_url(m.get("poster"), "poster"), backdrop=image_url(m.get("backdrop"), "backdrop")),
    )


def card_from_result(r: dict, default_kind: str) -> Card | None:
    """Card from a TMDB list/search result. default_kind: movie|tv (used when media_type is absent).
    Returns None for people and other non-title results."""
    m = _min_result(r, default_kind)
    return card_from_min(m) if m else None


def cards_from_results(results: list[dict], default_kind: str) -> list[Card]:
    return [c for c in (card_from_result(r, default_kind) for r in results or []) if c]
