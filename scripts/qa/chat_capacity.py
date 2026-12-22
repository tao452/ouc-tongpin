"""Manual, single-runner #37 benchmark. One chat screen per synthetic participant."""

import http.client
import json
import math
import os
import subprocess
import threading
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import UTC, datetime
from pathlib import Path

PERIOD = 5
LIMIT = 6400
WORKERS = 128
BUDGET_MS = 2000
CLOCK = time.perf_counter


class Client:
    """Direct HTTP/1.1 to the disposable web container, no proxies, retries or redirects."""

    def __init__(self):
        self.connection = http.client.HTTPConnection("127.0.0.1", 8080, timeout=3)
        self.calls = 0

    def get(self, path, token):
        self.calls += 1
        self.connection.request("GET", path, headers={"Authorization": "Bearer " + token})
        with self.connection.getresponse() as response:
            if response.status != 200:
                raise ValueError("http_" + str(response.status))
            raw = response.read(65537)
            if len(raw) > 65536:
                raise ValueError("size")
            body = json.loads(raw)
            if not isinstance(body, dict) or body.get("code") != 0:
                raise ValueError("envelope")
            return body["data"]


def refresh(client, actor, first):
    # Mirrors apps/miniprogram/pages/chat/index.js refresh(): detail, then cursor.
    path = f"/api/companion/conversations/{actor.conversation}"
    info = client.get(path, actor.token)
    peer = info.get("counterpart") if isinstance(info, dict) else None
    if (not isinstance(peer, dict) or info.get("id") != actor.conversation
            or peer.get("userId") != actor.peer or peer.get("verified") is not True
            or peer.get("credit", {}).get("score") != 80
            or not isinstance(info.get("topics"), list)):
        raise ValueError("detail")
    rows = client.get(f"{path}/messages?after={0 if first else actor.last}", actor.token)
    if first:
        if (not isinstance(rows, list) or len(rows) != 1 or not isinstance(rows[0], dict)
                or rows[0].get("id") != actor.last
                or rows[0].get("mine") is not (actor.uid < actor.peer)
                or not rows[0].get("content")):
            raise ValueError("history")
    elif rows != []:
        raise ValueError("cursor")


def quantile(values, p):
    if not values:
        return None
    return round(sorted(values)[math.ceil(len(values) * p / 100) - 1], 3)


