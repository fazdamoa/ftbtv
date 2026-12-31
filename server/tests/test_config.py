"""Settings: neutral defaults, blank optional values, and refusing to run a public server with development secrets."""

import subprocess
import sys

import pytest

from app import config

KEY = "k" * 32


def settings(monkeypatch, **env) -> config.Settings:
    for name in config.Settings.model_fields:
        monkeypatch.delenv(name.upper(), raising=False)
    for k, v in env.items():
        monkeypatch.setenv(k, v)
    return config.Settings(_env_file=None)


def test_neutral_defaults(monkeypatch):
    s = settings(monkeypatch)
    assert (s.tmdb_language, s.tmdb_region, s.display_timezone) == ("en-US", "US", "UTC")
    assert s.server_owner == s.curator_username == s.client_ip_header == ""
    assert s.releases_url == "https://github.com/fazdamoa/ftbtv/releases"
    assert s.curator_row_title == "Recommended" and s.owner_name == "the person who runs this server"


def test_blank_values(monkeypatch):
    blank = dict.fromkeys(("TMDB_LANGUAGE", "TMDB_REGION", "DISPLAY_TIMEZONE", "CURATOR_ROW_TITLE", "TV_LANGUAGES"), "")
    s = settings(monkeypatch, **blank, TORRENTIO_URL="", SERVER_OWNER="  ")
    assert (s.tmdb_language, s.tmdb_region, s.display_timezone) == ("en-US", "US", "UTC")
    assert s.curator_row_title == "Recommended" and s.owner_name == "the person who runs this server"
    assert s.tv_languages == s.torrentio_url == ""  # here empty means "all" / "off"
    assert settings(monkeypatch, TMDB_REGION="gb", SERVER_OWNER=" Alex ").tmdb_region == "GB"
    assert settings(monkeypatch, SERVER_OWNER=" Alex ").owner_name == "Alex"


@pytest.mark.parametrize(
    ("url", "local"),
    [
        ("http://127.0.0.1:8100", True),
        ("http://localhost", True),
        ("http://[::1]:8000", True),
        ("http://192.168.1.20", True),
        ("http://10.0.0.5:8000", True),
        ("http://100.100.1.2:8000", True),  # Tailscale
        ("http://169.254.3.4", True),
        ("http://nas:8000", True),
        ("http://nas.local", True),
        ("https://media.example.com", False),
        ("http://media.example.com", False),
        ("https://8.8.8.8", False),
        ("https://100.128.0.1", False),
        ("https://localhost.example.com", False),
        ("http://127.0.0.1.example.com", False),
        ("http://user@media.example.com", False),
        ("http://0.0.0.0:8000", False),
        ("", False),
    ],
)
def test_is_local_url(url, local):
    assert config.is_local_url(url) is local


@pytest.mark.parametrize(
    ("env", "problem"),
    [
        ({"SECRET_KEY": "k" * 31}, "shorter than 32 characters"),
        ({"SECRET_KEY": KEY, "DEV_AUTH_BYPASS": "true"}, "DEV_AUTH_BYPASS is on"),
    ],
)
def test_public_server_refuses_development_settings(monkeypatch, env, problem):
    public = settings(monkeypatch, PUBLIC_BASE_URL="https://media.example.com", **env)
    with pytest.raises(SystemExit, match=problem) as e:
        config.check_startup(public)
    assert "k" * 31 not in str(e.value)
    config.check_startup(settings(monkeypatch, PUBLIC_BASE_URL="http://192.168.1.20", **env))  # local: only a warning


def test_public_server_needs_https(monkeypatch):
    for url in ("http://media.example.com", "http://8.8.8.8:8000", "HTTP://media.example.com"):
        with pytest.raises(SystemExit, match="isn't an https"):
            config.check_startup(settings(monkeypatch, PUBLIC_BASE_URL=url, SECRET_KEY=KEY))


@pytest.mark.parametrize("url", ["192.168.1.20:8000", "nas", "http://", "ftp://nas"])
def test_address_has_to_be_complete(monkeypatch, url):
    with pytest.raises(SystemExit, match="full address"):
        config.check_startup(settings(monkeypatch, PUBLIC_BASE_URL=url, SECRET_KEY=KEY))


def test_makes_and_keeps_its_own_secret_key(monkeypatch, tmp_path):
    settings(monkeypatch, DATA_DIR=str(tmp_path / "new"), SECRET_KEY="")
    config.get_settings.cache_clear()
    first = config.get_settings().secret_key
    assert len(first) == 64
    file = tmp_path / "new" / "secret_key"
    assert file.stat().st_mode & 0o777 == 0o600 and [f.name for f in file.parent.iterdir()] == ["secret_key"]
    config.get_settings.cache_clear()
    assert config.get_settings().secret_key == first
    monkeypatch.setenv("SECRET_KEY", KEY)
    config.get_settings.cache_clear()
    assert config.get_settings().secret_key == KEY


@pytest.mark.parametrize("repo", ["ftbtv", "a/b/c", "https://github.com/a/b", "a/b?x", "../b"])
def test_apps_repo_is_a_plain_name(monkeypatch, repo):
    with pytest.raises(ValueError, match="owner/name"):
        settings(monkeypatch, APPS_REPO=repo)


def test_public_server_starts_with_a_real_key(monkeypatch):
    config.check_startup(settings(monkeypatch, PUBLIC_BASE_URL="https://media.example.com", SECRET_KEY=KEY))


def test_refusal_stops_the_server_with_a_clear_message(tmp_path):
    env = {"DATA_DIR": str(tmp_path), "PUBLIC_BASE_URL": "https://media.example.com", "SECRET_KEY": "short"}
    run = subprocess.run(
        [sys.executable, "-m", "uvicorn", "app.main:app", "--port", "0"], env=env, capture_output=True, timeout=60
    )
    err = run.stderr.decode()
    assert run.returncode != 0 and "refuses to start" in err and "shorter than 32" in err
    assert "Traceback" not in err


def test_first_start_together_with_a_command(tmp_path):
    """The quick start creates an account while the server may still be making its database and key."""
    env = {"DATA_DIR": str(tmp_path / "data"), "PUBLIC_BASE_URL": "http://nas"}
    cmd = [sys.executable, "-m", "app.cli", "invite"]
    runs = [subprocess.Popen(cmd, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE) for _ in range(4)]
    errors = [r.communicate(timeout=60)[1].decode() for r in runs]
    assert [r.returncode for r in runs] == [0] * 4, errors
