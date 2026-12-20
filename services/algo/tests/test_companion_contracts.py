"""Synthetic checks for scope, evidence redaction, failed setup and least privilege."""

import importlib
import json
from pathlib import Path
from types import SimpleNamespace

import pytest

ACCOUNT = "`app`@`%`"
USAGE = f"GRANT USAGE ON *.* TO {ACCOUNT}"
DML = "GRANT SELECT, INSERT, UPDATE, DELETE ON `ouc\\\\_tongpin`.* TO " + ACCOUNT


@pytest.fixture
def gate(monkeypatch):
    monkeypatch.syspath_prepend(str(Path(__file__).resolve().parents[3] / "scripts/qa"))
    return importlib.import_module("run_companion_contracts")


def test_accepts_only_application_dml_on_literal_database(gate):
    privileges = gate.companion_identity.check_grants(USAGE + "\n" + DML, "ouc_tongpin")
    assert privileges == ["DELETE", "INSERT", "SELECT", "UPDATE"]


@pytest.mark.parametrize("grants", [
    "", USAGE, DML.replace("DELETE", "DROP"), DML.replace("DELETE", "DELETE, CREATE"),
    DML.replace("ouc", "another"), DML.replace("\\", ""), DML + " WITH GRANT OPTION",
    DML + "\nGRANT FILE ON *.* TO " + ACCOUNT, DML + "\nGRANT `role`@`%` TO " + ACCOUNT,
])
def test_rejects_missing_wildcard_global_or_delegated_grants(gate, grants):
    with pytest.raises(AssertionError):
        gate.companion_identity.check_grants(grants, "ouc_tongpin")


def test_only_safe_http_metadata_is_retained(gate):
    rows = gate.public_rows([{"case_id": "CAMPUS-INVALID", "status": "FAIL",
                             "reason": "PRIVATE-EXCEPTION",
                             "observations": [{"route": "/api/auth/student-verify",
                                               "response_keys": ["PRIVATE-KEY"],
                                               "token": "PRIVATE-TOKEN", "http_status": 500}]}])
    assert "PRIVATE-" not in json.dumps(rows)
    assert rows[0]["observations"][0]["http_status"] == 500
    assert not gate.cases_passed(rows)


def test_setup_and_cleanup_fail_closed_without_sensitive_exception_text(gate, monkeypatch):
    def fail(runner, stack, on_create):
        on_create("PRIVATE-CODE", 42, "PRIVATE-TOKEN")
        raise RuntimeError("PRIVATE-HTTP")

    cleaned = []

    def cleanup(ids, sql):
        cleaned.extend(ids)
        raise OSError("PRIVATE-DB")

    monkeypatch.setattr(gate.w3_api_auth, "register", fail)
    monkeypatch.setattr(gate.acceptance, "cleanup_users", cleanup)
    monkeypatch.setattr(gate.subprocess, "check_output", lambda *a, **k: "a" * 40)
    result = gate.execute({"WEB_PORT": "8080"})
    assert cleaned == [42] and result["status"] == "FAIL"
    assert result["failures"] == {"execution": "RuntimeError", "cleanup": "OSError"}
    assert "PRIVATE-" not in json.dumps(result)


def test_in_memory_load_uses_no_token_file_and_records_unique_samples(gate, monkeypatch):
    def request(base, path, token, timeout):
        assert base == "http://127.0.0.1:8080" and token == "PRIVATE-SESSION"
        if path.endswith("/me"):
            return {"userId": 1, "nickname": "unit", "verified": True,
                    "credit": {"score": 80}}, "unmarked"
        if path.endswith("/credit"):
            return {"summary": {"score": 80}, "events": []}, "unmarked"
        return [], "unmarked"

    monkeypatch.setattr(gate.load, "request", request)
    args = SimpleNamespace(requests=12, concurrency=2, timeout=1, p95_ms=2000,
                           base_url="http://127.0.0.1:8080")
    result = gate.load.run(args, identities=["PRIVATE-SESSION"])
    assert result["status"] == "PASS" and "PRIVATE-" not in json.dumps(result)
    assert [row["request_id"] for row in result["samples"]] == list(range(1, 13))
    with pytest.raises(ValueError):
        gate.load.run(args, identities=[])
    args.base_url = "https://external.invalid"
    with pytest.raises(ValueError):
        gate.load.run(args, identities=["PRIVATE-SESSION"])
