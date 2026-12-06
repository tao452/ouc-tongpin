"""Synthetic Chat Completions transport fixture, mounted ONLY by the CI override.

This is not a content classifier and does not measure an AI model's accuracy.
No production routing or legacy dictionary is changed by this fixture.
"""

import json
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def reply(self, status, value):
        data = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        if self.path != "/chat/completions":
            return self.reply(404, {})
        if self.headers.get("Authorization") != "Bearer " + os.environ["MODERATION_AI_API_KEY"]:
            return self.reply(401, {})
        try:
            payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            assert payload["model"] == "ci-contract-fixture"
            assert payload["response_format"] == {"type": "json_object"}
            assert [m["role"] for m in payload["messages"]] == ["system", "user"]
            text = json.loads(payload["messages"][1]["content"])["text"]
        except (AssertionError, ValueError, KeyError, TypeError):
            return self.reply(400, {})
        if "CI_PROVIDER_UNAVAILABLE" in text:
            return self.reply(503, {})
        decision, category = ("BLOCK", "HARASSMENT") if (
            text == "傻 逼" or "CI_PROVIDER_BLOCK" in text) else ("ALLOW", "NONE")
        if "CI_PROVIDER_REVIEW" in text:
            decision, category = "REVIEW", "OTHER"
        content = json.dumps({"decision": decision, "category": category})
        if "CI_PROVIDER_INVALID_JSON" in text:
            content = "not JSON"
        finish = "length" if "CI_PROVIDER_TRUNCATED" in text else "stop"
        return self.reply(200, {"choices": [{"finish_reason": finish, "message": {"content": content}}]})


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 18081), Handler).serve_forever()
