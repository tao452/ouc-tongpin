"""Current delivery gate tests. All in-memory evidence is synthetic."""

import importlib
import json
from pathlib import Path

import pytest
import yaml

ROOT = Path(__file__).resolve().parents[3]
REVISION = "a" * 40
STAMP = "2026-12-18T12:00:00+00:00"


@pytest.fixture
def qa(monkeypatch):
    monkeypatch.syspath_prepend(str(ROOT / "scripts/qa"))
    return importlib.import_module


@pytest.fixture
def evidence(qa, monkeypatch):
    report = qa("report_companion_delivery")
    monkeypatch.setattr(report, "source_hash", lambda *_: "c" * 64)
    meta = {"source_commit": REVISION, "executed_at_utc": STAMP, "status": "PASS",
            "input_sha256": dict.fromkeys(report.STACK_INPUTS, "c" * 64)}
    cases = [{"case": str(n), "result": "PASS", "evidence": {"unit": True}}
             for n in range(46)]
    cases[0].update(case="M6-07 fixture", evidence={
        "private_positive_control_matched": True, "private_canary_leaks": 0,
        "raw_material_retained": False, "channels": {
            "private_auth": {"candidate_lines": 2}, "public_responses": {"candidate_lines": 0},
            "application_log": {"candidate_lines": 0}}})
    core = {**meta, "model_accuracy_evaluated": False, "independent_human_review": False,
            "cases": cases, "expected_cases": 46, "totals": {"passed": 46, "failed": 0}}
    routes = ("/api/companion/me", "/api/companion/credit", "/api/companion/conversations")
    samples = [{"request_id": i + 1, "route": routes[i % 3], "ms": 10, "status": "PASS"}
               for i in range(200)]
    load = {"requests": 200, "concurrency": 10, "p95_budget_ms": 2000, "status": "PASS",
            "statuses": {"PASS": 200}, "samples": samples,
            "routes": {route: {"requests": count, "errors": 0, "p50_ms": 10, "p95_ms": 10,
                               "p99_ms": 10} for route, count in zip(routes, [67, 67, 66],
                                                                   strict=True)}}
    contracts = {**meta, "expected_cases": 34, "failures": {}, "real_platform_acceptance": False,
                 "cases": [{"case_id": name, "status": "PASS", "observations": [{"unit": True}]}
                           for name in sorted(report.EXPECTED_IDS)], "load": load}
    return report, {"core": core, "contracts": contracts}


def test_skipped_jobs_do_not_appear_as_passes(evidence):
    report, data = evidence
    result = report.validate(data, REVISION, {"java", "pii"})
    assert result["automated_checks_passed"] and not result["business_acceptance"]
    assert result["skipped_by_path_filter"] == ["java", "pii"]
    assert set(result["checks"]) == {"companion_passed", "contracts_passed", "load"}
    assert result["checks"]["companion_passed"] == 46
    assert result["checks"]["contracts_passed"] == 34
    assert result["checks"]["load"]["requests"] == 200
    for skipped in (set(), {"java"}, {"pii"}, {"java", "pii", "core"}):
        with pytest.raises(ValueError):
            report.validate(data, REVISION, skipped)


