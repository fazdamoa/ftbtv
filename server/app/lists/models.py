"""Tables for MDBList lists: who added which, and what's in them (shared by everyone who added the same list)."""

from datetime import datetime

from sqlalchemy import JSON, DateTime, ForeignKey, Integer, String
from sqlalchemy.orm import Mapped, mapped_column

from app.db import Base
from app.models import utcnow


class UserList(Base):
    __tablename__ = "user_lists"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    list_id: Mapped[int] = mapped_column(Integer, primary_key=True)  # MDBList's id
    name: Mapped[str] = mapped_column(String(120))
    owner: Mapped[str | None] = mapped_column(String(64))
    slug: Mapped[str | None] = mapped_column(String(160))
    media_type: Mapped[str | None] = mapped_column(String(8))  # movie|show, NULL: both
    items: Mapped[int] = mapped_column(Integer, default=0)  # as MDBList counts them
    position: Mapped[int] = mapped_column(Integer, default=0)
    added_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class ListContents(Base):
    __tablename__ = "list_contents"
    list_id: Mapped[int] = mapped_column(Integer, primary_key=True)
    items: Mapped[list] = mapped_column(JSON)  # ["m603", "s1396", …] in the list's order
    fetched_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)
