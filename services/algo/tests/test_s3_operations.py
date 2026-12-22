"""Operational failure tests plus real bounded HTTP reads for the S3 release tools."""

import importlib
import json
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from types import SimpleNamespace

import pytest

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "scripts/deploy"))
load = importlib.import_module("load")
rollout = importlib.import_module("rollout")
support = importlib.import_module("s3_support")
TOKEN = "synthetic.payload.signature"


@pytest.fixture
def server():
    class Handler(BaseHTTPRequestHandler):
        mode = "ok"
        requests = 0
        headers_seen = []

        def log_message(self, *_):
            pass

        def do_GET(self):
            type(self).requests += 1
            type(self).headers_seen.append(self.headers.get("Authorization"))
            if self.mode == "redirect":
                self.send_response(302)
                self.send_header("Location", "http://external.invalid/")
                self.end_headers()
                return
            if self.mode == "denied":
                self.send_response(403)
                self.end_headers()
                return
            if self.path.endswith("/me"):
                data = {"userId": 9, "nickname": "synthetic", "verified": True,
                        "credit": {"score": 80}}
            elif self.path.endswith("/credit"):
                data = {"summary": {"score": 80}, "events": []}
            else:
                data = []
            if self.mode == "bad" and self.path.endswith("/credit"):
                data = {"summary": {"score": 999}, "events": []}
            body = json.dumps({"code": 0, "data": data}).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("X-Release-Slot", "api")
            self.end_headers()
            self.wfile.write(body)

    http = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=http.serve_forever, daemon=True)
    thread.start()
    yield "http://127.0.0.1:" + str(http.server_port), Handler
    http.shutdown()
    http.server_close()
    thread.join(timeout=2)


def arguments(tmp_path, base="http://127.0.0.1:8080", **overrides):
    token_file = tmp_path / "token.txt"
    token_file.write_text(TOKEN, encoding="utf-8")
    values = dict(base_url=base, token_file=token_file, requests=12, concurrency=3,
                  timeout=2, p95_ms=2000)
    values.update(overrides)
    return SimpleNamespace(**values)


@pytest.mark.parametrize("changes", [
    {"requests": 0}, {"requests": 2001}, {"concurrency": 0}, {"concurrency": 21},
    {"concurrency": 13}, {"timeout": float("nan")}, {"timeout": 11},
    {"p95_ms": float("inf")}, {"p95_ms": 0}, {"base_url": "http://example.org"},
    {"base_url": "http://127.0.0.1@external.invalid"},
    {"base_url": "http://127.0.0.1/path"}, {"base_url": "http://127.0.0.1?query"},
])
def test_rejects_unbounded_load_and_nonlocal_targets(tmp_path, changes):
    with pytest.raises(ValueError):
        load.validate(arguments(tmp_path, **changes))


def test_real_read_workload_checks_contracts_without_recording_tokens(tmp_path, server):
    base, handler = server
    report = load.run(arguments(tmp_path, base))
    assert report["status"] == "PASS"
    assert handler.requests == 13  # One authenticated preflight plus twelve measured reads.
    assert handler.headers_seen == ["Bearer " + TOKEN] * 13
    assert set(report["routes"]) == set(load.ROUTES)
    assert all(group["requests"] == 4 for group in report["routes"].values())
    assert TOKEN not in json.dumps(report)
    assert report["slots"] == {"api": 12}


def test_http_200_with_invalid_business_data_fails_load_gate(tmp_path, server):
    base, handler = server
    handler.mode = "bad"
    report = load.run(arguments(tmp_path, base))
    assert report["status"] == "FAIL"
    assert report["statuses"]["invalid_contract"] == 4


@pytest.mark.parametrize("mode", ["denied", "redirect"])
def test_auth_failure_or_redirect_stops_before_concurrent_work(tmp_path, server, mode):
    base, handler = server
    handler.mode = mode
    with pytest.raises(OSError):
        load.run(arguments(tmp_path, base))
    assert handler.requests == 1


