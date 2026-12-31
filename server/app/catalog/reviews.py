"""ItemDetail.reviews: TMDB user reviews, newest first, max 10, plain text ≤ 2000 chars.

TMDB returns reviews oldest first (20 per page), so the newest live on the last pages. Responses are cached in
`tmdb_cache` for 12 h through the *caller's* session (a second session would wait on the detail request's
SQLite write lock)."""

import asyncio
import html
import json
import logging
import re
from datetime import timedelta

from sqlalchemy.ext.asyncio import AsyncSession

from app.clients.tmdb import get_tmdb, image_url
from app.models import Title, TmdbCache, utcnow
from app.schemas import Review

log = logging.getLogger("ftbtv.reviews")

TTL = timedelta(hours=12)
MAX_REVIEWS = 10
MAX_CHARS = 2000
TIMEOUT = 5.0
LANG = "en-US"


# ── text cleanup ─────────────────────────────────────────────────────────────
# Reviews are written by anybody on TMDB: every pattern looks ahead a limited distance, so the work stays proportional
# to the length whatever the text is.
MAX_INPUT = 20_000
_TAG = re.compile(r"<[^<>]{1,1000}>")
_BR = re.compile(r"<\s{0,3}(br|/p|p)\b[^<>]{0,1000}>", re.I)
_IMG_MD = re.compile(r"!\[[^\]]{0,300}\]\([^)]{0,1000}\)")
_LINK_MD = re.compile(r"\[([^\]]{1,300})\]\([^)]{0,1000}\)")
_EMPH = re.compile(r"(\*\*|__|\*|_|~~)(?=\S)(.{1,1000}?)(?<=\S)\1", re.S)
_HEADING = re.compile(r"^[ \t]{0,3}#{1,6}[ \t]*", re.M)
_QUOTE = re.compile(r"^[ \t]{0,3}>[ \t]?", re.M)
_RULE = re.compile(r"^[ \t]*([-*_])([ \t]*\1){2,}[ \t]*$", re.M)
_CODE = re.compile(r"`([^`]*)`")


def plain_text(s: str) -> str:
    """Light markdown/HTML strip: tags, images, links → text, emphasis, headings, quotes, rules, entities."""
    s = (s or "")[:MAX_INPUT].replace("\r\n", "\n").replace("\r", "\n")
    s = _BR.sub("\n", s)
    s = _TAG.sub("", s)
    s = _IMG_MD.sub("", s)
    s = _LINK_MD.sub(r"\1", s)
    s = _RULE.sub("", s)
    s = _HEADING.sub("", s)
    s = _QUOTE.sub("", s)
    s = _CODE.sub(r"\1", s)
    for _ in range(2):  # nested **_x_**
        s = _EMPH.sub(r"\2", s)
    s = html.unescape(s)
    s = "\n".join(line.rstrip(" \t") for line in s.split("\n"))
    s = re.sub(r"\n{3,}", "\n\n", s)
    return s.strip()


def truncate(s: str, limit: int = MAX_CHARS) -> str:
    if len(s) <= limit:
        return s
    cut = s[: limit - 1]
    space = cut.rfind(" ")
    if space > limit * 0.8:
        cut = cut[:space]
    return cut.rstrip() + "…"


def avatar_url(path: str | None) -> str | None:
    """TMDB avatar paths are `/abc.jpg` (TMDB image) or `/https://gravatar…` (external URL with a stray slash)."""
    if not path:
        return None
    if path.startswith("/http://") or path.startswith("/https://"):
        return path[1:]
    if path.startswith("http://") or path.startswith("https://"):
        return path
    return image_url(path, "profile")


def map_review(r: dict) -> Review | None:
    content = plain_text(r.get("content") or "")
    if not content:
        return None
    d = r.get("author_details") or {}
    rating = d.get("rating")
    created = r.get("created_at") or r.get("updated_at") or ""
    if created and created.endswith(".000Z"):
        created = created[:-5] + "Z"
    return Review(
        author=(r.get("author") or d.get("username") or d.get("name") or "Anonymous").strip() or "Anonymous",
        avatar=avatar_url(d.get("avatar_path")),
        rating=float(rating) if isinstance(rating, int | float) else None,
        content=truncate(content),
        url=r.get("url"),
        created_at=created,
    )


def pick(results: list[dict]) -> list[Review]:
    seen: set[str] = set()
    uniq = []
    for r in results:
        rid = r.get("id") or json.dumps(r, sort_keys=True)[:64]
        if rid not in seen:
            seen.add(rid)
            uniq.append(r)
    uniq.sort(key=lambda r: r.get("created_at") or "", reverse=True)
    out = []
    for r in uniq:
        m = map_review(r)
        if m is not None:
            out.append(m)
        if len(out) >= MAX_REVIEWS:
            break
    return out


# ── fetch + cache ────────────────────────────────────────────────────────────
def _key(path: str, page: int) -> str:
    return f"reviews:{path}?language={LANG}&page={page}"


async def _page(db: AsyncSession, path: str, page: int, timeout: float) -> dict:  # noqa: ASYNC109
    key = _key(path, page)
    row = await db.get(TmdbCache, key)
    if row is not None and row.expires_at > utcnow():
        return row.body
    # timeout only around the HTTP call: cancelling mid-DB-operation would break the caller's session
    body = await asyncio.wait_for(get_tmdb().get(path, use_cache=False, language=LANG, page=page), timeout)
    await db.merge(TmdbCache(key=key, body=body, expires_at=utcnow() + TTL))
    return body


async def reviews_for(db: AsyncSession, t: Title, *, timeout: float = TIMEOUT) -> list[Review]:  # noqa: ASYNC109
    """Newest reviews for a movie/show Title; [] on any TMDB trouble (never fails the detail request)."""
    path = f"/{'movie' if t.kind == 'movie' else 'tv'}/{t.tmdb_id}/reviews"
    results: list[dict] = []
    try:
        first = await _page(db, path, 1, timeout)
        results.extend(first.get("results") or [])
        total = int(first.get("total_pages") or 1)
        if total > 1:  # oldest first: the newest are on the last page(s)
            last = (await _page(db, path, total, timeout)).get("results") or []
            results.extend(last)
            if len(last) < MAX_REVIEWS and total - 1 > 1:
                results.extend((await _page(db, path, total - 1, timeout)).get("results") or [])
    except Exception as e:  # noqa: BLE001  (TmdbError / httpx / timeout)
        log.warning("TMDB reviews failed for %s: %s", path, type(e).__name__)
    return pick(results)
