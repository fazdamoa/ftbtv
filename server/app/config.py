"""Settings, read from the environment (or a local `.env` in development). Names here are the env names in lower case.

docs/api.md describes the API; the repo's `.env.example` describes the settings a deployment needs."""

import ipaddress
import logging
import os
import re
import secrets
from functools import lru_cache
from pathlib import Path
from urllib.parse import urlsplit

from pydantic import Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

log = logging.getLogger("ftbtv.config")

MIN_SECRET_KEY = 32


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    data_dir: Path = Path("./data")
    database_url: str = ""  # default: sqlite+aiosqlite:///<data_dir>/ftbtv.db
    # The address people open: used to build stream, subtitle, download and invite links
    public_base_url: str = "http://127.0.0.1:8100"

    # Signs access tokens, stream links and admin forms. Empty = made on the first start and kept in
    # <data_dir>/secret_key. If you set it: at least 32 random characters.
    secret_key: str = ""
    access_token_minutes: int = 15
    refresh_token_days: int = 90
    stream_token_hours: int = 12

    # Name of the request header that carries the client's address, for rate limits. Empty = the connection's address
    # (uvicorn replaces that with X-Forwarded-For when the peer is in FORWARDED_ALLOW_IPS). Set it to
    # "cf-connecting-ip" only when every request comes through Cloudflare: on any other setup clients can send the
    # header themselves and dodge the limits.
    client_ip_header: str = ""

    # Who to ask for an invite or for help, shown on public pages. Empty = "the person who runs this server".
    server_owner: str = ""
    # GitHub repository (owner/name) the ready-made apps come from, and whether to download them from its latest release
    # (app/app_files.py). Empty = no apps and no links to it.
    apps_repo: str = "fazdamoa/ftbtv"
    apps_download: bool = True

    torbox_api_key: str = ""
    torbox_api_base: str = "https://api.torbox.app/v1/api"
    torbox_max_rps: float = 2.0  # client-side rate limit, shared by every caller
    link_cache_seconds: int = 1800  # how long a CDN link is reused before minting a new one

    tmdb_api_key: str = ""  # v3 API key or v4 read access token
    tmdb_language: str = "en-US"
    tmdb_region: str = "US"  # ISO 3166-1: age ratings, release lists and the kids row's rating limit
    # TV lists keep shows originally in these languages (comma-separated ISO 639-1; empty = all)
    tv_languages: str = "en"
    # Home row everyone sees: what this account has watched, newest first. Empty = no such row.
    curator_username: str = ""
    curator_row_title: str = "Recommended"
    display_timezone: str = "UTC"  # admin portal dates and the per-day usage chart

    comet_url: str = "http://127.0.0.1:8000"
    comet_max_rps: float = 1.0  # client-side rate limit for Comet searches
    comet_timeout_seconds: float = 20.0
    # Torrentio asked directly as well (keeps season packs Comet drops for episode searches); empty = off
    torrentio_url: str = "https://torrentio.strem.fun"
    torrentio_max_rps: float = 1.0
    torrentio_timeout_seconds: float = 15.0

    # Background loops (fetch new episodes of followed shows, probe files, reconcile with TorBox, check availability).
    # Off by default so development servers and tests don't start them; the container turns them on.
    ftbtv_loops: bool = False
    ffprobe_path: str = "ffprobe"  # 7.0 or newer

    # Ratings from MDBList (Rotten Tomatoes, IMDb, Metacritic); empty key = TMDB rating only
    mdblist_api_key: str = ""
    # Subtitles: OpenSubtitles when all three credentials are set, otherwise the keyless Stremio add-on below; with
    # neither, the subtitle endpoints return 503
    opensubtitles_api_key: str = ""
    opensubtitles_username: str = ""
    opensubtitles_password: str = ""
    opensubtitles_user_agent: str = "ftbtv v0.1"
    # Keyless fallback used when the OpenSubtitles credentials aren't set (Stremio's public add-on). "" disables.
    stremio_subtitles_url: str = "https://opensubtitles-v3.strem.io"

    # App builds offered on /get and to the apps' updaters. Default <data_dir>/downloads
    apk_dir_env: Path | None = Field(default=None, validation_alias="APK_DIR")

    # Serve /docs, /redoc and /openapi.json (off by default: they map the whole API for anyone).
    expose_api_docs: bool = False

    # Development only: accept `X-Dev-User: <user id>` instead of a bearer token. Refused on public servers.
    dev_auth_bypass: bool = False

    @field_validator(
        "public_base_url",
        "tmdb_language",
        "tmdb_region",
        "curator_row_title",
        "display_timezone",
        mode="before",
    )
    @classmethod
    def _blank_is_default(cls, v, info):
        """Compose passes unset optional variables as empty strings; these settings have no meaningful empty value."""
        return cls.model_fields[info.field_name].default if isinstance(v, str) and not v.strip() else v

    @field_validator("tmdb_region")
    @classmethod
    def _upper(cls, v: str) -> str:
        return v.strip().upper()

    @field_validator("server_owner", "curator_username", "client_ip_header", "apps_repo", "secret_key")
    @classmethod
    def _strip(cls, v: str) -> str:
        return v.strip()

    @field_validator("apps_repo")
    @classmethod
    def _repo_name(cls, v: str) -> str:
        if v and not re.fullmatch(r"[A-Za-z0-9-]+/[A-Za-z0-9._-]+", v):
            raise ValueError("has to look like owner/name")
        return v

    @property
    def releases_url(self) -> str:
        return f"https://github.com/{self.apps_repo}/releases" if self.apps_repo else ""

    @property
    def apk_dir(self) -> Path:
        return self.apk_dir_env or self.data_dir / "downloads"

    @property
    def db_url(self) -> str:
        return self.database_url or f"sqlite+aiosqlite:///{self.data_dir / 'ftbtv.db'}"

    @property
    def owner_name(self) -> str:
        """Fits "ask … for an invite" and "the code … sent you". Plain text: escape it in HTML."""
        return self.server_owner or "the person who runs this server"