def summarize(results, users, seconds, phase, elapsed):
    # Each sample is a whole refresh, including dispatch delay. No skipped tick may pass.
    expected = users * (seconds // PERIOD)
    errors = Counter(row[0] for row in results if row[0] != "ok")
    times = [row[1] for row in results if row[0] == "ok"]
    requests = sum(row[3] for row in results)
    p95 = quantile(times, 95)
    lag = quantile([row[2] for row in results], 95)
    passed = (len(times) == expected and len(results) == expected and requests == expected * 2
              and p95 <= BUDGET_MS and lag <= 100)
    return {
        "phase": phase, "users": users, "seconds": seconds, "elapsed_s": round(elapsed, 3),
        "scheduled": expected, "completed": len(times), "missed": expected - len(results),
        "errors": dict(errors), "requests": requests, "rps": round(requests / elapsed, 2),
        "p50_ms": quantile(times, 50), "p95_ms": p95, "p99_ms": quantile(times, 99),
        "dispatch_p95_ms": lag, "passed": passed,
    }


@contextmanager
def workers():
    local = threading.local()
    clients = []
    slots = threading.BoundedSemaphore(WORKERS)
    active = set()
    lock = threading.Lock()

    def task(actor, first, due):
        started = CLOCK()
        try:
            if not hasattr(local, "client"):
                local.client = Client()
                clients.append(local.client)
            client = local.client
            before = client.calls
            status = "ok"
            try:
                refresh(client, actor, first)
            except (OSError, http.client.HTTPException, ValueError, KeyError, TypeError,
                    AttributeError) as exc:
                client.connection.close()
                # Avoid logging bodies, headers, exception messages and participant identifiers.
                status = type(exc).__name__
                if type(exc) is ValueError and str(exc).startswith("http_"):
                    status = str(exc)
            return status, (CLOCK() - due) * 1000, (started - due) * 1000, client.calls - before
        finally:
            with lock:
                active.remove(actor.uid)
            slots.release()

    with ThreadPoolExecutor(max_workers=WORKERS) as pool:
        def schedule(actor, first, due):
            with lock:
                if actor.uid in active or not slots.acquire(blocking=False):
                    return None
                active.add(actor.uid)
            return pool.submit(task, actor, first, due)

        try:
            yield schedule
        finally:
            pool.shutdown(wait=True)
            for client in clients:
                client.connection.close()


def resource_sample():
    # One point-in-time sample during each stage, not a peak.
    metrics = {}
    rows = subprocess.check_output(
        ["docker", "stats", "--no-stream", "--format",
         "{{.Name}} {{.CPUPerc}} {{.MemUsage}}"], text=True, timeout=12)
    for row in rows.splitlines():
        name, cpu, mem, *_ = row.split()
        for service in ("api", "web", "mysql", "redis"):
            if name.endswith(f"-{service}-1"):
                metrics[service] = {"cpu_pct": float(cpu.rstrip("%")), "memory": mem}
    return metrics


def stage(actors, users, seconds, phase, schedule):
    if users not in range(2, LIMIT + 1, 2) or not 0 < seconds <= 60 or seconds % PERIOD:
        raise ValueError("Invalid stage")
    planned = users * (seconds // PERIOD)
    futures = []
    start = CLOCK()
    cpu_start = time.process_time()
    sample = None
    with ThreadPoolExecutor(max_workers=1) as monitor:
        for index in range(planned):
            due = start + index * PERIOD / users
            delay = due - CLOCK()
            if delay > 0:
                time.sleep(delay)
            if sample is None and index >= planned // 2:
                sample = monitor.submit(resource_sample)
            # Never build an unbounded queue or replay missed polls in a burst.
            if CLOCK() - due < 0.1:
                future = schedule(actors[index % users], index < users, due)
                if future is not None:
                    futures.append(future)
            if index + 1 - len(futures) >= max(10, users // 10):
                break
        results = [f.result() for f in futures]
        if len(futures) == planned:
            time.sleep(max(0, start + seconds - CLOCK()))
        elapsed = CLOCK() - start
        row = summarize(results, users, seconds, phase, elapsed)
        row["generator_cpu_pct"] = round(100 * (time.process_time() - cpu_start) / elapsed, 1)
        row["resource_sample"] = sample.result() if sample else {}
        return row


def explore(measure):
    """Search on a 50-seat grid. A short pass alone is never a confirmed result."""
    low, high = 0, None
    for count in (50, 100, 200, 400, 800, 1600, 3200, LIMIT):
        if not measure(count, 15, "ramp")["passed"]:
            high = count
            break
        low = count
    while high is not None and high - low > 50:
        mid = ((low + high) // 100) * 50
        if measure(mid, 15, "refine")["passed"]:
            low = mid
        else:
            high = mid
    # With a variable shared runner, step down if a short peak does not hold up.
    for _ in range(3):
        if not low:
            break
        if all(measure(low, 60, "confirm")["passed"] for _trial in range(2)):
            return {"confirmed_users": low, "first_failed_users": high}
        high = low
        low = max(0, low - max(50, (low // 500) * 50))
    return {"confirmed_users": 0, "first_failed_users": high}


def main():
    from capacity_fixture import fixture
    from s3_support import PRIVATE, private_json

    report = {
        "at": datetime.now(UTC).isoformat(), "source_commit": os.environ["GITHUB_SHA"],
        "run": os.environ["GITHUB_RUN_ID"], "attempt": os.environ["GITHUB_RUN_ATTEMPT"],
        "cpus": os.cpu_count(), "memory_mib": int(
            Path("/proc/meminfo").read_text().splitlines()[0].split()[1]) // 1024,
        "scope": "Single disposable host, synthetic one-pair chat reads, no sends or provider",
        "period_s": PERIOD, "limit": LIMIT, "max_in_flight": WORKERS,
        "refresh_p95_budget_ms": BUDGET_MS, "stages": [], "status": "INCOMPLETE",
    }
    output = PRIVATE / "chat-capacity.json"
    with fixture() as actors, workers() as schedule:
        probe = Client()
        try:
            for actor in (actors[0], actors[1], actors[-1]):
                refresh(probe, actor, True)
                refresh(probe, actor, False)
        finally:
            probe.connection.close()

        def measure(users, seconds, phase):
            row = stage(actors, users, seconds, phase, schedule)
            print(json.dumps(row))
            report["stages"].append(row)
            private_json(output, report)
            return row

        if not measure(20, 15, "warmup")["passed"]:
            raise RuntimeError("Warmup failed")
        result = explore(measure)
        recovery = measure(20, 10, "recovery")
    if not result["confirmed_users"] or not recovery["passed"]:
        raise RuntimeError("No confirmed stage or recovery failed")
    report.update(result, status="COMPLETE", cleanup_verified=True)
    private_json(output, report)
    print(json.dumps(result))
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf8") as summary:
        print("### #37 · 单机模拟聊天页停留，每人每 5 秒串行读取两次", file=summary)
        print(f"连续两轮各 60 秒通过 **{result['confirmed_users']} 人**。"
              "每人一段会话，不含发消息、登录、匹配、真实网络和 AI 服务。", file=summary)
        print("\n|阶段|人数|计划刷新|完成|未发|刷新 p95 (ms)|通过|", file=summary)
        print("|---|---:|---:|---:|---:|---:|---|", file=summary)
        for s in report["stages"]:
            print("|{phase}|{users}|{scheduled}|{completed}|{missed}|{p95_ms}|{passed}|"
                  .format(**s), file=summary)


if __name__ == "__main__":
    main()
