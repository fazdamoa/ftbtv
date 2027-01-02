import asyncio
import fcntl
from collections.abc import AsyncIterator

from sqlalchemy import event
from sqlalchemy.ext.asyncio import AsyncEngine, AsyncSession, async_sessionmaker, create_async_engine
from sqlalchemy.orm import DeclarativeBase

from app.config import get_settings


class Base(DeclarativeBase):
    pass


_engine: AsyncEngine | None = None
_sessionmaker: async_sessionmaker[AsyncSession] | None = None


def _set_sqlite_pragmas(dbapi_conn, _record) -> None:
    cur = dbapi_conn.cursor()
    cur.execute("PRAGMA journal_mode=WAL")
    cur.execute("PRAGMA foreign_keys=ON")
    cur.execute("PRAGMA busy_timeout=5000")
    cur.execute("PRAGMA synchronous=NORMAL")
    cur.close()


def get_engine() -> AsyncEngine:
    global _engine, _sessionmaker
    if _engine is None:
        s = get_settings()
        s.data_dir.mkdir(parents=True, exist_ok=True)
        _engine = create_async_engine(s.db_url, future=True)
        if _engine.url.get_backend_name() == "sqlite":
            event.listen(_engine.sync_engine, "connect", _set_sqlite_pragmas)
        _sessionmaker = async_sessionmaker(_engine, expire_on_commit=False)
    return _engine


def sessionmaker() -> async_sessionmaker[AsyncSession]:
    get_engine()
    assert _sessionmaker is not None
    return _sessionmaker


async def get_db() -> AsyncIterator[AsyncSession]:
    """FastAPI dependency: one session per request. Commit explicitly in handlers."""
    async with sessionmaker()() as session:
        yield session


async def init_db() -> None:
    import app.acquisition.models  # noqa: F401  (registers tables)
    import app.agent.models  # noqa: F401
    import app.lists.models  # noqa: F401
    import app.models  # noqa: F401
    import app.picks.models  # noqa: F401
    import app.playback.models  # noqa: F401
    import app.subtitles.models  # noqa: F401

    engine = get_engine()
    # One at a time: on a new server, `ftbtv create-admin` often runs while the server is still starting.
    with (get_settings().data_dir / ".init.lock").open("w") as lock:
        await asyncio.to_thread(fcntl.flock, lock, fcntl.LOCK_EX)
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)


async def reset_engine() -> None:
    """Tests: drop the cached engine so a new DATABASE_URL takes effect."""
    global _engine, _sessionmaker
    if _engine is not None:
        await _engine.dispose()
    _engine, _sessionmaker = None, None
