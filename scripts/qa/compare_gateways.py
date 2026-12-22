"""Paired diagnostic only. Switch the disposable runner's gateway, keeping JVM/DB warm."""

import json
import os
import subprocess
import time
from pathlib import Path

from capacity_fixture import fixture
from chat_capacity import stage, workers
from regression_stack import Stack
from s3_support import PRIVATE, private_json

BASE = "bb88c3c910ac9277c74745909a7a4ec8bd25fca3"
# Every original-config window is followed by a minute of pooled traffic so
# the previous round's short-lived connections have time to drain.
CASES = (("mixed", 1200), ("mixed", 1650), ("chat", 1600))


def swap(source):
    subprocess.run(
        [*Stack.command, "exec", "-T", "web", "sh", "-ec",
         "cat > /etc/nginx/conf.d/default.conf && nginx -t && nginx -s reload"],
        input=source, timeout=15, check=True, capture_output=True)
    time.sleep(2)


def main():
    report = {"run": os.environ["GITHUB_RUN_ID"], "source_commit": os.environ["GITHUB_SHA"],
              "base": BASE, "cpus": os.cpu_count(), "stages": [], "status": "INCOMPLETE"}
    output = PRIVATE / "gateway-comparison.json"
    original = subprocess.check_output(["git", "show", BASE + ":infra/nginx.conf"])
    candidate = Path("infra/nginx.conf").read_bytes()
    with fixture() as actors:
        # This comparison never changes the source tree or a shared server.
        current = Stack().execute("exec", "-T", "web", "cat", "/etc/nginx/conf.d/default.conf")
        if current != candidate.decode().strip() or original == candidate:
            raise RuntimeError("Unexpected web image")

        def measure(name, scenario, count, duration):
            with workers() as schedule:
                row = stage(actors, count, duration, name, schedule, scenario)
            row["scenario"] = scenario
            counts = Stack().execute("exec", "-T", "web", "cat", "/proc/net/sockstat")
            tcp = next(line.split() for line in counts.splitlines() if line.startswith("TCP:"))
            row["end_time_wait"] = int(tcp[tcp.index("tw") + 1])
            print(json.dumps(row))
            report["stages"].append(row)
            private_json(output, report)
            return row

        if not measure("warmup", "mixed", 100, 30)["passed"]:
            raise RuntimeError("Gateway comparison warmup failed")
        for scenario, users in CASES:
            try:
                swap(original)
                measure("original", scenario, users, 60)
            finally:
                swap(candidate)
            measure("pooled", scenario, users, 60)
        if not measure("recovery", "mixed", 20, 10)["passed"]:
            raise RuntimeError("Gateway recovery failed")
    report.update(status="COMPLETE", cleanup_verified=True)
    private_json(output, report)


if __name__ == "__main__":
    main()
