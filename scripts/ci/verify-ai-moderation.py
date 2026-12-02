"""Verify the deployed AI transport and fail-closed path with an isolated CI fixture.

These checks prove integration behavior, not DeepSeek accuracy or availability.
"""

import json
import os
import uuid
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

BASE = os.environ.get("TEST_BASE_URL", "http://127.0.0.1:8080")


def request(path, data=None, *, method="POST", token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = Request(BASE + path, method=method, headers=headers,
                  data=json.dumps(data).encode() if data is not None else None)
    try:
        with urlopen(req, timeout=25) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        return error.code, json.load(error)


def main():
    results = []
    for text, expected in [("一起去图书馆", True), ("傻 逼", False),
                           ("引用别人的不文明用语并劝阻", True)]:
        status, body = request("/api/moderation/check", {"text": text})
        assert status == 200 and body["passed"] is expected
        results.append({"case": "allow" if expected else "block", "http": status})
    for text, expected in [("CI_PROVIDER_REVIEW", 422), ("CI_PROVIDER_INVALID_JSON", 503),
                           ("CI_PROVIDER_TRUNCATED", 503), ("CI_PROVIDER_UNAVAILABLE", 503)]:
        status, _ = request("/api/moderation/check", {"text": text})
        assert status == expected, text
        results.append({"case": text, "http": status})

    status, account = request("/api/auth/login", {"code": "ci-ai-" + uuid.uuid4().hex})
    assert status == 200
    token = account["token"]
    profile = {"nickname": "CI验收", "bio": "CI_PROVIDER_UNAVAILABLE", "avatarUrl": "",
               "interestTags": [], "skillTags": [], "tabooTags": [], "wantTags": []}
    # Profile combines fields into one text; the fixture recognizes this synthetic marker.
    status, _ = request("/api/user/profile", profile, method="PUT", token=token)
    assert status == 503, "Java must reject writes when AI is unavailable"
    status, body = request("/api/companion/me", method="GET", token=token)
    assert status == 200 and body["data"]["bio"] != profile["bio"]
    results.append({"case": "java_write_not_persisted_on_ai_failure", "http": 503})
    output = Path("qa-private/ai-moderation-http.json")
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps({"provider": "synthetic CI transport fixture",
                                  "model_accuracy_evaluated": False, "results": results},
                                 ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"PASS: {len(results)} deployed AI contract checks (synthetic provider)")


if __name__ == "__main__":
    main()
