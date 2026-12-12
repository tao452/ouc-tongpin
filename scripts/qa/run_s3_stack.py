"""S3 real MySQL/API/Nginx release exercise in the disposable synthetic CI environment."""

import argparse
import concurrent.futures
import io
import json
import os
import subprocess
import sys
import tarfile
import time
import traceback
import uuid
from datetime import UTC, datetime
from pathlib import Path
from types import SimpleNamespace

from run_companion_regression import ADMIN, ROOT, Transport, acceptance, settings, sign

sys.path.insert(0, str(ROOT / "scripts/deploy"))
import load  # noqa: E402
import rollout  # noqa: E402
from s3_support import PRIVATE, private_json, request  # noqa: E402

# Frozen develop parent before S3. The actual source SHA is recorded in the release evidence.
BASELINE = "f843ec4"


class CheckFailure(AssertionError):
    """Only fixed local labels and HTTP path/status metadata, never response bodies."""


def need(condition, label):
    if not condition:
        raise CheckFailure(label)


def baseline_image(release):
    revision = release.command("git", "rev-parse", BASELINE + "^{commit}")
    archive = subprocess.run(
        ["git", "archive", revision, "services/api-server"], cwd=ROOT, check=True,
        capture_output=True, timeout=30).stdout
    directory = PRIVATE / "s3-baseline"
    directory.mkdir(parents=True, exist_ok=True)
    with tarfile.open(fileobj=io.BytesIO(archive)) as bundle:
        for member in bundle:
            path = (directory / member.name).resolve()
            if (not path.is_relative_to(directory.resolve())
                    or not (member.isfile() or member.isdir())):
                raise ValueError("Unexpected baseline archive entry")
            if member.isdir():
                path.mkdir(parents=True, exist_ok=True)
            else:
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(bundle.extractfile(member).read())
    release.command("docker", "build", "--quiet", "-t", "ouc-s3-baseline:ci",
                    str(directory / "services/api-server"))
    return release.image("ouc-s3-baseline:ci"), revision


def browser_evidence(base, admin_token):
    """Automated browser reproduction, explicitly not an independent human signoff."""
    from playwright.sync_api import sync_playwright

    destination = PRIVATE / "s3-browser"
    destination.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch()
        page = browser.new_page(viewport={"width": 1440, "height": 1050})
        page.goto(base)
        page.get_by_placeholder("输入已授权管理员的登录令牌").fill(admin_token)
        page.get_by_role("button", name="进入运营后台").click()
        page.get_by_role("button", name="危机预警", exact=False).click()
        page.get_by_role("heading", name="危机预警 · 人工复核").wait_for()
        page.get_by_role("button", name="查看并复核").first.wait_for()
        page.screenshot(path=str(destination / "01-queue.png"), full_page=True)
        page.get_by_role("button", name="查看并复核").first.click()
        page.get_by_label("复核说明", exact=False).fill("自动化合成演示：开始核对，无真实用户")
        page.get_by_role("button", name="提交复核记录").click()
        page.locator(".crisis-filters select").first.select_option("IN_REVIEW")
        page.get_by_role("button", name="查看并复核").first.click()
        page.get_by_label("复核说明", exact=False).fill(
            "自动化合成演示：完成核对，不代表人工独立复核")
        page.screenshot(path=str(destination / "02-review.png"), full_page=True)
        page.get_by_role("button", name="提交复核记录").click()
        page.locator(".crisis-filters select").first.select_option("RESOLVED")
        page.get_by_role("button", name="查看并复核").first.click()
        page.get_by_role("heading", name="查看与处置记录").wait_for()
        page.screenshot(path=str(destination / "03-resolved.png"), full_page=True)
        browser.close()
    return {"screenshots": 3, "automated_browser": True, "independent_human_review": False}


