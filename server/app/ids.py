"""Public item IDs (see docs/api.md §IDs): m{tmdb} · s{tmdb} · s{tmdb}:{season} · s{tmdb}:{season}:{episode}."""

import re
from dataclasses import dataclass
from typing import Literal

# Bounded, because these end up in the database and in links: TMDB ids have 7 or 8 digits, and shows that number their
# seasons by year or run daily stay far below a million.
_RE = re.compile(
    r"(?:m(?P<movie>[0-9]{1,9})|s(?P<show>[0-9]{1,9})(?::(?P<season>[0-9]{1,6})(?::(?P<episode>[0-9]{1,6}))?)?)"
)
MAX_NUMBER = 999_999  # season and episode numbers

Kind = Literal["movie", "show", "season", "episode"]


@dataclass(frozen=True, slots=True)
class ItemId:
    kind: Kind
    tmdb_id: int  # movie tmdb id, or the show's tmdb id for show/season/episode
    season: int | None = None
    episode: int | None = None

    def __str__(self) -> str:
        if self.kind == "movie":
            return f"m{self.tmdb_id}"
        s = f"s{self.tmdb_id}"
        if self.season is not None:
            s += f":{self.season}"
            if self.episode is not None:
                s += f":{self.episode}"
        return s

    @property
    def show_id(self) -> "ItemId":
        assert self.kind != "movie"
        return ItemId("show", self.tmdb_id)


def parse_item_id(raw: str) -> ItemId:
    m = _RE.fullmatch(raw or "")
    if not m:
        raise ValueError(f"invalid item id: {raw[:40]!r}")
    if m["movie"]:
        return ItemId("movie", int(m["movie"]))
    show = int(m["show"])
    if m["episode"] is not None:
        return ItemId("episode", show, int(m["season"]), int(m["episode"]))
    if m["season"] is not None:
        return ItemId("season", show, int(m["season"]))
    return ItemId("show", show)


def movie_id(tmdb: int) -> str:
    return f"m{tmdb}"


def show_id(tmdb: int) -> str:
    return f"s{tmdb}"


def episode_id(show_tmdb: int, season: int, episode: int) -> str:
    return f"s{show_tmdb}:{season}:{episode}"
