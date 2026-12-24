"""Exercise the real local MySQL/Redis/moderation/Java stack. Synthetic fixtures only.
Results omit tokens and database credentials. Only records created by this run are cleaned.
"""
import concurrent.futures
import json
from datetime import datetime, timedelta, timezone
from pathlib import Path
import sys
import time
import uuid
from seed import ok, request
from run import ROOT, sql

RESULTS = []
USERS = []
RUN = "qa-" + uuid.uuid4().hex[:12]


def check(name, action):
    start = time.monotonic()
    try:
        evidence = action()
        RESULTS.append({"case": name, "result": "PASS", "evidence": evidence,
                        "seconds": round(time.monotonic() - start, 3)})
    except Exception as exc:
        RESULTS.append({"case": name, "result": "FAIL", "error": str(exc),
                        "seconds": round(time.monotonic() - start, 3)})
        raise


def expect(value, expected):
    assert value == expected, f"expected {expected!r}, got {value!r}"
    return value


def code(account, path, body=None, method="POST", expected=200):
    status, value = request(path, method, body, account["token"] if account else None)
    expect(status, expected)
    return value


def configure(request_fn, ok_fn, sql_fn):
    """Reuse the same scenarios in the disposable CI stack with its own transport."""
    global request, ok, sql
    request, ok, sql = request_fn, ok_fn, sql_fn


