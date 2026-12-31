"""Core database schema. Tables that belong to one feature live in that package's models.py (acquisition, playback,
subtitles); app/db.py imports them all before creating tables."""

from datetime import UTC, datetime

from sqlalchemy import (
    JSON,
    BigInteger,
    Boolean,
    DateTime,
    Float,
    ForeignKey,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
)
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.db import Base


def utcnow() -> datetime:
    return datetime.now(UTC).replace(tzinfo=None)  # stored naive-UTC in SQLite


# ── accounts ────────────────────────────────────────────────────────────────
class User(Base):
    __tablename__ = "users"
    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    username: Mapped[str] = mapped_column(String(64), unique=True, index=True)
    password_hash: Mapped[str] = mapped_column(String(255))
    is_admin: Mapped[bool] = mapped_column(Boolean, default=False)
    disabled: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class Invite(Base):
    __tablename__ = "invites"
    code: Mapped[str] = mapped_column(String(32), primary_key=True)
    created_by: Mapped[int | None] = mapped_column(ForeignKey("users.id"))
    created_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
    expires_at: Mapped[datetime] = mapped_column(DateTime)
    used_by: Mapped[int | None] = mapped_column(ForeignKey("users.id"))
    used_at: Mapped[datetime | None] = mapped_column(DateTime)


class Session(Base):
    """One per device login. Refresh tokens rotate; only the current one's hash is stored,
    the previous hash is kept to detect reuse."""

    __tablename__ = "sessions"
    id: Mapped[str] = mapped_column(String(36), primary_key=True)  # uuid4
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    device_name: Mapped[str] = mapped_column(String(128))
    device_kind: Mapped[str] = mapped_column(String(16))  # phone|tv|tablet|web
    refresh_hash: Mapped[str] = mapped_column(String(64), index=True)
    prev_refresh_hash: Mapped[str | None] = mapped_column(String(64), index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
    last_seen_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
    expires_at: Mapped[datetime] = mapped_column(DateTime)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime)


class DeviceCode(Base):
    __tablename__ = "device_codes"
    device_code_hash: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_code: Mapped[str] = mapped_column(String(16), unique=True, index=True)  # ABCD-1234
    device_name: Mapped[str] = mapped_column(String(128))
    created_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
    expires_at: Mapped[datetime] = mapped_column(DateTime)
    last_polled_at: Mapped[datetime | None] = mapped_column(DateTime)
    approved_by: Mapped[int | None] = mapped_column(ForeignKey("users.id"))
    denied: Mapped[bool] = mapped_column(Boolean, default=False)
    consumed: Mapped[bool] = mapped_column(Boolean, default=False)


# ── catalog ─────────────────────────────────────────────────────────────────
class Title(Base):
    """A movie or a show, persisted the first time it's touched (detail, play, list, import)."""

    __tablename__ = "titles"
    __table_args__ = (UniqueConstraint("kind", "tmdb_id"),)
    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    kind: Mapped[str] = mapped_column(String(8))  # movie|show
    tmdb_id: Mapped[int] = mapped_column(Integer, index=True)
    imdb_id: Mapped[str | None] = mapped_column(String(16), index=True)
    tvdb_id: Mapped[int | None] = mapped_column(Integer, index=True)
    title: Mapped[str] = mapped_column(String(512))
    original_title: Mapped[str | None] = mapped_column(String(512))
    year: Mapped[int | None] = mapped_column(Integer)
    overview: Mapped[str | None] = mapped_column(Text)
    tagline: Mapped[str | None] = mapped_column(Text)
    runtime_min: Mapped[int | None] = mapped_column(Integer)
    genres: Mapped[list | None] = mapped_column(JSON)  # [{"id":..,"name":..}]
    rating: Mapped[float | None] = mapped_column(Float)
    content_rating: Mapped[str | None] = mapped_column(String(16))
    release_date: Mapped[str | None] = mapped_column(String(10))  # YYYY-MM-DD (movie) / first air (show)
    status: Mapped[str | None] = mapped_column(String(32))
    poster_path: Mapped[str | None] = mapped_column(String(128))
    backdrop_path: Mapped[str | None] = mapped_column(String(128))
    logo_path: Mapped[str | None] = mapped_column(String(128))
    original_language: Mapped[str | None] = mapped_column(String(8))
    is_anime: Mapped[bool] = mapped_column(Boolean, default=False)
    extra: Mapped[dict | None] = mapped_column(JSON)  # cast, trailer key, similar ids… (catalog-owned)
    metadata_updated_at: Mapped[datetime | None] = mapped_column(DateTime)
    library_added_at: Mapped[datetime | None] = mapped_column(DateTime, index=True)  # first version stored
    created_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)

    seasons: Mapped[list["Season"]] = relationship(back_populates="title", cascade="all, delete-orphan")