def test_private_output_cannot_overwrite_repository_files(tmp_path, monkeypatch):
    private = tmp_path / "qa-private"
    monkeypatch.setattr(support, "PRIVATE", private)
    with pytest.raises(ValueError):
        support.private_json(tmp_path / "source.json", {"safe": True})
    support.private_json(private / "report.json", {"safe": True})
    assert json.loads((private / "report.json").read_text()) == {"safe": True}


@pytest.mark.parametrize("value", ["", "plain-text-secret", TOKEN + '\n"\\ninjected',
                                   "a.b.c\n" * 1001])
def test_token_file_is_bounded_and_safe_for_curl_stdin(tmp_path, value):
    path = tmp_path / "token.txt"
    path.write_text(value, encoding="utf-8")
    with pytest.raises(ValueError):
        support.tokens(path)


@pytest.mark.parametrize("percent", [5, 20, 50, 100])
def test_route_configuration_contains_only_known_slots(percent):
    config = rollout.nginx("api", "api-canary", percent)
    assert "proxy_pass http://companion_$api_slot;" in config
    assert "proxy_set_header Host $api_slot:8080;" in config
    assert "proxy_http_version 1.1;" in config and 'proxy_set_header Connection "";' in config
    assert "server api-canary:8080 resolve;" in config
    assert ("server api:8080 resolve;" in config) == (percent < 100)
    assert config.count("keepalive 32;") == (2 if percent < 100 else 1)
    assert "access_log off" in config
    assert "api-canary" in config
    assert "split_clients" in config if percent < 100 else "split_clients" not in config


def test_rollback_pool_excludes_failed_slot_and_default_config_reuses_connections():
    for healthy, failed in (("api", "api-canary"), ("api-canary", "api")):
        config = rollout.nginx(healthy, failed, 0)
        assert f"server {healthy}:8080 resolve;" in config
        assert f"server {failed}:8080 resolve;" not in config
        assert "split_clients" not in config
    default = (ROOT / "infra/nginx.conf").read_text()
    assert "proxy_pass http://companion_api;" in default and "keepalive 32;" in default
    assert 'proxy_set_header Connection "";' in default


def test_unknown_slot_or_percentage_cannot_inject_nginx_source():
    with pytest.raises(ValueError):
        rollout.nginx("api; malicious", "api-canary", 20)
    with pytest.raises(ValueError):
        rollout.nginx("api", "api-canary", 25)


def test_configuration_failure_restores_previous_route_file(tmp_path):
    release = object.__new__(rollout.Rollout)
    release.config = tmp_path / "default.conf"
    before = rollout.nginx("api")
    release.config.write_text(before, encoding="utf-8")
    calls = []

    def compose(*args):
        calls.append(args)
        if len(calls) == 1:
            raise ValueError("synthetic nginx validation failure")
        return ""

    release.compose = compose
    with pytest.raises(ValueError):
        release.switch({"stable": "api", "candidate": "api-canary", "percent": 50})
    assert release.config.read_text(encoding="utf-8") == before
    assert calls[-1][-2:] == ("-s", "reload")


def test_failed_candidate_readiness_never_switches_traffic():
    release = object.__new__(rollout.Rollout)
    changes = []
    release.switch = changes.append

    def healthy(slot):
        if slot == "api-canary":
            raise ValueError("unhealthy candidate")

    release.healthy = healthy
    state = {"stable": "api", "candidate": "api-canary", "percent": 20}
    with pytest.raises(ValueError):
        release.traffic(state, 100)
    assert state["percent"] == 20
    assert not changes


def test_operation_lock_prevents_overlapping_publish_and_rollback(tmp_path, monkeypatch):
    monkeypatch.setattr(rollout, "STATE", tmp_path)
    with rollout.lock(), pytest.raises(ValueError):
        with rollout.lock():
            pytest.fail("Concurrent release was allowed")
    assert not (tmp_path / "operation.lock").exists()