def main(admin=None, extra_checks=None):
    admin = admin or ok("/api/auth/login", "POST", {"code": "local-buddy-admin"})
    accounts = []
    for i in range(7):
        a = ok("/api/auth/login", "POST", {"code": RUN + "-" + str(i)})
        a["userId"] = int(a["userId"])
        assert a["isNewUser"], "Each run must use new synthetic identities"
        USERS.append(a["userId"])
        if i != 6:
            sql(f"UPDATE auth SET student_no='LOCAL-QA-{a['userId']}' WHERE user_id={a['userId']};")
        ok("/api/user/profile", "PUT", {"nickname": "验收同学" + str(i),
            "bio": "本次本地自动化验收专用数据", "avatarUrl": "",
            "interestTags": ["篮球", "看海"], "skillTags": ["运动"],
            "tabooTags": ["临时失约"], "wantTags": ["运动搭子"]}, a["token"])
        accounts.append(a)
    a, b, outsider, d, e, f, unverified = accounts
    base = "/api/companion"

    def create_pair(x, y):
        app = code(x, "/api/match/applications",
                   {"source": "PROFILE", "targetUserId": y["userId"], "context": "合成验收邀约"})
        code(y, f"/api/match/applications/{app['id']}/accept", {})
        return next(int(row["id"]) for row in ok(base + "/conversations", token=x["token"])
                    if int(row["counterpart"]["userId"]) == y["userId"])

    created_app = code(a, "/api/match/applications",
                       {"source": "PROFILE", "targetUserId": b["userId"], "context": "一起运动"})
    app_id = int(created_app["id"])
    check("重复申请被拒绝", lambda: code(a, "/api/match/applications",
          {"source": "PROFILE", "targetUserId": b["userId"]}, expected=409)["message"])
    check("外人不能接受申请", lambda: code(outsider, f"/api/match/applications/{app_id}/accept", {}, expected=403)["message"])

    def accept_parallel():
        with concurrent.futures.ThreadPoolExecutor(max_workers=10) as pool:
            codes = list(pool.map(lambda _: request(f"/api/match/applications/{app_id}/accept",
                                                    "POST", {}, b["token"])[0], range(10)))
        expect(sorted(codes), [200] + [409] * 9)
        return {"http": sorted(codes)}
    check("MySQL十并发接受只生成一个对话", accept_parallel)
    conv = next(int(row["id"]) for row in ok(base + "/conversations", token=a["token"])
                if int(row["counterpart"]["userId"]) == b["userId"])
    p = base + f"/conversations/{conv}"

    check("文字消息持久化且超时重试幂等", lambda: expect(
        code(a, p + "/messages", {"clientId": RUN + "-msg", "text": "周末一起运动"})["id"],
        code(a, p + "/messages", {"clientId": RUN + "-msg", "text": "周末一起运动"})["id"]))
    check("消息同标识不同正文被拒绝", lambda: code(a, p + "/messages",
          {"clientId": RUN + "-msg", "text": "改变内容"}, expected=409)["message"])
    check("对方读取已保存的文字消息", lambda: expect(
          ok(p + "/messages", token=b["token"])[-1]["content"], "周末一起运动"))
    check("外人无法读取私聊", lambda: code(outsider, p + "/messages", method="GET", expected=403)["message"])
    check("未登录互评被拒绝", lambda: code(None, p + "/reviews", {"rating": 5, "text": ""}, expected=401))
    check("未到场不可互评", lambda: code(a, p + "/reviews", {"rating": 5, "text": ""}, expected=409)["message"])
    code(a, p + "/attendance")
    check("单方到场不计分且不可互评", lambda: (
        expect(ok(base + "/credit", token=a["token"])["summary"]["score"], 80),
        code(a, p + "/reviews", {"rating": 5, "text": ""}, expected=409)["message"]))
    code(b, p + "/attendance")
    for _ in range(3):
        code(a, p + "/attendance")
        code(b, p + "/attendance")
    check("重复到场不刷分", lambda: expect(ok(base + "/credit", token=b["token"])["summary"],
          {"score": 82, "attended": 1, "reviewed": 0}))

    def bad_ratings():
        values = [0, 6, -1, 1.5, "5", None, True, [], {}, 999999999999999999999]
        for value in values:
            code(a, p + "/reviews", {"rating": value, "text": ""}, expected=400)
        return {"invalid_values_rejected": len(values)}
    check("非法评分类型和边界均不落库", bad_ratings)

    def review_parallel():
        with concurrent.futures.ThreadPoolExecutor(max_workers=10) as pool:
            codes = list(pool.map(lambda _: request(p + "/reviews", "POST",
                                                    {"rating": 5, "text": "合成准时评价"}, a["token"])[0], range(10)))
        expect(sorted(codes), [200] + [409] * 9)
        credit = ok(base + "/credit", token=b["token"])
        expect(credit["summary"]["score"], 83)
        expect(credit["summary"]["reviewed"], 1)
        expect(len(credit["events"]), 2)
        return {"http": sorted(codes), "credit": credit["summary"]}
    check("MySQL十并发互评只写一条并只加一分", review_parallel)
    check("换文案换JWT仍不能重复评价", lambda: code(
        ok("/api/auth/login", "POST", {"code": RUN + "-0"}), p + "/reviews",
        {"rating": 1, "text": "重试"}, expected=409)["message"])
    check("反向评价独立且低评分扣一分", lambda: expect(
        code(b, p + "/reviews", {"rating": 1, "text": ""})["score"], 81))

    def status_flow():
        before = ok("/api/match/recommendations", "POST", {"size": 20}, a["token"])
        created = code(b, base + "/status", {"group": "MOOD", "mood": "开心", "text": "合成状态"}, "PUT")
        after = ok("/api/match/recommendations", "POST", {"size": 20}, a["token"])
        expect([(r["userId"], r["score"]) for r in before], [(r["userId"], r["score"]) for r in after])
        assert any(int(s["userId"]) == b["userId"] for s in ok(base + "/statuses", token=a["token"]))
        assert created["expiresAt"]
        code(outsider, "/api/match/applications", {"source": "STATUS", "targetUserId": b["userId"]})
        sql(f"UPDATE user_status SET expires_at=DATE_SUB(NOW(), INTERVAL 1 SECOND) WHERE user_id={b['userId']};")
        expect(ok(base + f"/profiles/{b['userId']}", token=a["token"])["status"], None)
        code(d, "/api/match/applications", {"source": "STATUS", "targetUserId": b["userId"]}, expected=410)
        deadline = time.monotonic() + 15
        while time.monotonic() < deadline:
            if sql(f"SELECT COUNT(*) FROM user_status WHERE user_id={b['userId']};") == "0":
                return {"algorithm_unchanged": True, "expired_hidden_and_burned": True}
            time.sleep(0.6)
        raise AssertionError("expiry scheduler did not physically delete the status")
    check("状态24小时契约到期焚毁且不影响匹配算法", status_flow)

    def other_source_reuses_pair():
        code(b, base + "/status", {"group": "INTENT", "mood": "想打球", "text": ""}, "PUT")
        app = code(a, "/api/match/applications", {"source": "STATUS", "targetUserId": b["userId"]})
        code(b, f"/api/match/applications/{app['id']}/accept", {})
        all_convs = ok(base + "/conversations", token=a["token"])
        expect(len([r for r in all_convs if int(r["counterpart"]["userId"]) == b["userId"]]), 1)
        code(a, p + "/reviews", {"rating": 5, "text": ""}, expected=409)
        return {"same_conversation": conv, "repeat_review": 409}
    check("跨入口再匹配不能绕过同一对仅评一次", other_source_reuses_pair)

    future = (datetime.now(timezone(timedelta(hours=8))) + timedelta(days=1)).isoformat()
    need = code(d, "/api/match/needs", {"scene": "运动", "time": future,
          "location": {"address": "合成验收场地", "lat": None, "lng": None},
          "remark": RUN + " 公开活动", "skillTags": []}, expected=201)
    nid = int(need["id"])
    def admin_disposition_surface_only():
        summary = ok("/api/admin/companion/summary", token=admin["token"])
        expect(set(summary), {"reports", "disputes", "crisis", "closed7d"})
        code(admin, "/api/admin/companion/items?type=NEED", method="GET", expected=400)
        code(admin, "/api/admin/companion/actions",
             {"type": "NEED", "id": nid, "action": "HIDE", "reason": "文本已机器审核，不应重复下架"}, expected=400)
        expect(len(ok("/api/match/needs/square", "POST", {"keyword": RUN}, a["token"])), 1)
        return {"summary_keys": len(summary), "content_hide": 400}
    check("管理端只暴露争议待办且不重复审核正文", admin_disposition_surface_only)
    check("普通用户不能进入运营后台", lambda: code(a, "/api/admin/companion/summary", method="GET", expected=403))
    check("举报需求写入真实工单", lambda: code(a, base + "/tickets",
          {"type": "REPORT", "objectType": "NEED", "objectId": nid, "reason": "合成举报验收"}))
    check("重复举报不能刷工单", lambda: code(a, base + "/tickets",
          {"type": "REPORT", "objectType": "NEED", "objectId": nid, "reason": "再次举报"}, expected=409)["message"])

    dc = create_pair(d, e)
    ticket = code(d, base + "/tickets", {"type": "DISPUTE", "objectType": "CONVERSATION",
          "objectId": dc, "reason": "合成失约纠纷"})
    def ticket_context():
        code(d, base + f"/conversations/{dc}/messages", {"clientId": RUN + "-evidence", "text": "合成履约核查内容"})
        context = ok(f"/api/admin/companion/tickets/{ticket['id']}", token=admin["token"])
        expect(sorted(int(row["userId"]) for row in context["participants"]), sorted([d["userId"], e["userId"]]))
        expect("messages" in context, False)
        expect("合成履约核查内容" in json.dumps(context, ensure_ascii=False), False)
        expect(all(k in context for k in ("attendance", "creditEvents", "ticketHistory", "conversation")), True)
        expect(context["attendance"], [])
        code(outsider, f"/api/admin/companion/tickets/{ticket['id']}", method="GET", expected=403)
        return {"participants": 2, "messages": 0, "non_admin_http": 403}
    check("运营工单只给结构化证据且仅管理员可读", ticket_context)
    def no_show():
        action = {"type": "DISPUTE", "id": ticket["id"], "action": "NO_SHOW", "reason": "合成核查证据"}
        code(admin, "/api/admin/companion/actions", action)
        code(admin, "/api/admin/companion/actions", action, expected=409)
        return expect(ok(base + "/credit", token=e["token"])["summary"]["score"], 75)
    check("核实失约扣分与处置日志幂等", no_show)

    def cap():
        for partner in [outsider, d, e]:
            cid = create_pair(a, partner)
            code(a, base + f"/conversations/{cid}/attendance")
            code(partner, base + f"/conversations/{cid}/attendance")
            code(partner, base + f"/conversations/{cid}/reviews", {"rating": 5, "text": ""})
        result = ok(base + "/credit", token=a["token"])
        expect(sum(max(0, row["delta"]) for row in result["events"]), 5)
        expect(result["summary"]["score"], 84)  # 80 + 5 - 1
        return result["summary"]
    check("真实MySQL每日正向加分封顶5且保留负分", cap)

    fc = create_pair(f, unverified)
    check("未认证用户不能确认到场", lambda: code(unverified, base + f"/conversations/{fc}/attendance", expected=403)["message"])
    if extra_checks:
        extra_checks(locals())
    return 0