@pytest.mark.parametrize("fault", [
    "mixed_revision", "wrong_inputs", "missing_case", "duplicate_case", "unknown_case",
    "blocked", "no_observation", "false_total", "duplicate_core", "missing_control",
    "runtime_leak", "cleanup", "platform_claim", "review_claim", "wrong_load",
    "missing_sample", "duplicate_sample", "http_failure", "bad_latency", "wrong_route",
    "fake_percentile", "over_budget",
])
def test_reject_failed_incomplete_or_mixed_evidence(evidence, fault):
    report, data = evidence
    core, contracts = data["core"], data["contracts"]
    cases, load = contracts["cases"], contracts["load"]
    sample = load["samples"][1]
    if fault == "mixed_revision":
        core["source_commit"] = "b" * 40
    elif fault == "wrong_inputs":
        contracts["input_sha256"] = {}
    elif fault == "missing_case":
        cases.pop()
    elif fault == "duplicate_case":
        cases[1] = cases[0]
    elif fault == "unknown_case":
        cases[0]["case_id"] = "retired"
    elif fault == "blocked":
        cases[0]["status"] = "BLOCKED"
    elif fault == "no_observation":
        cases[0]["observations"] = [{}]
    elif fault == "false_total":
        core["totals"]["passed"] += 1
    elif fault == "duplicate_core":
        core["cases"][2] = core["cases"][1]
    elif fault == "missing_control":
        core["cases"][0]["evidence"]["channels"]["private_auth"]["candidate_lines"] = 0
    elif fault == "runtime_leak":
        core["cases"][0]["evidence"]["channels"]["application_log"]["candidate_lines"] = 1
    elif fault == "cleanup":
        contracts["failures"]["cleanup"] = "ValueError"
    elif fault == "platform_claim":
        contracts["real_platform_acceptance"] = True
    elif fault == "review_claim":
        core["independent_human_review"] = True
    elif fault == "wrong_load":
        load["concurrency"] = 1
    elif fault == "missing_sample":
        load["samples"].pop()
    elif fault == "duplicate_sample":
        sample["request_id"] = 1
    elif fault == "http_failure":
        sample["status"] = "http_404"
    elif fault == "bad_latency":
        sample["ms"] = float("nan")
    elif fault == "wrong_route":
        sample["route"] = "/retired"
    elif fault == "fake_percentile":
        load["routes"][sample["route"]]["p95_ms"] = 0
    elif fault == "over_budget":
        for item in load["samples"]:
            item["ms"] = 2001
        for metrics in load["routes"].values():
            metrics.update(p50_ms=2001, p95_ms=2001, p99_ms=2001)
    with pytest.raises(ValueError):
        report.validate(data, REVISION, {"java", "pii"})


@pytest.mark.parametrize("dirty", [True, None, "false", 0])
def test_pii_baseline_requires_clean_source(evidence, dirty):
    report, data = evidence
    data["pii"] = {"source_revision": REVISION, "executed_at_utc": STAMP,
                   "working_tree_dirty": dirty}
    with pytest.raises(ValueError, match="clean checkout"):
        report.validate(data, REVISION, {"java"})


def test_cli_rejects_stale_skipped_input_and_protects_existing_reports(
        evidence, tmp_path, monkeypatch, capsys):
    report, data = evidence
    monkeypatch.setattr(report, "ROOT", tmp_path)
    monkeypatch.setattr(report.subprocess, "check_output", lambda *a, **k: REVISION)
    output = tmp_path / "qa-private/result.json"
    for key, doc in data.items():
        (tmp_path / report.FILES[key]).write_text(json.dumps(doc), encoding="utf-8")
    (tmp_path / report.FILES["java"]).write_text("PRIVATE-INPUT")
    args = ["--input-dir", str(tmp_path), "--output", str(output),
            "--java", "skipped", "--pii", "skipped"]
    assert report.main(args) == 1
    assert not output.exists()
    output.parent.mkdir()
    output.write_text("original")
    with pytest.raises(SystemExit):
        report.main(args)
    assert output.read_text() == "original"
    assert "PRIVATE-" not in capsys.readouterr().err


def test_workflow_keeps_current_checks_blocking_and_s3_manual():
    workflows = ROOT / ".github/workflows"
    deploy = yaml.safe_load((workflows / "deploy-test.yml").read_text(encoding="utf-8"))
    ci = yaml.safe_load((workflows / "ci.yml").read_text(encoding="utf-8"))
    stages = deploy["jobs"]["deploy"]["steps"] + ci["jobs"]["companion-delivery"]["steps"]
    runs = [step for step in stages if "run" in step]
    blocking = ("run_companion_regression", "run_companion_contracts", "report_companion_delivery")
    for name in blocking:
        step, = [step for step in runs if name + ".py" in step["run"]]
        assert not step.get("continue-on-error") and "if" not in step
    s3, = [step for step in runs if "run_s3_stack.py" in step["run"]]
    assert "github.event_name == 'workflow_dispatch'" in s3["if"]
    for retired in ("run_w3_load", "run_w3_api_regression", "run_existing_api_regression",
                    "run_us25_security", "report_w3_delivery"):
        assert not any(retired + ".py" in step["run"] for step in runs)
        assert (ROOT / f"scripts/qa/{retired}.py").is_file()
    quality = ci["jobs"]["quality"]
    assert "companion-delivery" in quality["needs"]
    assert "companion-delivery" in quality["steps"][0]["run"]
