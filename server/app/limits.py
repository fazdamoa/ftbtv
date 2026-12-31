"""Request bodies: read here, once, within limits, before any other code sees them.

No endpoint needs more than a few KB (a player log at most 121 KB), but FastAPI reads whatever is sent into memory
before it looks at who's asking. So a body is refused when it's declared or turns out larger than MAX_BODY, when it
takes longer than READ_SECONDS, or when one client or everybody together already has too much on the way. Multipart is
refused outright: there are no file uploads, and its parser writes large parts to disk.
"""

import asyncio
import logging

from starlette.requests import Request
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from app.deps import ProblemError, problem_handler

log = logging.getLogger("ftbtv.limits")

MAX_BODY = 128 * 1024
MAX_PER_CLIENT = 1024 * 1024  # bodies one address may have in flight
MAX_TOTAL = 16 * 1024 * 1024  # and everybody together
READ_SECONDS = 30.0
MAX_FORM_FIELDS = 50

_held: dict[str, int] = {}  # client address → bytes of bodies being read


def held_bytes() -> int:
    return sum(_held.values())


class _Refused(Exception):
    def __init__(self, status: int, slug: str, title: str, detail: str):
        super().__init__(title)
        self.problem = ProblemError(status, slug, title, detail)


class _Gone(Exception):
    """The client hung up while sending."""


def _too_large() -> _Refused:
    return _Refused(413, "validation", "Request too large", f"At most {MAX_BODY // 1024} KB.")


class BodyLimit:
    """ASGI middleware."""

    def __init__(self, app: ASGIApp):
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        headers = {k: v for k, v in scope["headers"] if k in (b"content-length", b"transfer-encoding", b"content-type")}
        length = headers.get(b"content-length", b"0")
        if b"transfer-encoding" not in headers and length == b"0":
            return await self.app(scope, receive, send)  # no body

        request = Request(scope)
        kind = headers.get(b"content-type", b"").strip().lower()
        ip = None
        try:
            if not length.isdigit() or int(length[:20]) > MAX_BODY:
                raise _too_large()
            if kind.startswith(b"multipart/"):
                raise _Refused(415, "validation", "Unsupported format", "File uploads aren't accepted.")
            from app.auth.service import client_ip  # late import: pulls in the database

            ip = client_ip(request)
            body = await self._read(ip, receive)
            if kind.startswith(b"application/x-www-form-urlencoded") and body.count(b"&") >= MAX_FORM_FIELDS:
                raise _Refused(400, "validation", "Invalid request", "Too many form fields.")
        except _Refused as e:
            response = await self._answer(request, e.problem)
            # Otherwise the server would keep reading, and throwing away, the rest of the body.
            response.headers["Connection"] = "close"
            return await response(scope, receive, send)
        except _Gone:
            return None

        sent = False

        async def replay() -> Message:
            nonlocal sent
            if sent:
                return await receive()  # waits for the client to hang up
            sent = True
            return {"type": "http.request", "body": body, "more_body": False}

        return await self.app(scope, replay, send)

    @staticmethod
    async def _read(ip: str, receive: Receive) -> bytes:
        body = bytearray()
        try:
            async with asyncio.timeout(READ_SECONDS):
                while True:
                    message = await receive()
                    if message["type"] == "http.disconnect":
                        raise _Gone
                    chunk = message.get("body", b"")
                    _held[ip] = _held.get(ip, 0) + len(chunk)
                    body += chunk
                    if len(body) > MAX_BODY:
                        raise _too_large()
                    if _held[ip] > MAX_PER_CLIENT or held_bytes() > MAX_TOTAL:
                        log.warning("too many request bodies at once, refusing one from %s", ip)
                        raise _Refused(429, "rate_limited", "Too many requests", "Try again in a moment.")
                    if not message.get("more_body"):
                        return bytes(body)
        except TimeoutError:
            raise _Refused(408, "validation", "Request too slow", "The request took too long to arrive.") from None
        finally:
            left = _held.get(ip, 0) - len(body)
            if left > 0:
                _held[ip] = left
            else:
                _held.pop(ip, None)

    @staticmethod
    async def _answer(request: Request, problem: ProblemError):
        from app.install_page import message_page  # late import: pulls in playback

        if "text/html" in request.headers.get("accept", "") and not request.url.path.startswith("/v1/"):
            return message_page(problem.title, problem.detail or "", problem.status)
        return await problem_handler(request, problem)
