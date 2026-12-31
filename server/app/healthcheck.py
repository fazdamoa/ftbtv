"""Exit code 0 if the server in this container answers. Used by the image's HEALTHCHECK."""

import os
import ssl
import sys
import urllib.request

tls = bool(os.environ.get("UVICORN_SSL_CERTFILE"))
# The certificate is for the public name, not for 127.0.0.1, and this never leaves the container.
context = ssl._create_unverified_context() if tls else None
url = f"http{'s' if tls else ''}://127.0.0.1:8000/healthz"
try:
    sys.exit(0 if urllib.request.urlopen(url, timeout=4, context=context).status == 200 else 1)  # noqa: S310
except OSError as e:
    sys.exit(f"{type(e).__name__}: {e}")