def cleanup():
    cleanup_users(USERS, sql)


def cleanup_users(user_ids, execute_sql):
    if not user_ids:
        return
    ids = ",".join(str(int(i)) for i in user_ids)
    # Restrict every statement to freshly created, recorded fixture identities.
    statements = [
        f"DELETE FROM companion_audit WHERE (object_type='NEED' AND object_id IN (SELECT id FROM buddy_demand WHERE user_id IN ({ids}))) OR (object_type IN ('REPORT','DISPUTE') AND object_id IN (SELECT id FROM companion_ticket WHERE reporter_id IN ({ids})));",
        f"DELETE FROM companion_ticket WHERE reporter_id IN ({ids});",
        f"DELETE FROM companion_message WHERE sender_id IN ({ids});",
        f"DELETE FROM companion_review WHERE reviewer_id IN ({ids}) OR target_id IN ({ids});",
        f"DELETE FROM companion_attendance WHERE user_id IN ({ids});",
        f"DELETE FROM credit_event WHERE user_id IN ({ids});",
        f"DELETE FROM user_credit WHERE user_id IN ({ids});",
        f"DELETE FROM companion_conversation WHERE user_low IN ({ids}) OR user_high IN ({ids});",
        f"DELETE FROM match_application WHERE applicant_user_id IN ({ids}) OR target_user_id IN ({ids});",
        f"DELETE FROM buddy_demand WHERE user_id IN ({ids});",
        f"DELETE FROM user_status WHERE user_id IN ({ids});",
        f"DELETE FROM user_tag WHERE user_id IN ({ids});",
        f"DELETE FROM auth WHERE user_id IN ({ids});",
        f"DELETE FROM users WHERE id IN ({ids});"
    ]
    execute_sql("\n".join(statements))


if __name__ == "__main__":
    outcome = 0
    try:
        main()
    except Exception as error:
        print(type(error).__name__ + ": " + str(error))
        outcome = 1
    finally:
        try:
            cleanup()
        except Exception as error:
            RESULTS.append({"case": "仅清理本轮合成数据", "result": "FAIL", "error": str(error)})
            outcome = 1
        report = {"timestamp": datetime.now(timezone.utc).isoformat(), "run": RUN,
                  "environment": "isolated-local-MySQL8-Redis7-Java17-real-moderation",
                  "rules": "local-V1-20261201", "cases": RESULTS}
        target = ROOT / "qa-private/local-buddy/runtime-acceptance.json"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps({"passed": sum(c["result"] == "PASS" for c in RESULTS),
                          "failed": sum(c["result"] == "FAIL" for c in RESULTS),
                          "report": str(target)}, ensure_ascii=False))
    sys.exit(outcome)
