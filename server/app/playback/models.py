"""Playback-owned tables. `play_events`: one row per playback (or download), for the admin portal's history and usage.

`progress` (app/models.py) holds only the latest state per (user, item); this keeps every session."""

from datetime import datetime

from sqlalchemy import BigInteger, Boolean, DateTime, ForeignKey, Index, Integer, String
from sqlalchemy.orm import Mapped, mapped_column

from app.db import Base
from app.models import utcnow


class PlayEvent(Base):
    __tablename__ = "play_events"
    __table_args__ = (Index("ix_play_events_user_started", "user_id", "started_at"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True)  # the playSessionId, or a uuid for offline viewing
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    session_id: Mapped[str | None] = mapped_column(String(36))  # the device login (sessions.id)
    device_name: Mapped[str | None] = mapped_column(String(128))
    device_kind: Mapped[str | None] = mapped_column(String(16))  # phone|tv|tablet|web
    item_id: Mapped[str] = mapped_column(String(48), index=True)  # m603 / s1399:1:3
    version_id: Mapped[int | None] = mapped_column(ForeignKey("versions.id", ondelete="SET NULL"))
    quality: Mapped[str | None] = mapped_column(String(160))  # the source label at the time, e.g. "4K · DV · 18.2 GB"
    purpose: Mapped[str] = mapped_column(String(8))  # local|cast|download|offline (playing a downloaded file)
    started_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow, index=True)
    last_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow, index=True)
    start_position_ms: Mapped[int] = mapped_column(BigInteger, default=0)
    position_ms: Mapped[int] = mapped_column(BigInteger, default=0)
    duration_ms: Mapped[int] = mapped_column(BigInteger, default=0)
    watched_ms: Mapped[int] = mapped_column(BigInteger, default=0)  # estimated time actually played (seeks excluded)
    reports: Mapped[int] = mapped_column(Integer, default=0)
    completed: Mapped[bool] = mapped_column(Boolean, default=False)


class CreditsMark(Base):
    """Where the end credits start, as their length from the end of the file (so it fits other versions with the same
    cut). From Plex's credits detection (extras/plex-sync). Shared by all users."""

    __tablename__ = "credits_marks"
    item_id: Mapped[str] = mapped_column(String(48), primary_key=True)  # m603 / s1396:1:3
    credits_ms: Mapped[int] = mapped_column(Integer)
    source: Mapped[str] = mapped_column(String(16), default="plex")
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
