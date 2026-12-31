"""POST /v1/client-log: the web app's "Send player log" (Settings → Help). The log goes to the server's own log, under
the `ftbtv.client` logger, for whoever runs the server to read."""

import json
import logging
import re

from fastapi import APIRouter, Depends, Request, Response

from app import ratelimit
from app.deps import ProblemError, current_user
from app.models import User

router = APIRouter()
log = logging.getLogger("ftbtv.client")

MAX_CHARS = 20_000
MAX_BODY = 6 * MAX_CHARS + 1024  # every character sent as a \uXXXX escape still fits
MAX_PER_HOUR = 10

# A player error can quote the URL it failed on: stream/subtitle tokens and TorBox links (which carry the API key).
_SECRETS = re.compile(r"(/(?:s|sub)/|[?&](?:token|apikey|api_key|key)=)[^\s&\"'<>]+", re.IGNORECASE)


def clean(text: str) -> str:
    """Safe to write to the log as one entry: every line is prefixed, so client text can't pass for a log line of its
    own, and control characters (terminal escapes, other line separators, text-direction marks) are replaced."""
    out = []
    for line in re.sub(r"\r\n?", "\n", text).split("\n"):
        line = "".join(c if c.isprintable() else " " if c in "\t\xa0" else "?" for c in line).rstrip()
        if line:
            out.append("  | " + _SECRETS.sub(r"\1<redacted>", line))
    return "\n".join(out) or "  | (empty)"


async def _read_capped(request: Request) -> bytes:
    """The request body, given up on as soon as it's too long."""
    body = b""
    async for chunk in request.stream():
        body += chunk
        if len(body) > MAX_BODY:
            raise ProblemError(400, "validation", "Log too long", f"At most {MAX_CHARS} characters.")
    return body


@router.post("/v1/client-log", status_code=204)
async def client_log(request: Request, user: User = Depends(current_user)):
    """Body: {"log": "..."}."""
    ratelimit.hit("client-log", str(user.id), limit=MAX_PER_HOUR, window=3600)
    try:
        body = json.loads(await _read_capped(request))
    except (ValueError, RecursionError):
        body = None
    text = body.get("log") if isinstance(body, dict) else None
    if not isinstance(text, str) or len(text) > MAX_CHARS:
        raise ProblemError(
            400, "validation", "Invalid request", f'Send {{"log": "..."}} with at most {MAX_CHARS} characters.'
        )
    log.info("log sent by %s:\n%s", user.username, clean(text))
    return Response(status_code=204)
