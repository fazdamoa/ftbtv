"""Pydantic models for the shared API types in docs/api.md §Types. Endpoint-specific request/response
bodies live in each module. Serialize with `.model_dump(by_alias=True)`, which FastAPI does when routes use
`response_model=...` (ApiModel sets serialize_by_alias)."""

from typing import Literal

from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel


class ApiModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, serialize_by_alias=True)


class Images(ApiModel):
    poster: str | None = None
    backdrop: str | None = None
    logo: str | None = None
    still: str | None = None


class ProgressOut(ApiModel):
    position_ms: int
    duration_ms: int
    watched: bool
    percent: float
    updated_at: str


class Card(ApiModel):
    id: str
    kind: Literal["movie", "show", "episode"]
    title: str
    subtitle: str | None = None
    year: int | None = None
    overview: str | None = None
    rating: float | None = None
    images: Images = Field(default_factory=Images)
    progress: ProgressOut | None = None
    in_library: bool = False
    on_watchlist: bool = False
    air_date: str | None = None  # episodes: YYYY-MM-DD (TMDB)
    is_new: bool = False  # Next up: aired in the last NEW_EPISODE_DAYS days


class Person(ApiModel):
    id: str | None = None  # "p6384" (TMDB person id) → GET /v1/people/{id}
    name: str
    character: str | None = None
    image: str | None = None


class PersonDetail(ApiModel):
    id: str
    name: str
    image: str | None = None
    biography: str | None = None
    birthday: str | None = None
    deathday: str | None = None
    age: int | None = None  # today's age, or age at death
    place_of_birth: str | None = None
    known_for: str | None = None  # TMDB department: "Acting", "Directing", …
    imdb_id: str | None = None
    credits: list[Card] = Field(default_factory=list)


class SeasonSummary(ApiModel):
    id: str
    number: int
    name: str
    episode_count: int
    air_date: str | None = None
    poster: str | None = None
    watched_count: int = 0
    rating: float | None = None


class Ratings(ApiModel):
    tomatometer: int | None = None
    tomatometer_state: Literal["fresh", "rotten"] | None = None
    audience_score: int | None = None
    audience_state: Literal["upright", "spilled"] | None = None
    imdb: float | None = None
    metacritic: int | None = None
    tmdb: float | None = None
    critic_count: int | None = None
    audience_count: int | None = None


class Review(ApiModel):
    author: str
    avatar: str | None = None
    rating: float | None = None
    content: str
    url: str | None = None
    created_at: str
    source: Literal["tmdb"] = "tmdb"


class SubtitleResult(ApiModel):
    subtitle_id: str
    language: str
    label: str
    release: str | None = None
    hash_match: bool = False
    hearing_impaired: bool = False
    forced: bool = False
    downloads: int = 0
    uploaded_at: str | None = None


class SubtitleFile(ApiModel):
    url: str
    mime_type: Literal["application/x-subrip"] = "application/x-subrip"
    language: str
    label: str


class ItemDetail(Card):
    original_title: str | None = None
    tagline: str | None = None
    genres: list[str] = Field(default_factory=list)
    runtime_min: int | None = None
    content_rating: str | None = None
    release_date: str | None = None
    status: str | None = None
    trailer_youtube_key: str | None = None
    cast: list[Person] = Field(default_factory=list)
    seasons: list[SeasonSummary] | None = None
    next_up: Card | None = None
    followed: bool | None = None
    similar: list[Card] = Field(default_factory=list)
    show_id: str | None = None
    season_number: int | None = None
    episode_number: int | None = None
    ratings: Ratings | None = None
    reviews: list[Review] = Field(default_factory=list)
    pick_reason: str | None = None  # why it's in one of this account's picks rows (app/picks)


class EpisodeOut(ApiModel):
    id: str
    number: int
    title: str
    overview: str | None = None
    air_date: str | None = None
    aired: bool
    runtime_min: int | None = None
    images: Images = Field(default_factory=Images)
    progress: ProgressOut | None = None
    in_library: bool = False
    rating: float | None = None


class DeviceProfile(ApiModel):
    model: str = "unknown"
    form_factor: Literal["tv", "phone", "tablet"] = "phone"
    max_width: int = Field(default=1920, ge=0, le=100_000)
    max_height: int = Field(default=1080, ge=0, le=100_000)
    video_codecs: list[str] = Field(default_factory=lambda: ["h264", "hevc"])
    hdr: list[str] = Field(default_factory=list)
    dolby_vision_profiles: list[int] = Field(default_factory=list)
    audio_decode: list[str] = Field(default_factory=lambda: ["aac", "ac3", "eac3", "mp3", "opus", "flac"])
    audio_passthrough: list[str] = Field(default_factory=list)
    containers: list[str] = Field(default_factory=lambda: ["mkv", "mp4", "webm"])
    quality: Literal["best", "balanced", "dataSaver"] = "balanced"
    max_size_bytes: int | None = Field(default=None, gt=0, le=2**53)  # downloads: skip files larger than this


Resolution = Literal["2160p", "1080p", "720p", "480p", "unknown"]


class SourceInfo(ApiModel):
    source_id: str
    label: str
    release_name: str
    size_bytes: int | None = None
    resolution: Resolution = "unknown"
    video_codec: str | None = None
    hdr: list[str] = Field(default_factory=list)
    audio: list[str] = Field(default_factory=list)
    container: str | None = None
    cached: bool
    in_library: bool
    playable: bool
    reason: str | None = None
    rank: int = 0


class JobOut(ApiModel):
    job_id: str
    item_id: str
    kind: Literal["play", "request", "follow"]
    status: Literal["queued", "searching", "downloading", "ready", "failed"]
    message: str | None = None
    progress: float | None = None
    created_at: str
    updated_at: str


class UserOut(ApiModel):
    id: int
    username: str
    is_admin: bool


class Paged[T](ApiModel):
    items: list[T]
    page: int
    total_pages: int