class Season(Base):
    __tablename__ = "seasons"
    __table_args__ = (UniqueConstraint("title_id", "number"),)
    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    title_id: Mapped[int] = mapped_column(ForeignKey("titles.id", ondelete="CASCADE"), index=True)
    number: Mapped[int] = mapped_column(Integer)
    name: Mapped[str | None] = mapped_column(String(256))
    overview: Mapped[str | None] = mapped_column(Text)
    poster_path: Mapped[str | None] = mapped_column(String(128))
    air_date: Mapped[str | None] = mapped_column(String(10))
    episode_count: Mapped[int] = mapped_column(Integer, default=0)

    title: Mapped[Title] = relationship(back_populates="seasons")


class Episode(Base):
    __tablename__ = "episodes"
    __table_args__ = (UniqueConstraint("title_id", "season", "number"),)
    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    title_id: Mapped[int] = mapped_column(ForeignKey("titles.id", ondelete="CASCADE"), index=True)
    season: Mapped[int] = mapped_column(Integer)
    number: Mapped[int] = mapped_column(Integer)
    tmdb_id: Mapped[int | None] = mapped_column(Integer)
    name: Mapped[str | None] = mapped_column(String(512))
    overview: Mapped[str | None] = mapped_column(Text)
    still_path: Mapped[str | None] = mapped_column(String(128))
    air_date: Mapped[str | None] = mapped_column(String(10), index=True)
    runtime_min: Mapped[int | None] = mapped_column(Integer)


# ── storage ─────────────────────────────────────────────────────────────────
class Torrent(Base):
    __tablename__ = "torrents"
    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    infohash: Mapped[str] = mapped_column(String(40), unique=True)  # lowercase hex
    torbox_id: Mapped[int | None] = mapped_column(Integer, index=True)  # current id in the account
    name: Mapped[str | None] = mapped_column(String(1024))
    size: Mapped[int | None] = mapped_column(BigInteger)
    # [{"id": int, "name": str, "short_name": str, "size": int, "mimetype": str}]
    files: Mapped[list | None] = mapped_column(JSON)
    state: Mapped[str | None] = mapped_column(String(32))  # torbox download_state, or "missing"
    added_by: Mapped[str] = mapped_column(String(16))  # "ftbtv"
    added_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
    last_checked_at: Mapped[datetime | None] = mapped_column(DateTime)


class Version(Base):
    """A playable file: one (torrent, file) for one movie or one episode."""

    __tablename__ = "versions"
    __table_args__ = (
        UniqueConstraint("torrent_id", "file_id", "episode_id", "title_id"),
        Index("ix_versions_item", "title_id", "episode_id"),
    )
    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    title_id: Mapped[int] = mapped_column(ForeignKey("titles.id", ondelete="CASCADE"))
    episode_id: Mapped[int | None] = mapped_column(ForeignKey("episodes.id", ondelete="CASCADE"))
    torrent_id: Mapped[int] = mapped_column(ForeignKey("torrents.id", ondelete="CASCADE"), index=True)
    file_id: Mapped[int] = mapped_column(Integer)  # TorBox file id within the torrent
    file_name: Mapped[str] = mapped_column(String(1024))  # short_name
    size: Mapped[int | None] = mapped_column(BigInteger)
    release_name: Mapped[str | None] = mapped_column(String(1024))  # torrent/raw title used for parsing
    resolution: Mapped[str | None] = mapped_column(String(8))  # 2160p|1080p|720p|480p|unknown
    video_codec: Mapped[str | None] = mapped_column(String(16))
    hdr: Mapped[list | None] = mapped_column(JSON)  # ["dv","hdr10",...]
    dv_profile: Mapped[int | None] = mapped_column(Integer)
    audio: Mapped[list | None] = mapped_column(JSON)  # ["truehd","ac3",...]
    container: Mapped[str | None] = mapped_column(String(8))  # mkv|mp4|webm|ts
    rank: Mapped[int | None] = mapped_column(Integer)  # RTN rank
    probe: Mapped[dict | None] = mapped_column(JSON)  # ffprobe summary
    probe_status: Mapped[str] = mapped_column(String(16), default="pending")  # pending|ok|failed
    duration_ms: Mapped[int | None] = mapped_column(BigInteger)
    status: Mapped[str] = mapped_column(String(16), default="ok")  # ok|missing|broken
    status_reason: Mapped[str | None] = mapped_column(String(256))
    source: Mapped[str] = mapped_column(String(16))  # "ftbtv"
    created_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow, index=True)

    torrent: Mapped[Torrent] = relationship()


