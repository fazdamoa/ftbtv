"""Shared fixtures. Each test gets a fresh SQLite file DB and an httpx client against the ASGI app.
External services are mocked with respx unless the test is marked `live`."""

import os

import pytest
from httpx import ASGITransport, AsyncClient


@pytest.fixture(autouse=True)
async def _isolated_db(tmp_path, monkeypatch):
    from app import config, db

    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    monkeypatch.setenv("DATABASE_URL", f"sqlite+aiosqlite:///{tmp_path / 'test.db'}")
    monkeypatch.setenv("DEV_AUTH_BYPASS", "true")
    monkeypatch.setenv("PUBLIC_BASE_URL", "http://test")
    monkeypatch.setenv("SECRET_KEY", "test-secret-key-of-at-least-32-characters")
    if not os.environ.get("FTBTV_LIVE"):
        monkeypatch.setenv("TORBOX_API_KEY", "test-torbox-key")
        monkeypatch.setenv("TMDB_API_KEY", "test-tmdb-key")
        monkeypatch.setenv("STREMIO_SUBTITLES_URL", "")  # tests opt in explicitly
        monkeypatch.setenv("TORRENTIO_URL", "")  # likewise (test_torrentio.py)
    config.get_settings.cache_clear()
    await db.reset_engine()
    import app.clients.tmdb as tmdb_mod
    import app.clients.torbox as torbox_mod

    tmdb_mod._client = None
    torbox_mod._client = None
    await db.init_db()
    from app import ratelimit

    ratelimit.reset()
    from app.acquisition import availability
    from app.catalog import recs

    recs.reset_state()
    availability.reset_state()
    yield
    await db.reset_engine()
    config.get_settings.cache_clear()


@pytest.fixture
async def client():
    from app.main import create_app

    app = create_app()
    async with AsyncClient(transport=ASGITransport(app=app), base_url="http://test") as c:
        yield c


@pytest.fixture
def set_env(monkeypatch):
    """set_env(NAME="value") mid-test (settings are cached)."""
    from app import config

    def _set(**env: str) -> None:
        for k, v in env.items():
            monkeypatch.setenv(k, v)
        config.get_settings.cache_clear()

    return _set


@pytest.fixture
def cf_header(set_env):
    """Trust CF-Connecting-IP, so a test can pretend to be several clients."""
    set_env(CLIENT_IP_HEADER="cf-connecting-ip")


@pytest.fixture
async def user():
    """A plain user (id returned). Use header {'X-Dev-User': str(id)} for auth under dev bypass."""
    from app.db import sessionmaker
    from app.models import User

    async with sessionmaker()() as s:
        u = User(username="alice", password_hash="x", is_admin=False)
        s.add(u)
        await s.commit()
        return u


@pytest.fixture
async def admin():
    from app.db import sessionmaker
    from app.models import User

    async with sessionmaker()() as s:
        u = User(username="root", password_hash="x", is_admin=True)
        s.add(u)
        await s.commit()
        return u
