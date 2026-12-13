"""Shared bounded transport and private evidence helpers for S3 operations."""

import json
import math
import os
import re
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener

ROOT = Path(__file__).resolve().parents[2]
PRIVATE = ROOT / "qa-private"
MAX_BYTES = 1024 * 1024


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def origin(value):
    parts = urlsplit(value)
    if (parts.scheme not in {"http", "https"} or parts.hostname not in {"127.0.0.1", "localhost"}
            or parts.username or parts.password or parts.path not in {"", "/"}
            or parts.query or parts.fragment or (parts.port and not 1 <= parts.port <= 65535)):
        raise ValueError("Target must be a loopback origin (use an SSH tunnel for a remote host)")
    return value.rstrip("/")


def tokens(path):
    values = Path(path).read_text(encoding="utf-8").splitlines()
    if (not 1 <= len(values) <= 1000
            or any(not re.fullmatch(r"[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+", t)
                   or len(t) > 8192 for t in values)):
        raise ValueError("Token file must contain 1-1000 JWTs, one per line")
    return values


def private_json(path, value):
    path = Path(path).resolve()
    if not path.is_relative_to(PRIVATE.resolve()) or path.suffix != ".json":
        raise ValueError("Evidence must be a JSON file under qa-private")
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(".tmp")
    with temporary.open("w", encoding="utf-8") as stream:
        os.chmod(temporary, 0o600)
        json.dump(value, stream, ensure_ascii=False, indent=2, allow_nan=False)
        stream.write("\n")
    temporary.replace(path)


def request(base, path, token, timeout=10):
    # Never forward a bearer token to a redirect or a machine-wide proxy.
    opener = build_opener(ProxyHandler({}), NoRedirect())
    req = Request(origin(base) + path, headers={"Authorization": "Bearer " + token})
    with opener.open(req, timeout=timeout) as response:
        body = response.read(MAX_BYTES + 1)
        if len(body) > MAX_BYTES:
            raise ValueError("Response exceeds limit")
        data = json.loads(body)
        if response.status != 200 or data.get("code") != 0:
            raise ValueError("Unexpected application response")
        return data["data"], response.headers.get("X-Release-Slot", "unmarked")


def valid_profile(data):
    return (isinstance(data, dict) and type(data.get("userId")) is int
            and data["userId"] > 0 and isinstance(data.get("nickname"), str)
            and type(data.get("verified")) is bool and isinstance(data.get("credit"), dict)
            and type(data["credit"].get("score")) is int
            and 0 <= data["credit"]["score"] <= 100)


def percentile(values, percent):
    return sorted(values)[max(0, math.ceil(len(values) * percent / 100) - 1)]