def run(args):
    config = settings()  # Refuses shared/real-model environments.
    from regression_stack import Stack
    stack, transport = Stack(), Transport(args.base_url)
    report = {"status": "FAIL", "source_commit": subprocess.check_output(
        ["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
        "at": datetime.now(UTC).isoformat(), "independent_human_review": False,
        "environment": "disposable MySQL8/Redis7/Java17/Nginx; synthetic AI provider", "cases": []}
    users, admin_created = [], False
    release = None

    def checked(name, operation):
        evidence = operation()
        report["cases"].append({"name": name, "status": "PASS", "evidence": evidence})

    try:
        need(stack.sql(f"SELECT COUNT(*) FROM users WHERE id={ADMIN}") == "0", "reserved admin")
        stack.sql(f"INSERT INTO users(id,nickname,deleted) VALUES({ADMIN},'S3 synthetic admin',0)")
        admin_created = True
        admin_token = sign(config["JWT_SECRET"], ADMIN)
        for _ in range(2):
            account = transport.ok("/api/auth/login", "POST", {"code": "s3-" + uuid.uuid4().hex})
            uid = int(account["userId"])
            users.append(uid)
            stack.sql(f"UPDATE auth SET student_no='S3-SYNTHETIC-{uid}' WHERE user_id={uid}")
        actor, peer = users
        token = sign(config["JWT_SECRET"], actor)
        peer_token = sign(config["JWT_SECRET"], peer)

        def send(path, data, method="POST", who=token, status=200):
            code, body = transport.request(path, method, data, who)
            need(code == status, f"{path}: expected {status}, received {code}")
            return body

        def list_alerts():
            return transport.ok("/api/admin/crisis", token=admin_token)

        # Keep the actual API pipeline, database rollback and provider protocol in these checks.
        risky = "今晚我想自杀CI_PROVIDER_BLOCK"
        status_body = {"group": "MOOD", "mood": "有点累", "text": risky}
        def blocked_concurrency():
            with concurrent.futures.ThreadPoolExecutor(max_workers=14) as pool:
                results = list(pool.map(lambda _: transport.request(
                    "/api/companion/status", "PUT", status_body, token)[0], range(14)))
            need(results == [422] * 14, f"risk concurrent rejection: HTTP {results}")
            rows = list_alerts()
            need(len(rows) == 1 and rows[0]["level"] == 3
                 and rows[0]["occurrences"] == 14, "single persistent alert")
            need(stack.sql(f"SELECT COUNT(*) FROM user_status WHERE user_id={actor}") == "0",
                 "business rollback")
            need(stack.sql(f"SELECT body_cipher FROM crisis_alert WHERE actor_id={actor}")
                 .find("自杀") < 0, "encrypted evidence")
            return {"concurrency": 14, "http": 422, "alerts": 1, "occurrences": 14}
        checked("Crisis alert survives 14 concurrent rejected business writes", blocked_concurrency)

        def other_sources():
            profile = {"nickname": "S3合成同学", "bio": risky, "avatarUrl": "",
                       "interestTags": [], "skillTags": [], "tabooTags": [], "wantTags": []}
            send("/api/user/profile", profile, "PUT", status=422)
            send("/api/match/needs", {"scene": "自习", "time": "2031-01-01T10:00:00",
                 "location": {"address": "合成地点"}, "skillTags": [], "remark": risky}, status=422)
            send("/api/match/applications", {"source": "PROFILE", "targetUserId": peer,
                 "context": risky}, status=422)
            application = send("/api/match/applications",
                               {"source": "PROFILE", "targetUserId": peer, "context": "合成邀约"})
            send(f"/api/match/applications/{application['id']}/accept", {}, who=peer_token)
            conversation = transport.ok("/api/companion/conversations", token=token)[0]["id"]
            prefix = f"/api/companion/conversations/{conversation}"
            send(prefix + "/messages", {"clientId": "s3-risk-message", "text": risky}, status=422)
            send(prefix + "/attendance", {})
            send(prefix + "/attendance", {}, who=peer_token)
            send(prefix + "/reviews", {"rating": 5, "text": risky}, status=422)
            send("/api/companion/tickets", {"type": "REPORT", "objectType": "CONVERSATION",
                 "objectId": conversation, "reason": risky}, status=422)
            sources = sorted(row["source"] for row in list_alerts())
            need(sources == sorted(["PROFILE", "NEED", "APPLICATION", "STATUS",
                                    "MESSAGE", "REVIEW", "REPORT"]), "all seven sources")
            return {"sources": sources, "all_rejected_http": 422}
        checked("All seven live content entry points create alerts", other_sources)

        alert = next(row["id"] for row in list_alerts() if row["source"] == "STATUS")
        def authorization_and_lifecycle():
            for path in ("/api/admin/crisis", f"/api/admin/crisis/{alert}"):
                need(transport.request(path, token=token)[0] == 403, "non-admin forbidden")
                need(transport.request(path)[0] == 401, "anonymous forbidden")
            detail = transport.ok(f"/api/admin/crisis/{alert}", token=admin_token)
            need(detail["text"] == risky and not detail["bodyExpired"],
                 "decrypt on authorized read")
            path = f"/api/admin/crisis/{alert}/actions"
            send(path, {"action": "CLAIM", "note": ""}, who=admin_token, status=400)
            send(path, {"action": "CLAIM", "note": "字" * 501}, who=admin_token, status=400)
            with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
                codes = list(pool.map(lambda _: transport.request(path, "POST",
                    {"action": "CLAIM", "note": "合成领取"}, admin_token)[0], range(2)))
            need(sorted(codes) == [200, 409], "atomic claim")
            send(path, {"action": "DISMISS", "note": "合成测试排除"}, who=admin_token)
            send(path, {"action": "RESOLVE", "note": "重复结案"}, who=admin_token, status=409)
            stack.sql("UPDATE crisis_alert SET body_expires_at=NOW()-INTERVAL 1 SECOND "
                      f"WHERE id={alert}")
            detail = transport.ok(f"/api/admin/crisis/{alert}", token=admin_token)
            need(detail["text"] is None and detail["bodyExpired"], "expiry without scheduler")
            return {"anonymous": 401, "non_admin": 403, "empty_long_note": 400,
                    "parallel_claim": [200, 409], "duplicate_close": 409, "expired_text": None}
        checked("Permissions, boundaries, audit and expiry", authorization_and_lifecycle)
        def grades():
            for text in ["小说台词杀了你CI_PROVIDER_BLOCK", "我想伤害自己CI_PROVIDER_BLOCK"]:
                send("/api/companion/status", {**status_body, "text": text}, "PUT", status=422)
            need({row["level"] for row in list_alerts()} == {1, 2, 3}, "three triage grades")
            return {"grades": [1, 2, 3], "manual_triage_only": True}
        checked("C1 context, C2 help and C3 near-term signals", grades)
        if args.browser:
            checked("Visible browser queue -> claim -> resolve", lambda: browser_evidence(
                args.base_url, admin_token))

        token_file = PRIVATE / "s3-operator-token.txt"
        token_file.write_text(token + "\n", encoding="utf-8")
        os.chmod(token_file, 0o600)
        cohort_file = PRIVATE / "s3-cohort-tokens.txt"
        cohort_file.write_text("\n".join(
            sign(config["JWT_SECRET"], actor, jti=f"s3-{i}") for i in range(200)) + "\n",
            encoding="utf-8")
        os.chmod(cohort_file, 0o600)
        release = rollout.Rollout(token)
        candidate_container = release.compose("ps", "-q", "api", override=False)
        candidate_image = release.command(
            "docker", "inspect", "--format", "{{.Image}}", candidate_container)
        baseline, revision = baseline_image(release)
        report["baseline_commit"] = revision
        report["candidate_image"] = candidate_image
        report["baseline_image"] = baseline
        need(baseline != candidate_image, "two genuinely different API versions")

        # Start the frozen develop API first, against the additive schema migration.
        temporary = PRIVATE / "s3-baseline-compose.json"
        private_json(temporary, {"services": {"api": {"image": baseline}}})
        release.command(*release.base, "-f", str(temporary), "up", "-d", "--no-deps",
                        "--no-build", "--wait", "--wait-timeout", "180", "api")
        state = release.init()
        state = release.stage(state, candidate_image)
        snapshot = stack.sql(f"SELECT score FROM user_credit WHERE user_id IN ({actor},{peer}) "
                             "ORDER BY user_id")
        need(snapshot == "82\n82", "known credit before release")

        for percent, concurrency in [(5, 5), (20, 10), (50, 20), (100, 20)]:
            state = release.traffic(state, percent)
            # Nginx reload is asynchronous; allow old workers to drain before measurement.
            time.sleep(1)
            measurement = load.run(SimpleNamespace(
                base_url=args.base_url, token_file=cohort_file, requests=200,
                concurrency=concurrency, timeout=5, p95_ms=2000))
            private_json(PRIVATE / f"s3-load-{percent}.json", measurement)
            need(measurement["status"] == "PASS", "bounded load contract/latency gate")
            slots = measurement["slots"]
            need(slots.get("api-canary", 0) > 0, "candidate received traffic")
            if percent < 100:
                need(slots.get("api", 0) > 0, "stable received traffic")
            else:
                need(slots == {"api-canary": 200}, "all traffic candidate")
            report["cases"].append({"name": f"Canary {percent}% and authenticated read load",
                "status": "PASS", "evidence": {k: measurement[k] for k in
                                              ("requests", "concurrency", "slots", "routes")}})
            containers = release.compose("ps", "-q").splitlines()
            report.setdefault("resource_snapshots", []).append({
                "percent": percent, "sample": release.command(
                    "docker", "stats", "--no-stream", "--format", "{{json .}}", *containers)})
        # An unhealthy candidate must not pass the traffic preflight. Stable remains live.
        state = release.traffic(state, 50)
        release.compose("stop", "api-canary")
        try:
            release.traffic(dict(state), 100)
        except ValueError:
            pass
        else:
            raise AssertionError("unhealthy candidate accepted")
        need(release.read()["percent"] == 50, "failed preflight must preserve recorded traffic")
        release.command(sys.executable, str(ROOT / "scripts/deploy/rollout.py"),
                        "rollback", "--token-file", str(token_file))
        state = release.read()
        time.sleep(1)
        for cohort_token in cohort_file.read_text().splitlines()[:40]:
            _, slot = request(args.base_url, "/api/companion/me", cohort_token)
            need(slot == "api", "rollback to stable")
        need(snapshot == stack.sql(f"SELECT score FROM user_credit "
                                   f"WHERE user_id IN ({actor},{peer}) ORDER BY user_id"),
             "release/rollback must preserve business data")
        report["cases"].append({"name": "Unhealthy candidate refused; one-command rollback",
            "status": "PASS", "evidence": {"rollback_seconds": state["last_rollback_seconds"],
            "stable_probes": 40, "credit_before_after": [82, 82], "data_destroyed": False}})
        # Restart and accept the candidate so subsequent releases can alternate slots.
        release.compose("up", "-d", "--no-deps", "--no-build", "--wait",
                        "--wait-timeout", "180", "api-canary")
        state = release.traffic(state, 100)
        state = release.accept(state)
        state = release.rollback(state)
        need(state["stable"] == "api" and state["previous"] is None, "post-accept rollback")
        report["cases"].append({"name": "Accepted release can roll back to previous image",
                                "status": "PASS", "evidence": {"stable": "api"}})
        report["status"] = "PASS"
    except Exception as exc:  # noqa: BLE001 - evidence must never contain token/SQL/provider payloads
        frames = traceback.extract_tb(exc.__traceback__)
        frame = frames[-2] if len(frames) > 1 and frames[-1].name == "need" else frames[-1]
        report["cases"].append({"name": "Run completeness", "status": "FAIL",
                                "error_type": type(exc).__name__,
                                "function": frame.name, "line": frame.lineno,
                                "check": str(exc) if isinstance(exc, CheckFailure) or (
                                    frame.name == "ok" and Path(frame.filename).name
                                    == "run_companion_regression.py") else None})
    finally:
        try:
            if users:
                ids = ",".join(map(str, users))
                stack.sql(f"DELETE FROM crisis_alert WHERE actor_id IN ({ids})")
                acceptance.USERS[:] = users
                acceptance.configure(transport.request, transport.ok, stack.sql)
                acceptance.cleanup()
            if admin_created:
                stack.sql(f"DELETE FROM users WHERE id={ADMIN}")
        except Exception as exc:  # noqa: BLE001
            report["status"] = "FAIL"
            report["cases"].append({"name": "Cleanup", "status": "FAIL",
                                    "error_type": type(exc).__name__})
        private_json(args.output, report)
        print(json.dumps({"status": report["status"], "passed": sum(
            row["status"] == "PASS" for row in report["cases"])}))
    return 0 if report["status"] == "PASS" else 1


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--browser", action="store_true")
    parser.add_argument("--output", type=Path, default=PRIVATE / "s3-stack.json")
    return run(parser.parse_args(argv))


if __name__ == "__main__":
    raise SystemExit(main())