def _kept_secret(path: Path) -> str:
    """The key in `path`, made on first use. Safe if the server and a command start at the same moment."""
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_name(f"{path.name}.{secrets.token_hex(4)}")
        with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w") as f:
            f.write(secrets.token_hex(32))
        try:
            os.link(tmp, path)  # fails if another process was first
        except FileExistsError:
            pass
        finally:
            tmp.unlink()
    return path.read_text(encoding="ascii").strip()


@lru_cache
def get_settings() -> Settings:
    s = Settings()
    if not s.secret_key:
        s.secret_key = _kept_secret(s.data_dir / "secret_key")
    return s


# ── startup checks ──────────────────────────────────────────────────────────
_CGNAT = ipaddress.ip_network("100.64.0.0/10")


def is_loopback_url(url: str) -> bool:
    """An address that only works on the server's own machine (localhost, 127.x, ::1)."""
    host = (urlsplit(url if "://" in url else f"https://{url}").hostname or "").rstrip(".")
    try:
        return ipaddress.ip_address(host).is_loopback
    except ValueError:
        return host == "localhost" or host.endswith(".localhost")


def is_local_url(url: str) -> bool:
    """A server only reachable from this machine or a private network: localhost, *.local, a bare host name, or a
    loopback, private, link-local or CGNAT (100.64/10, e.g. Tailscale) address."""
    host = (urlsplit(url if "://" in url else f"https://{url}").hostname or "").rstrip(".")
    if not host:
        return False
    try:
        ip = ipaddress.ip_address(host.split("%")[0])
    except ValueError:
        return "." not in host or host.endswith((".local", ".localhost"))
    return ip.is_loopback or ip.is_link_local or (ip.is_private and not ip.is_unspecified) or ip in _CGNAT


def check_startup(s: Settings) -> None:
    """Refuse to run a public server that anyone could break into or listen in on."""
    problems = []
    if len(s.secret_key) < MIN_SECRET_KEY:
        problems.append(
            f"SECRET_KEY is shorter than {MIN_SECRET_KEY} characters. Leave it out, and the server makes its own."
        )
    if s.dev_auth_bypass:
        problems.append("DEV_AUTH_BYPASS is on: anyone could act as any user. Remove it.")
    if not re.match(r"https?://[^/]", s.public_base_url.strip(), re.IGNORECASE):
        raise SystemExit(
            f"ftbtv refuses to start: PUBLIC_BASE_URL is {s.public_base_url!r}, but has to be a full address, like "
            "http://192.168.1.20:8000 or https://media.example.com"
        )
    if is_local_url(s.public_base_url):
        for p in problems:
            log.warning("fine only while PUBLIC_BASE_URL is local: %s", p)
        return
    if not s.public_base_url.strip().lower().startswith("https://"):
        problems.append(
            "it isn't an https:// address. Without https, passwords and links with your TorBox key can be read on the "
            "way, so plain http works only for addresses on your own network. See docs/install.md."
        )
    if problems:
        lines = "\n".join(f"  - {p}" for p in problems)
        raise SystemExit(f"ftbtv refuses to start: PUBLIC_BASE_URL is {s.public_base_url}, and\n{lines}")
