"""The mandatory gate cannot pass an incomplete run or leak transport errors."""

import importlib
import json
from pathlib import Path
from types import SimpleNamespace

import pytest


@pytest.fixture
def gate(monkeypatch):
    monkeypatch.syspath_prepend(str(Path(__file__).resolve().parents[3] / "scripts/qa"))
    module = importlib.import_module("run_companion_regression")
    # Keep local acceptance transport imports intact outside this fixture.
    for name in ["request", "ok", "sql", "RESULTS", "USERS"]:
        monkeypatch.setattr(module.acceptance, name, getattr(module.acceptance, name))
    monkeypatch.setattr(module.acceptance, "RESULTS", [])
    monkeypatch.setattr(module.acceptance, "USERS", [])
    return module


@pytest.mark.parametrize("url", ["https://shared.example", "http://127.0.0.1.evil",
                                 "http://private@127.0.0.1", "http://localhost/api"])
def test_reject_non_loopback_or_credentialed_origins(gate, url):
    with pytest.raises(ValueError, match="loopback"):
        gate.Transport(url)


def test_requires_the_disposable_fixture_marker(gate, monkeypatch, tmp_path):
    monkeypatch.setattr(gate, "ROOT", tmp_path)
    (tmp_path / ".env").write_text("WX_MOCK_ENABLED=true\nMODERATION_AI_API_KEY=PRIVATE")
    with pytest.raises(ValueError, match="isolated"):
        gate.settings()


@pytest.mark.parametrize("failure", ["setup", "incomplete", "cleanup"])
def test_partial_or_failed_execution_cannot_report_success(gate, monkeypatch, tmp_path, failure):
    monkeypatch.setattr(gate, "ROOT", tmp_path)
    monkeypatch.setattr(gate, "settings", lambda: {"JWT_SECRET": "synthetic-only-key"})
    monkeypatch.setattr(gate.subprocess, "run",
                        lambda *a, **k: SimpleNamespace(stdout="fixture-sha"))
    statements = []

    def sql(statement):
        statements.append(statement)
        if failure == "setup":
            raise RuntimeError("PRIVATE-SQL-CREDENTIAL")
        return "0"

    monkeypatch.setattr(gate, "Stack", lambda: SimpleNamespace(sql=sql))
    monkeypatch.setattr(gate.acceptance, "main", lambda **kw: 0)

    def cleanup():
        if failure == "cleanup":
            raise RuntimeError("PRIVATE-CLEANUP-CREDENTIAL")

    monkeypatch.setattr(gate.acceptance, "cleanup", cleanup)
    output = tmp_path / "qa-private/result.json"
    assert gate.main(["--output", str(output)]) == 1
    report = json.loads(output.read_text(encoding="utf-8"))
    assert report["status"] == "FAIL"
    assert "PRIVATE-" not in output.read_text(encoding="utf-8")
    if failure == "incomplete":
        assert statements[-1] == f"DELETE FROM users WHERE id={gate.ADMIN}"
