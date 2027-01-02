import logging
import re
from contextlib import asynccontextmanager
from urllib.parse import quote

from fastapi import FastAPI

from app import __version__, app_files
from app.config import check_startup, get_settings
from app.db import init_db
from app.deps import ProblemError, problem_handler
from app.limits import BodyLimit


@asynccontextmanager
async def lifespan(app: FastAPI):
    await init_db()
    from app.acquisition import tasks as acq_tasks  # background loops

    stoppers = [await acq_tasks.start()]
    downloads = app_files.start()
    yield
    if downloads:
        downloads.cancel()
    for stop in stoppers:
        if stop:
            await stop()


class _RedactTokens(logging.Filter):
    """Access logs would otherwise record bearer-equivalent stream/subtitle tokens (`/s/<token>`, `/sub/<token>`)."""

    _re = re.compile(r"(/(?:s|sub)/)[A-Za-z0-9_.\-]+")

    def filter(self, record: logging.LogRecord) -> bool:
        if record.args:
            record.args = tuple(self._re.sub(r"\1<redacted>", a) if isinstance(a, str) else a for a in record.args)
        if isinstance(record.msg, str):
            record.msg = self._re.sub(r"\1<redacted>", record.msg)
        return True


def _install_log_redaction() -> None:
    lg = logging.getLogger("uvicorn.access")
    if not any(isinstance(f, _RedactTokens) for f in lg.filters):
        lg.addFilter(_RedactTokens())


def create_app() -> FastAPI:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    settings = get_settings()
    check_startup(settings)
    docs = settings.expose_api_docs
    app = FastAPI(
        title="ftbtv",
        version=__version__,
        lifespan=lifespan,
        docs_url="/docs" if docs else None,
        redoc_url="/redoc" if docs else None,
        openapi_url="/openapi.json" if docs else None,
        redirect_slashes=False,  # Starlette builds that redirect from the Host header; see http_error_or_page
    )
    _install_log_redaction()
    app.add_middleware(BodyLimit)

    @app.middleware("http")
    async def security_headers(request, call_next):
        response = await call_next(request)
        h = response.headers
        h.setdefault("Strict-Transport-Security", "max-age=31536000")
        h.setdefault("X-Content-Type-Options", "nosniff")
        h.setdefault("Referrer-Policy", "no-referrer")
        h.setdefault("X-Frame-Options", "DENY")
        return response

    from fastapi.exception_handlers import http_exception_handler
    from fastapi.responses import JSONResponse, RedirectResponse
    from starlette.exceptions import HTTPException

    from app.install_page import not_found_page, wants_page

    async def problem_or_page(request, exc: ProblemError):
        if exc.status == 404 and wants_page(request):
            return not_found_page()
        return await problem_handler(request, exc)

    async def http_error_or_page(request, exc: HTTPException):
        if exc.status_code == 404 and wants_page(request):
            path = request.url.path
            if path.endswith("/") and (short := path.strip("/")):  # /admin/ → /admin, relative to this server
                query = f"?{request.url.query}" if request.url.query else ""
                return RedirectResponse(f"/{quote(short)}{query}", status_code=307)
            return not_found_page()
        return await http_exception_handler(request, exc)

    app.add_exception_handler(ProblemError, problem_or_page)
    app.add_exception_handler(HTTPException, http_error_or_page)

    async def number_too_large(request, exc: OverflowError):
        """A safety net: SQLite can't take integers above 64 bits."""
        return await problem_handler(request, ProblemError(400, "validation", "Invalid request", "Number too large."))

    app.add_exception_handler(OverflowError, number_too_large)

    from fastapi.exceptions import RequestValidationError

    async def validation_handler(_request, exc: RequestValidationError):
        errors = [{"loc": list(e.get("loc", [])), "msg": e.get("msg")} for e in exc.errors()]
        body = {"type": "validation", "title": "Invalid request", "status": 400, "detail": str(errors)[:1000]}
        return JSONResponse(body, status_code=400, media_type="application/problem+json")

    app.add_exception_handler(RequestValidationError, validation_handler)

    from app.acquisition.routes import router as acquisition
    from app.admin.routes import router as admin_portal
    from app.agent.routes import router as agent
    from app.auth.routes import router as auth
    from app.catalog.routes import router as catalog
    from app.client_log import router as client_log
    from app.install_page import router as install_page
    from app.lists.routes import router as lists
    from app.picks.routes import router as moods
    from app.playback.routes import router as playback
    from app.subtitles.routes import router as subtitles
    from app.webapp import router as webapp

    for r in (
        auth,
        catalog,
        lists,
        agent,
        moods,
        playback,
        acquisition,
        subtitles,
        client_log,
        install_page,
        admin_portal,
        webapp,
    ):
        app.include_router(r)

    @app.get("/healthz")
    async def healthz():
        return {"ok": True, "version": __version__}

    # App downloads (docs/api.md §App & misc)
    from fastapi.staticfiles import StaticFiles

    apk_dir = settings.apk_dir
    apk_dir.mkdir(parents=True, exist_ok=True)
    app.mount("/downloads", StaticFiles(directory=apk_dir), name="downloads")
    # Logos and the install pages' images. Python 3.12's mimetypes lacks .webp, and with nosniff browsers won't render
    # application/octet-stream as an image.
    import mimetypes
    from pathlib import Path

    mimetypes.add_type("image/webp", ".webp")

    app.mount("/static", StaticFiles(directory=Path(__file__).parent / "static"), name="static")

    return app


app = create_app()
