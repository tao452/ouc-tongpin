"""Shared checks for the synthetic PII corpus and actual Java catalogue evidence."""

import hashlib
import subprocess
from functools import cache
from pathlib import Path

from pii_baseline import load_corpus

ROOT = Path(__file__).resolve().parents[2]
STACK_INPUTS = (
    "packages/contract/openapi.yaml", "scripts/local/acceptance.py",
    "scripts/ci/ai-provider-fixture.py", "scripts/deploy/load.py", "scripts/deploy/s3_support.py",
    *(f"scripts/qa/{name}.py" for name in (
        "run_companion_regression", "companion_week8", "us25_privacy_runtime", "pii_scan",
        "run_companion_contracts", "companion_identity", "regression_http", "regression_stack",
        "w3_api_auth", "regression_match", "regression_moderation", "quality_evidence")),
)


def stack_hashes():
    return {name: hashlib.sha256((ROOT / name).read_bytes()).hexdigest() for name in STACK_INPUTS}


@cache
def source_hash(revision, name):
    raw = subprocess.check_output(
        ["git", "show", f"{revision}:{name}"], cwd=ROOT, stderr=subprocess.DEVNULL
    )
    return hashlib.sha256(raw).hexdigest()


class EvidenceError(ValueError):
    """A fixed local diagnostic, safe to print without exposing report contents."""


def require(condition, message):
    if not condition:
        raise EvidenceError(message)


def validate_pii(pii, revision, digest=source_hash):
    corpus_name = "docs/qa/data/pii-baseline.v1.json"
    corpus, corpus_hash = load_corpus(ROOT / corpus_name)
    require(pii["corpus_sha256"] == corpus_hash == digest(revision, corpus_name),
            "PII corpus does not match the source revision")
    pii_files = {f"scripts/qa/{name}.py" for name in
                 ("pii_scan", "pii_baseline", "run_pii_baseline")}
    require(pii["code_sha256"] == {name: digest(revision, name) for name in pii_files},
            "PII code hashes do not match the source revision")
    expected_rows = {row["id"]: row for row in corpus["cases"]}
    require(len(pii["results"]) == len(expected_rows) == 62, "Incomplete PII baseline")
    require(len({row["case_id"] for row in pii["results"]}) == 62, "Duplicate PII case")
    for row in pii["results"]:
        expected_row = expected_rows[row["case_id"]]
        require(row["kind"] == expected_row["kind"]
                and row["channel"] == expected_row["channel"]
                and sorted(row["observed_rules"]) == sorted(expected_row["expected_rules"])
                and row["expected_rules"] == row["observed_rules"]
                and row["expectation_matches"] is True, "PII expectation mismatch")
    require(pii["baseline_passed"] is True and pii["expectations_matched"] == 62
            and pii["cases_total"] == 62 and pii["mismatched_case_ids"] == []
            and pii["production_acceptance"] is False, "Invalid PII acceptance claim")
    return {"pii_expectations_matched": len(expected_rows),
            "pii_documented_gaps": sum(row["kind"] == "out_of_scope"
                                       for row in corpus["cases"])}


def validate_java(java):
    totals = java["java_test_totals"]
    require(type(totals["tests"]) is int and totals["tests"] >= 7
            and all(type(totals[key]) is int and totals[key] == 0
                    for key in ("failures", "errors", "skipped")), "Java tests incomplete")
    privacy = java["catalogue_results"]
    require(len(privacy) == 7 and {row["case_id"] for row in privacy}
            == {f"S1-{n:03}" for n in range(69, 76)}, "Incomplete privacy JUnit cases")
    require(all(row["status"] == "PASS" and row.get("observations") for row in privacy),
            "Privacy JUnit cases failed or lack observations")
    return {"java_tests": totals["tests"], "privacy_junit_passed": len(privacy)}
