"""Tables for picks: rows that came from outside, for one account or for everyone, replaced by every import."""

from datetime import datetime

from sqlalchemy import JSON, Boolean, DateTime, ForeignKey, String
from sqlalchemy.orm import Mapped, mapped_column

from app.db import Base
from app.models import utcnow


class Picks(Base):
    __tablename__ = "picks"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    rows: Mapped[list] = mapped_column(JSON)  # [{"id", "title", "items": [{"itemId", "reason"}]}]
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class SharedPicks(Base):
    """Picks everyone on the server sees. Rows as above, except that a mood's row has no title."""

    __tablename__ = "shared_picks"
    section: Mapped[str] = mapped_column(String(10), primary_key=True)  # home|moods
    rows: Mapped[list] = mapped_column(JSON)
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class NextPicks(Base):
    """A set that's ready for when somebody asks for new picks. Made by this account's agent."""

    __tablename__ = "next_picks"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    rows: Mapped[list] = mapped_column(JSON)
    everyone: Mapped[bool] = mapped_column(Boolean, default=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
