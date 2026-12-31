"""Small in-process sliding-window limiter. Counts live in this process, so the API runs a single worker.

hit("register", ip, limit=10, window=3600)   # raises ProblemError 429 rate_limited when exceeded
"""

import math
import time
from collections import deque

from app.deps import ProblemError

_buckets: dict[tuple[str, str], deque[float]] = {}
_clock = time.monotonic


def _window(bucket: str, key: str, window: float) -> deque[float]:
    dq = _buckets.setdefault((bucket, key), deque())
    cutoff = _clock() - window
    while dq and dq[0] <= cutoff:
        dq.popleft()
    return dq


def problem(retry_seconds: float, what: str = "Too many attempts.") -> ProblemError:
    """429 with a sentence for people ("… Try again in 15 minutes.", rounded up) and Retry-After in seconds."""
    retry = max(1, math.ceil(retry_seconds))
    minutes = math.ceil(retry / 60)
    wait = f"{minutes} minutes" if minutes > 1 else "a minute"
    return ProblemError(
        429, "rate_limited", "Too many attempts", f"{what} Try again in {wait}.", headers={"Retry-After": str(retry)}
    )


def check(bucket: str, key: str, limit: int, window: float, what: str = "Too many attempts.") -> None:
    dq = _window(bucket, key, window)
    if len(dq) >= limit:
        raise problem(dq[0] + window - _clock(), what)


def record(bucket: str, key: str) -> None:
    _buckets.setdefault((bucket, key), deque()).append(_clock())
    if len(_buckets) > 20_000:  # bound memory
        for k in [k for k, v in _buckets.items() if not v][:10_000]:
            _buckets.pop(k, None)


def hit(bucket: str, key: str, limit: int, window: float) -> None:
    """Count one request and raise 429 if the key is over `limit` in the last `window` seconds."""
    check(bucket, key, limit, window)
    record(bucket, key)


def refund(bucket: str, key: str) -> None:
    """Take back the latest hit() of a request that turned out not to count."""
    if dq := _buckets.get((bucket, key)):
        dq.pop()


def reset() -> None:
    _buckets.clear()