# ── per-user ────────────────────────────────────────────────────────────────
class TasteSeed(Base):
    """Watch history from outside ftbtv (e.g. Plex), used to seed recommendations. One row per movie/show."""

    __tablename__ = "taste_seeds"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    item_id: Mapped[str] = mapped_column(String(24), primary_key=True)  # m603 / s1396
    source: Mapped[str] = mapped_column(String(16), primary_key=True)  # plex
    plays: Mapped[int] = mapped_column(Integer, default=1)
    last_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class Dismissal(Base):
    """A movie or show taken off Continue watching / Next up ("stop watching"). It stays off until the user watches it
    again (progress newer than `dismissed_at`)."""

    __tablename__ = "dismissals"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    item_id: Mapped[str] = mapped_column(String(24), primary_key=True)  # m603 / s1396
    dismissed_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class Progress(Base):
    __tablename__ = "progress"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    item_id: Mapped[str] = mapped_column(String(48), primary_key=True)  # m603 / s1399:1:3
    show_tmdb_id: Mapped[int | None] = mapped_column(Integer, index=True)  # episodes: for next-up queries
    position_ms: Mapped[int] = mapped_column(BigInteger, default=0)
    duration_ms: Mapped[int] = mapped_column(BigInteger, default=0)
    watched: Mapped[bool] = mapped_column(Boolean, default=False)
    play_count: Mapped[int] = mapped_column(Integer, default=0)
    last_version_id: Mapped[int | None] = mapped_column(ForeignKey("versions.id", ondelete="SET NULL"))
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow, index=True)


class WatchlistEntry(Base):
    __tablename__ = "watchlist"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    item_id: Mapped[str] = mapped_column(String(48), primary_key=True)
    added_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class Follow(Base):
    __tablename__ = "follows"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    title_id: Mapped[int] = mapped_column(ForeignKey("titles.id", ondelete="CASCADE"), primary_key=True)
    added_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class Job(Base):
    __tablename__ = "jobs"
    id: Mapped[str] = mapped_column(String(36), primary_key=True)  # uuid4
    user_id: Mapped[int | None] = mapped_column(ForeignKey("users.id", ondelete="SET NULL"), index=True)
    item_id: Mapped[str] = mapped_column(String(48), index=True)
    kind: Mapped[str] = mapped_column(String(8))  # play|request|follow
    status: Mapped[str] = mapped_column(String(16), default="queued")  # queued|searching|downloading|ready|failed
    message: Mapped[str | None] = mapped_column(String(512))
    progress: Mapped[float | None] = mapped_column(Float)
    torrent_id: Mapped[int | None] = mapped_column(ForeignKey("torrents.id", ondelete="SET NULL"))
    version_id: Mapped[int | None] = mapped_column(ForeignKey("versions.id", ondelete="SET NULL"))
    device: Mapped[dict | None] = mapped_column(JSON)
    purpose: Mapped[str | None] = mapped_column(String(8))
    created_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow, onupdate=utcnow)


class TmdbCache(Base):
    __tablename__ = "tmdb_cache"
    key: Mapped[str] = mapped_column(String(512), primary_key=True)
    body: Mapped[dict] = mapped_column(JSON)
    expires_at: Mapped[datetime] = mapped_column(DateTime, index=True)
