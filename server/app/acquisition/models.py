"""Acquisition-owned tables. `title_availability`: does a movie/show have a good release (see availability.py)."""

from datetime import datetime

from sqlalchemy import Boolean, DateTime, String
from sqlalchemy.orm import Mapped, mapped_column

from app.db import Base
from app.models import utcnow


class TitleAvailability(Base):
    __tablename__ = "title_availability"
    item_id: Mapped[str] = mapped_column(String(24), primary_key=True)  # m603 / s1396
    # True/False once checked; None = the last check failed (shown, retried soon)
    available: Mapped[bool | None] = mapped_column(Boolean, nullable=True)
    detail: Mapped[str | None] = mapped_column(String(200))
    checked_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
    next_check_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow, index=True)
    last_seen_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow, index=True)
