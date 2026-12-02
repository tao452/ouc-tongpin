"""Real HTTP checks against the running Compose stack, not mocked services."""
import json
import os
import urllib.error
import urllib.request
import uuid

base = os.environ.get("TEST_BASE_URL", "http://127.0.0.1:8080")
token = None


def request(path, data=None):
    payload = None if data is None else json.dumps(data).encode()
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = urllib.request.Request(base + path, data=payload, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=10) as response:
            return response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode()


assert request("/")[0] == 200, "Admin page unavailable"
status, body = request("/api/moderation/check", {"text": "傻 逼"})
assert status == 200 and json.loads(body)["passed"] is False, "High-risk text not blocked"
status, body = request("/api/moderation/check", {"text": "一起去图书馆"})
assert status == 200 and json.loads(body)["passed"] is True, "Normal text blocked"
assert request("/api/moderation/check", {"text": " "})[0] == 422
status, identity = request("/api/auth/login", {"code": "smoke-" + uuid.uuid4().hex})
assert status == 200, "Isolated fixture login failed"
token = json.loads(identity)["token"]
# Beta 重构：原 /api/emotions/checkins 已下线，改用存活的搭子广场接口探测网关
status, body = request("/api/match/needs/square", {})
assert status == 200 and "data" in json.loads(body), "Java API not reachable through gateway"
assert request("/internal/health")[0] == 404, "Internal health endpoint was exposed"
assert request("/api/moderation/check", {"text": "好" * 6000})[0] == 413
print("PASS: 7 stack HTTP checks (admin, Java, moderation, validation, routing, body limit)")
