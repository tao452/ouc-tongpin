"""Verify current, same-commit CI artifacts. Never claim human or platform acceptance."""

import argparse
import hashlib
import json
import math
import re
import subprocess
import sys
from datetime import UTC, datetime
from pathlib import Path

from quality_evidence import (
    ROOT,
    STACK_INPUTS,
    EvidenceError,
    require,
    source_hash,
    validate_java,
    validate_pii,
)
from run_companion_contracts import (
    BUDGET_MS,
    EXPECTED_IDS,
    REQUESTS,
    WORKERS,
    cases_passed,
    load,
    private_json,
)
from run_companion_regression import EXPECTED_CASES

FILES = {"core": "companion-regression.json", "contracts": "companion-contracts.json",
         "java": "regression-java.json", "pii": "pii-baseline.json"}


def verify_load(report):
    require(report["status"] == "PASS" and report["requests"] == REQUESTS
            and report["concurrency"] == WORKERS and report["p95_budget_ms"] == BUDGET_MS
            and report["statuses"] == {"PASS": REQUESTS}, "Unexpected workload or failures")
    samples = report["samples"]
    require(len(samples) == REQUESTS, "Incomplete load samples")
    groups = {route: [] for route in load.ROUTES}
    for i, sample in enumerate(samples):
        ms = sample["ms"]
        route = load.ROUTES[i % len(load.ROUTES)]
        require(type(sample["request_id"]) is int and sample["request_id"] == i + 1
                and sample["route"] == route and sample["status"] == "PASS"
                and type(ms) in (int, float) and math.isfinite(ms) and ms >= 0,
                "Invalid, misplaced or failed load sample")
        groups[route].append(ms)
    routes = {path: {"requests": len(times), "errors": 0,
                     **{f"p{p}_ms": load.percentile(times, p) for p in (50, 95, 99)}}
              for path, times in groups.items()}
    require(report["routes"] == routes and all(row["p95_ms"] <= BUDGET_MS
                                               for row in routes.values()),
            "Inconsistent route metrics or latency over budget")
    return {"requests": len(samples), "concurrency": WORKERS, "routes": routes,
            "p95_budget_ms": BUDGET_MS}


def validate(reports, revision, skipped):
    require(bool(re.fullmatch("[a-f0-9]{40}", revision)), "Invalid revision")
    require(skipped <= {"java", "pii"} and reports.keys() == FILES.keys() - skipped,
            "Missing or unexpected evidence")
    for report in reports.values():
        require({report[k] for k in ("source_commit", "source_revision") if k in report}
                == {revision}, "Mixed or stale source revisions")
        when = report.get("executed_at_utc") or report.get("completed_at")
        require(datetime.fromisoformat(when).tzinfo is not None, "Missing execution timestamp")
    core, contracts = reports["core"], reports["contracts"]
    hashes = {name: source_hash(revision, name) for name in STACK_INPUTS}
    require(core["input_sha256"] == contracts["input_sha256"] == hashes,
            "Stack checks do not match the source revision")
    rows = core["cases"]
    require(core["status"] == "PASS" and core["model_accuracy_evaluated"] is False
            and core["independent_human_review"] is False
            and len(rows) == len({row["case"] for row in rows})
            == core["expected_cases"] == EXPECTED_CASES
            and all(row["result"] == "PASS" and "evidence" in row for row in rows)
            and core["totals"] == {"passed": len(rows), "failed": 0},
            "Incomplete or failed companion checks")
    privacy, = [r["evidence"] for r in rows if r["case"].startswith("M6-07 ")]
    require(privacy["private_positive_control_matched"] is True
            and privacy["private_canary_leaks"] == 0 and privacy["raw_material_retained"] is False
            and privacy["channels"]["private_auth"]["candidate_lines"] > 0
            and all(privacy["channels"][name]["candidate_lines"] == 0
                    for name in ("public_responses", "application_log")),
            "Runtime privacy controls failed")
    require(contracts["status"] == "PASS" and contracts["failures"] == {}
            and contracts["real_platform_acceptance"] is False
            and contracts["expected_cases"] == len(EXPECTED_IDS)
            and cases_passed(contracts["cases"]), "Incomplete or failed contract checks")
    checks = {"companion_passed": len(rows), "contracts_passed": len(contracts["cases"]),
              "load": verify_load(contracts["load"])}
    if "java" in reports:
        checks.update(validate_java(reports["java"]))
    if "pii" in reports:
        require(reports["pii"].get("working_tree_dirty") is False,
                "PII evidence requires a clean checkout")
        checks.update(validate_pii(reports["pii"], revision))
    return {"source_revision": revision, "automated_checks_passed": True,
            "business_acceptance": False, "skipped_by_path_filter": sorted(skipped),
            "checks": checks, "scope": "Disposable CI with synthetic identities and AI fixture",
            "excluded": ["real WeChat and university login", "model accuracy", "human review",
                         "production capacity", "manual S3 rollout"]}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input-dir", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    for job in ("java", "pii"):
        parser.add_argument("--" + job, choices=["success", "skipped"], default="success")
    args = parser.parse_args(argv)
    skipped = {job for job in ("java", "pii") if getattr(args, job) == "skipped"}
    output = args.output.resolve()
    if (not output.is_relative_to((ROOT / "qa-private").resolve())
            or output.suffix != ".json" or output.exists()):
        parser.error("Use a new JSON output under qa-private")
    try:
        revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT,
                                           text=True).strip()
        reports, digests = {}, {}
        for key, filename in FILES.items():
            path = args.input_dir / filename
            if key in skipped:
                require(not path.exists(), "Skipped job supplied stale evidence")
                continue
            require(0 < path.stat().st_size <= 8 * 1024 * 1024, "Invalid evidence size")
            content = path.read_bytes()
            reports[key] = json.loads(content)
            digests[key] = hashlib.sha256(content).hexdigest()
        result = validate(reports, revision, skipped)
        result.update(evidence_sha256=digests, generated_at_utc=datetime.now(UTC).isoformat())
        private_json(output, result)
    except EvidenceError as error:
        print(f"Companion delivery rejected. {error}", file=sys.stderr)
        return 1
    except (OSError, ValueError, TypeError, KeyError, AttributeError, OverflowError,
            subprocess.SubprocessError):
        print("Companion delivery rejected. Missing or malformed evidence.", file=sys.stderr)
        return 1
    print(json.dumps(result["checks"]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
