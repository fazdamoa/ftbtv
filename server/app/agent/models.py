"""Tables for requests to an agent: what people asked for, and which agents are listening."""

from datetime import datetime

from sqlalchemy import DateTime, ForeignKey, Index, Integer, String, text
from sqlalchemy.orm import Mapped, mapped_column

from app.db import Base
from app.models import utcnow


class AgentRequest(Base):
    __tablename__ = "agent_requests"
    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
    action: Mapped[str] = mapped_column(String(40))
    status: Mapped[str] = mapped_column(String(10), default="queued")  # queued|running|done|failed
    message: Mapped[str | None] = mapped_column(String(300))  # for the person who asked, when it failed
    updated_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)  # last change of status

    # One unfinished request per account and action, however often the button is pressed
    __table_args__ = (
        Index(
            "ix_agent_requests_active",
            "user_id",
            "action",
            unique=True,
            sqlite_where=text("status IN ('queued', 'running')"),
        ),
    )


class AgentListener(Base):
    __tablename__ = "agent_listeners"
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    action: Mapped[str] = mapped_column(String(40), primary_key=True)
    seen_at: Mapped[datetime] = mapped_column(DateTime, default=utcnow)


class AgentShared(Base):
    """This action is for everyone: requests from any account go to this account's agent."""

    __tablename__ = "agent_shared"
    action: Mapped[str] = mapped_column(String(40), primary_key=True)
    user_id: Mapped[int] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"))
