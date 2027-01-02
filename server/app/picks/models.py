"""Table for picks: the rows one account got from outside, replaced as a whole by every import."""

from datetime import datetime

from sqlalchemy import JSON, DateTime, ForeignKey
from sqlalchemy.orm import Mapped, mapped_column

from app.db import Base
from app.models import utcnow


class Picks(Base):
    __tablename__ = "picks"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    rows: Mapped[list] = mapped_column(JSON)  # [{"id", "title", "items": [{"itemId", "reason"}]}]
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
