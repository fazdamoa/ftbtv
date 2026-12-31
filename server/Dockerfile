# syntax=docker/dockerfile:1
# ftbtv API, for amd64 and arm64 (every base image below is multi-arch). Build context: server/.
#   docker build -t ftbtv-api server/
# UID/GID: the user the API runs as. A new named volume at /data belongs to it by itself; a host folder has to.
ARG PYTHON_IMAGE=python:3.12-slim-bookworm

# ffprobe only (static, ~no runtime deps) instead of Debian's ffmpeg package (+~400 MB of libraries).
FROM mwader/static-ffmpeg:7.1 AS ffmpeg

FROM ${PYTHON_IMAGE} AS build
COPY --from=ghcr.io/astral-sh/uv:0.14.0 /uv /usr/local/bin/uv
ENV UV_COMPILE_BYTECODE=1 UV_LINK_MODE=copy UV_PYTHON_DOWNLOADS=never UV_PROJECT_ENVIRONMENT=/app/.venv
WORKDIR /app
# Dependencies first (cached layer), from the lockfile only, without the dev group.
COPY pyproject.toml uv.lock ./
RUN --mount=type=cache,target=/root/.cache/uv uv sync --frozen --no-dev --no-install-project
COPY app ./app

FROM ${PYTHON_IMAGE}
ARG UID=1000
ARG GID=1000
RUN groupadd -o -g ${GID} ftbtv && useradd -o -u ${UID} -g ${GID} -d /app -s /usr/sbin/nologin ftbtv \
 && mkdir -p /data/downloads && chown -R ${UID}:${GID} /data \
 && printf '#!/bin/sh\nexec python -m app.cli "$@"\n' > /usr/local/bin/ftbtv && chmod 755 /usr/local/bin/ftbtv
COPY --from=ffmpeg /ffprobe /usr/local/bin/ffprobe
COPY --from=build --chown=${UID}:${GID} /app /app
ENV PATH=/app/.venv/bin:$PATH \
    PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 \
    DATA_DIR=/data APK_DIR=/data/downloads FTBTV_LOOPS=1
# Which peers may report the client's address in X-Forwarded-For (read by uvicorn). Nobody by default: visitors can look
# like they come from Docker's own network (IPv6, Docker Desktop), so trusting that is only right when port 8000 isn't
# open to them. docs/reverse-proxy.md says what to set. Never "*": that takes the address the client chose itself.
ENV FORWARDED_ALLOW_IPS=127.0.0.1
WORKDIR /app
USER ftbtv
VOLUME ["/data"]
EXPOSE 8000
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD ["python", "-m", "app.healthcheck"]
# uvicorn reads UVICORN_SSL_CERTFILE and UVICORN_SSL_KEYFILE itself: with them it speaks https (docs/cloudflare.md).
# h11 refuses request headers over 64 KB; uvicorn's other parser (httptools) keeps reading them into memory without end.
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000", "--proxy-headers", "--http", "h11"]
