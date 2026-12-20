"""Bounded authenticated read load; no writes, provider calls, token output or external targets."""

import argparse
import json
import math
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, datetime
from pathlib import Path
from urllib.error import HTTPError

from s3_support import PRIVATE, origin, percentile, private_json, request, tokens, valid_profile

ROUTES = ("/api/companion/me", "/api/companion/credit", "/api/companion/conversations")


def valid_data(path, data):
    if path.endswith("/me"):
        return valid_profile(data)
    if path.endswith("/credit"):
        summary = data.get("summary") if isinstance(data, dict) else None
        return (isinstance(summary, dict) and type(summary.get("score")) is int
                and 0 <= summary["score"] <= 100 and isinstance(data.get("events"), list))
    return isinstance(data, list)


def validate(args):
    origin(args.base_url)
    if (not 1 <= args.requests <= 2000 or not 1 <= args.concurrency <= min(20, args.requests)
            or not math.isfinite(args.timeout) or not 0 < args.timeout <= 10
            or not math.isfinite(args.p95_ms) or not 0 < args.p95_ms <= 30000):
        raise ValueError("Use 1-2000 requests, 1-20 workers, timeout <=10s and a finite p95 budget")


def run(args, *, identities=None):
    validate(args)
    # CI can reuse its synthetic sessions in memory. Operators still supply a token file.
    if identities is None:
        identities = tokens(args.token_file)
    if not identities:
        raise ValueError("Missing authenticated session")

    def once(index):
        path = ROUTES[index % len(ROUTES)]
        started = time.perf_counter()
        status, slot = "PASS", "unmarked"
        try:
            data, slot = request(args.base_url, path, identities[index % len(identities)],
                                 args.timeout)
            if not valid_data(path, data):
                status = "invalid_contract"
        except HTTPError as exc:
            status = "http_" + str(exc.code)
            exc.close()
        except (OSError, ValueError, KeyError):
            status = "transport_or_contract"
        return {"request_id": index + 1, "route": path, "status": status, "slot": slot,
                "ms": round((time.perf_counter() - started) * 1000, 3)}

    started = time.perf_counter()
    # A successful authenticated profile is required before any concurrent workload.
    profile, _ = request(args.base_url, "/api/companion/me", identities[0], args.timeout)
    if not valid_profile(profile):
        raise ValueError("Authenticated profile preflight failed")
    with ThreadPoolExecutor(max_workers=args.concurrency) as workers:
        samples = list(workers.map(once, range(args.requests)))
    duration = time.perf_counter() - started
    by_route = {}
    for route in ROUTES:
        group = [sample for sample in samples if sample["route"] == route]
        if group:
            times = [sample["ms"] for sample in group]
            by_route[route] = {
                "requests": len(group), "errors": sum(s["status"] != "PASS" for s in group),
                **{f"p{p}_ms": percentile(times, p) for p in (50, 95, 99)},
            }
    passed = (all(sample["status"] == "PASS" for sample in samples)
              and all(group["p95_ms"] <= args.p95_ms for group in by_route.values()))
    return {
        "status": "PASS" if passed else "FAIL", "at": datetime.now(UTC).isoformat(),
        "scope": "bounded authenticated reads; excludes writes and real AI latency",
        "requests": args.requests, "concurrency": args.concurrency, "duration_seconds": duration,
        "requests_per_second": args.requests / duration, "p95_budget_ms": args.p95_ms,
        "routes": by_route, "statuses": dict(Counter(s["status"] for s in samples)),
        "slots": dict(Counter(s["slot"] for s in samples)), "samples": samples,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--token-file", type=Path, required=True)
    parser.add_argument("--requests", type=int, default=200)
    parser.add_argument("--concurrency", type=int, default=5)
    parser.add_argument("--timeout", type=float, default=5)
    parser.add_argument("--p95-ms", type=float, default=2000)
    parser.add_argument("--output", type=Path, default=PRIVATE / "s3-load.json")
    args = parser.parse_args(argv)
    try:
        report = run(args)
        private_json(args.output, report)
        print(json.dumps({k: report[k] for k in ("status", "requests", "concurrency", "routes")}))
        return 0 if report["status"] == "PASS" else 1
    except (OSError, ValueError, KeyError, HTTPError):
        print("Load preflight failed; check parameters, token, target and private output path.")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
