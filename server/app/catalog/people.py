"""Cast & crew pages: GET /v1/people/{personId} (TMDB person + filmography)."""

import logging
import re
from datetime import date, timedelta

from app.catalog import tmdb_map
from app.catalog.views import TV_NOISE_GENRES
from app.clients.tmdb import get_tmdb, image_url, tmdb_problem
from app.deps import ProblemError
from app.schemas import Card, PersonDetail

log = logging.getLogger("ftbtv.catalog")

PERSON_TTL = timedelta(days=3)
MAX_CREDITS = 100
_ID = re.compile(r"p([1-9][0-9]{0,8})")
# Appearances as themselves on talk/news/award shows aren't roles anyone browses for.
_SELF = re.compile(r"^(self|himself|herself|themselves)\b", re.I)


def parse_person_id(raw: str) -> int:
    m = _ID.fullmatch(raw)
    if not m:
        raise ProblemError(404, "not_found", "Unknown person", "TMDB has no such person.")
    return int(m.group(1))


def age(birthday: str | None, deathday: str | None, today: date | None = None) -> int | None:
    try:
        born = date.fromisoformat(birthday) if birthday else None
        end = date.fromisoformat(deathday) if deathday else (today or date.today())
    except ValueError:
        return None
    if born is None or end < born:
        return None
    return end.year - born.year - ((end.month, end.day) < (born.month, born.day))


def _role(c: dict) -> str | None:
    return (c.get("character") or c.get("job") or "").strip() or None


def credits(body: dict) -> list[Card]:
    """Filmography as Cards, best known first. `subtitle` is "<role> · <year>".
    Actors: their cast credits. Others (directors, writers…): crew credits in their department, then cast."""
    cc = body.get("combined_credits") or {}
    dept = body.get("known_for_department")
    entries = list(cc.get("cast") or [])
    if dept and dept != "Acting":
        entries = [c for c in cc.get("crew") or [] if c.get("department") == dept] + entries
    seen: dict[str, tuple[dict, list[str]]] = {}
    for c in entries:
        if c.get("media_type") not in ("movie", "tv") or not c.get("id"):
            continue
        if c.get("media_type") == "tv" and any(g in TV_NOISE_GENRES for g in c.get("genre_ids") or []):
            continue
        role = _role(c)
        if role and (_SELF.match(role) or "archive footage" in role.lower()):
            continue
        key = f"{c['media_type']}{c['id']}"
        if key not in seen:
            seen[key] = (c, [])
        if role and role not in seen[key][1]:
            seen[key][1].append(role)
    ranked = sorted(
        seen.values(), key=lambda e: (e[0].get("vote_count") or 0, e[0].get("popularity") or 0), reverse=True
    )
    out: list[Card] = []
    for c, roles in ranked[:MAX_CREDITS]:
        card = tmdb_map.card_from_result(c, c["media_type"])
        if card is None:
            continue
        bits = [" / ".join(roles[:2])] if roles else []
        if card.year:
            bits.append(str(card.year))
        card.subtitle = " · ".join(bits) or None
        out.append(card)
    return out


async def person_detail(raw_id: str) -> PersonDetail:
    pid = parse_person_id(raw_id)
    try:
        body = await get_tmdb().get(
            f"/person/{pid}", ttl=PERSON_TTL, append_to_response="combined_credits,external_ids"
        )
    except Exception as e:  # noqa: BLE001  (TmdbError / httpx / DB cache)
        if getattr(e, "status", None) == 404:
            raise ProblemError(404, "not_found", "Unknown person", "TMDB has no such person.") from None
        log.warning("TMDB person %s failed: %s", pid, type(e).__name__)
        raise tmdb_problem(e) from None
    return PersonDetail(
        id=f"p{pid}",
        name=body.get("name") or "",
        image=image_url(body.get("profile_path"), "headshot"),
        biography=(body.get("biography") or "").strip() or None,
        birthday=body.get("birthday") or None,
        deathday=body.get("deathday") or None,
        age=age(body.get("birthday"), body.get("deathday")),
        place_of_birth=body.get("place_of_birth") or None,
        known_for=body.get("known_for_department") or None,
        imdb_id=body.get("imdb_id") or (body.get("external_ids") or {}).get("imdb_id") or None,
        credits=credits(body),
    )
