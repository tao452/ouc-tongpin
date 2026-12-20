"""Current HTTP, identity, database and read-only load gate for the disposable CI stack."""

import argparse
import json
import subprocess
import sys
from datetime import UTC, datetime, timedelta
from pathlib import Path
from types import SimpleNamespace

import companion_identity
import regression_match
import regression_moderation
import w3_api_auth
from quality_evidence import stack_hashes
from regression_http import Client, Runner, expect
from regression_stack import Stack
from run_companion_regression import ROOT, acceptance, open_local, settings

sys.path.insert(0, str(ROOT / "scripts/deploy"))
import load  # noqa: E402
from s3_support import private_json  # noqa: E402

EXPECTED_IDS = {
    *(f"W3-AUTH-{n:02}" for n in range(1, 7)),
    *(f"S1-{n:03}" for n in (*range(47, 55), *range(64, 69))),
    "API-NEEDS-UTC-TIME", "API-NEEDS-BAD-TIME", "API-NEEDS-MODERATION-422",
    "API-NEEDS-NO-V1-LIST", *companion_identity.CASES,
}
REQUESTS, WORKERS, BUDGET_MS = 200, 10, 2000


def public_rows(results):
    # Do not serialize response keys, caller-controlled strings or exception messages.
    fields = {"method", "route", "http_status", "elapsed_ms", "direct_http_status",
              "gateway_http_status", "user_rows_added", "private_auth_rows_added",
              "identity_stable", "database_rows_added_on_repeat", "database_rows_added",
              "application_db_grants", "isolated_reads", "concurrent_logins", "new_accounts",
              "private_values_found", "responses"}
    return [{"case_id": row["case_id"], "status": row["status"],
             "observations": [{k: v for k, v in item.items() if k in fields}
                              for item in row["observations"]]}
            for row in results]


def cases_passed(rows):
    return (len(rows) == len(EXPECTED_IDS) and {row["case_id"] for row in rows} == EXPECTED_IDS
            and all(row["status"] == "PASS" and isinstance(row["observations"], list)
                    and any(isinstance(item, dict) and item for item in row["observations"])
                    for row in rows))


def execute(config):
    base = "http://127.0.0.1:" + str(int(config["WEB_PORT"]))
    stack, runner = Stack(), Runner(Client(base, open_request=open_local))
    accounts, failures, measurement = [], {}, None

    def created(code, user_id, token):
        accounts.append(companion_identity.Account(code, user_id, token))

    try:
        w3_api_auth.register(runner, stack, on_create=created)
        expect(len(accounts) == 2 and accounts[0].user_id != accounts[1].user_id,
               "Missing fresh mock accounts")
        companion_identity.register(runner, stack, config, accounts)
        runner.client.token = accounts[0].token
        regression_match.register(runner, stack, event_time=datetime.now(UTC) + timedelta(days=1),
                                  blocked_remark="CI_PROVIDER_BLOCK")
        regression_moderation.register(runner, stack, boundaries_only=True)
        args = SimpleNamespace(base_url=base, requests=REQUESTS, concurrency=WORKERS,
                               p95_ms=BUDGET_MS, timeout=5)
        measurement = load.run(args, identities=[actor.token for actor in accounts[:2]])
    except Exception as error:  # noqa: BLE001 - never log HTTP, account or SQL material
        failures["execution"] = type(error).__name__
    finally:
        try:
            acceptance.cleanup_users([actor.user_id for actor in accounts], stack.sql)
            if accounts:
                ids = ",".join(str(actor.user_id) for actor in accounts)
                expect(stack.sql(f"SELECT COUNT(*) FROM users WHERE id IN ({ids})") == "0",
                       "Synthetic account cleanup incomplete")
        except Exception as error:  # noqa: BLE001 - cleanup failure must block CI
            failures["cleanup"] = type(error).__name__
    rows = public_rows(runner.results)
    passed = not failures and cases_passed(rows) and measurement and measurement["status"] == "PASS"
    return {"schema_version": 1, "status": "PASS" if passed else "FAIL", "failures": failures,
            "input_sha256": stack_hashes(),
            "executed_at_utc": datetime.now(UTC).isoformat(),
            "source_commit": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT,
                                                     text=True).strip(),
            "scope": "Disposable CI, mock WeChat, synthetic student binding and CAS database flag",
            "real_platform_acceptance": False, "expected_cases": len(EXPECTED_IDS),
            "cases": rows, "load": measurement}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    output = parser.parse_args(argv).output.resolve()
    if (not output.is_relative_to((ROOT / "qa-private").resolve())
            or output.suffix != ".json" or output.exists()):
        parser.error("Use a new JSON output under qa-private")
    report = execute(settings())
    private_json(output, report)
    print(json.dumps({"status": report["status"], "cases": len(report["cases"]),
                      "failed_ids": [row["case_id"] for row in report["cases"]
                                     if row["status"] != "PASS"],
                      "failures": report["failures"],
                      "load": (report["load"] or {}).get("status")}))
    return int(report["status"] != "PASS")


if __name__ == "__main__":
    raise SystemExit(main())
