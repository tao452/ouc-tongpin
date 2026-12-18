"""W8 anti-abuse, recommendations, invitations and dashboard regression.

Called only after the disposable-stack guard in run_companion_regression.py.
Every fixture is registered with acceptance.USERS for scoped cleanup.
"""

from concurrent.futures import ThreadPoolExecutor
from decimal import ROUND_HALF_UP, Decimal


def run_checks(context, acceptance, stack):
    a, b, outsider, d, _e, f, _unverified = context["accounts"]
    code, check, expect = acceptance.code, acceptance.check, acceptance.expect
    base, applications = context["base"], "/api/match/applications"
    state = {}

    def conversations(actor, target):
        return [row for row in code(actor, base + "/conversations", method="GET")
                if int(row["counterpart"]["userId"]) == target["userId"]]

    def pending_race():
        code(d, base + "/status", {"group": "INTENT", "mood": "想打球", "text": ""},
             method="PUT")

        def submit(index):
            return acceptance.request(applications, "POST", {
                "source": "PROFILE" if index % 2 else "STATUS",
                "targetUserId": d["userId"], "context": "合成并发申请",
            }, f["token"])[0]

        with ThreadPoolExecutor(max_workers=10) as pool:
            statuses = sorted(pool.map(submit, range(10)))
        expect(statuses, [200] + [409] * 9)
        rows = [row for row in code(f, applications + "?role=OUTBOUND", method="GET")
                if int(row["targetUserId"]) == d["userId"] and row["status"] == "PENDING"]
        expect(len(rows), 1)
        expect(stack.sql("SELECT COUNT(*) FROM match_application WHERE "
                         f"applicant_user_id={f['userId']} AND target_user_id={d['userId']} "
                         "AND demand_id=0 AND status='PENDING'"), "1")
        state["application"] = rows[0]["id"]
        return {"concurrent_requests": 10, "http": statuses, "pending_rows": 1,
                "sources": ["PROFILE", "STATUS"]}

    check("W8-01 跨画像与状态十并发只保留一条待处理申请", pending_race)

    def accepted_reapply():
        code(d, f"{applications}/{state['application']}/accept", {})
        first = conversations(f, d)
        expect(len(first), 1)
        state["conversation"] = int(first[0]["id"])
        # 已成搭子后，PROFILE（对人加好友）应被 409 拦下；STATUS（回应新状态=再约一次）
        # 属对事申请，仍可重复并复用同一会话。两次都用 STATUS 覆盖「accept 不重复建会话」。
        for source in ["STATUS", "STATUS"]:
            app = code(f, applications, {"source": source, "targetUserId": d["userId"]})
            code(d, f"{applications}/{app['id']}/accept", {})
        current = conversations(f, d)
        expect([int(row["id"]) for row in current], [state["conversation"]])
        expect(stack.sql("SELECT COUNT(*) FROM match_application WHERE "
                         f"applicant_user_id={f['userId']} AND target_user_id={d['userId']} "
                         "AND demand_id=0 AND status='ACCEPTED'"), "3")
        return {"accepted_applications": 3, "conversations": 1,
                "pending_slot_released": True}

    check("W8-02 接受后可再申请且三次接受复用同一会话", accepted_reapply)

    def needs_do_not_reset_reviews():
        before = code(b, base + "/credit", method="GET")
        needs = []
        for index in range(2):
            need = code(b, "/api/match/needs", {
                "scene": "运动", "time": context["future"],
                "location": {"address": "W8合成场地", "lat": None, "lng": None},
                "remark": f"W8合成需求{index}", "skillTags": [],
            }, expected=201)
            needs.append(need["id"])
        apps = []
        for need_id in needs:
            payload = {"source": "NEEDS", "targetUserId": b["userId"], "demandId": need_id}
            apps.append(code(a, applications, payload))
            code(a, applications, payload, expected=409)
        for app in apps:
            code(b, f"{applications}/{app['id']}/accept", {})
        expect([int(row["id"]) for row in conversations(a, b)], [context["conv"]])
        code(a, context["p"] + "/reviews", {"rating": 5, "text": ""}, expected=409)
        expect(code(b, base + "/credit", method="GET"), before)
        return {"different_demands_accepted": 2, "same_demand_duplicate_http": 409,
                "repeat_review_http": 409, "credit_unchanged": True, "conversations": 1}

    check("W8-03 不同需求可申请但不能重置同对互评与信用", needs_do_not_reset_reviews)

    def credit_boundaries():
        path = base + f"/conversations/{state['conversation']}"
        code(f, path + "/attendance")
        code(d, path + "/attendance")
        # Explicit boundary fixtures; these are not claims of naturally earned scores.
        stack.sql(f"UPDATE user_credit SET score=100 WHERE user_id={f['userId']}")
        stack.sql(f"UPDATE user_credit SET score=0 WHERE user_id={d['userId']}")
        low = code(f, path + "/reviews", {"rating": 1, "text": ""})
        high = code(d, path + "/reviews", {"rating": 5, "text": ""})
        expect(low["score"], 0)
        expect(high["score"], 100)
        for actor, score in [(d, 0), (f, 100)]:
            history = code(actor, base + "/credit", method="GET")
            event = next(event for event in history["events"] if event["kind"] == "REVIEW")
            expect((event["delta"], event["scoreAfter"]), (0, score))
            expect(stack.sql(f"SELECT score FROM user_credit WHERE user_id={actor['userId']}"),
                   str(score))
        return {"seeded_scores": [0, 100], "ratings": [1, 5], "resulting_scores": [0, 100],
                "actual_event_deltas": [0, 0], "database_and_http_agree": True}

    check("W8-04 MySQL信用零分与满分截断且事件记录实际增量", credit_boundaries)

    def http_examples():
        examples = []

        def account(index):
            actor = acceptance.ok("/api/auth/login", "POST", {
                "code": acceptance.RUN + "-w8-example-" + str(index)})
            assert actor["isNewUser"]
            actor["userId"] = int(actor["userId"])
            acceptance.USERS.append(actor["userId"])
            stack.sql("UPDATE auth SET student_no='W8-SYNTHETIC' "
                      f"WHERE user_id={actor['userId']}")
            return actor

        def capture(actor, path, body=None, method="POST", expected=200):
            result = code(actor, path, body, method, expected)
            # Only the credit endpoint and review return value are retained; no tokens,
            # login responses, profile fields or raw private identity columns.
            examples.append({"request": {"method": method, "path": path, "json": body},
                             "http": expected, "data": result})
            return result

        x, y, z = (account(i) for i in range(3))
        cid = context["create_pair"](x, y)
        path = base + f"/conversations/{cid}"
        expect(capture(y, base + "/credit", method="GET")["summary"]["score"], 80)
        for actor in [x, y]:
            code(actor, path + "/attendance")
            examples.append({"request": {"method": "POST", "path": path + "/attendance"},
                             "http": 200, "data_omitted": "conversation profile projection"})
        expect(capture(y, base + "/credit", method="GET")["summary"]["score"], 82)
        capture(x, path + "/reviews", {"rating": 5, "text": ""})
        rated = capture(y, base + "/credit", method="GET")
        expect(rated["summary"], {"score": 83, "attended": 1, "reviewed": 1})
        expect(sorted((row["kind"], row["delta"]) for row in rated["events"]),
               [("ATTENDANCE", 2), ("REVIEW", 1)])
        dc = context["create_pair"](x, z)
        ticket = code(x, base + "/tickets", {"type": "DISPUTE", "objectType": "CONVERSATION",
                      "objectId": dc, "reason": "W8合成失约核查"})
        action = {"type": "DISPUTE", "id": ticket["id"], "action": "NO_SHOW",
                  "reason": "W8合成核查证据"}
        expect(capture(z, base + "/credit", method="GET")["summary"]["score"], 80)
        code(context["admin"], "/api/admin/companion/actions", action)
        examples.append({"request": {"method": "POST", "path": "/api/admin/companion/actions",
                                     "json": action}, "http": 200})
        penalized = capture(z, base + "/credit", method="GET")
        expect(penalized["summary"]["score"], 75)
        expect([(row["kind"], row["delta"]) for row in penalized["events"]], [("NO_SHOW", -5)])
        return {"synthetic_http_examples": examples, "earned_scores": [80, 82, 83],
                "no_show_scores": [80, 75], "independent_human_review": False}

    check("W8-05 三类信用事件真实HTTP请求响应与分数变化", http_examples)

    def recommendations(actor):
        rows = code(actor, "/api/match/recommendations", {"size": 50, "scene": "运动"})
        return {int(row["userId"]): row for row in rows}

    def match_rules():
        for user, interests, wants, taboos in [
            (f, ["篮球"], ["打篮球搭子"], []),
            (b, ["蓝球"], ["篮球搭子"], ["打篮球"]),
            (outsider, ["散步"], [], []),
        ]:
            code(user, "/api/user/profile", {
                "nickname": "合成同学", "bio": "", "avatarUrl": "",
                "interestTags": interests, "wantTags": wants, "tabooTags": taboos,
            }, method="PUT")
        by_user = recommendations(f)
        conflict, walker = by_user[b["userId"]], by_user[outsider["userId"]]
        expect((conflict["sharedInterests"], conflict["wantHits"]), (1, 0))
        expect((conflict["compatible"], conflict["tabooHits"]), (False, 1))
        expect((conflict["profileScore"], conflict["score"]), (85, 90))
        expect((walker["sceneMatched"], walker["score"]), (True, 30))
        order = list(by_user)
        assert order.index(outsider["userId"]) < order.index(b["userId"])
        assert b["userId"] not in recommendations(a)
        assert a["userId"] not in recommendations(b)
        for sender, receiver in [(a, b), (b, a)]:
            code(sender, applications, {"source": "PROFILE", "targetUserId": receiver["userId"]},
                 expected=409)
        return {"profile_score": 85, "sports_score": 90, "walking_score": 30,
                "compatible_first": True, "buddies_excluded_both_ways": True,
                "repeat_profile_http": [409, 409]}

    check("W8-06 跨栏去重、雷点软扣与排序、已匹配双方不再推荐或重复添加", match_rules)

    def reinvite():
        path = context["p"] + "/messages"
        prefix = "【再约邀请】活动：学习\n"
        before = code(b, path, method="GET")
        summary_path = "/api/admin/companion/summary"
        summary = code(context["admin"], summary_path, method="GET")
        failures = {"BLOCK": 422, "REVIEW": 422, "INVALID_JSON": 503,
                    "TRUNCATED": 503, "UNAVAILABLE": 503}
        for marker, status in failures.items():
            code(a, path, {"clientId": acceptance.RUN + "-" + marker,
                           "text": prefix + "CI_PROVIDER_" + marker}, expected=status)
        payload = {"clientId": acceptance.RUN + "-invite", "text": prefix + "周六图书馆见"}
        code(outsider, path, payload, expected=403)
        expect(code(b, path, method="GET"), before)
        sent = code(a, path, payload)
        expect(code(a, path, payload), sent)
        code(a, path, {**payload, "text": prefix + "修改正文"}, expected=409)
        after = code(b, path, method="GET")
        expect(after[:-1], before)
        expect((after[-1]["id"], after[-1]["content"], after[-1]["mine"]),
               (sent["id"], payload["text"], False))
        expect(set(after[-1]), {"id", "content", "createdAt", "mine"})
        expect(code(context["admin"], summary_path, method="GET"), summary)
        return {"moderation_http": failures, "outsider_http": 403, "changed_body_http": 409,
                "messages_added": 1, "no_sender_id": True, "dashboard_unchanged": True}

    check("W8-07 再约消息五类审核失败、非成员隔离、同文重试与对方可见性", reinvite)

    def fulfillment():
        def snapshot():
            # 独立按双方签到记录计算，避免直接复用看板的信用事件统计。
            counts = stack.sql(
                "SELECT COUNT(*),COUNT(done.conversation_id) FROM companion_conversation c "
                "LEFT JOIN (SELECT conversation_id FROM companion_attendance "
                "GROUP BY conversation_id HAVING COUNT(DISTINCT user_id)=2) done "
                "ON done.conversation_id=c.id")
            matches, attended = map(int, counts.split())
            rate = (Decimal(100 * attended) / matches).quantize(
                Decimal("0.01"), rounding=ROUND_HALF_UP) if matches else Decimal(0)
            summary = code(context["admin"], "/api/admin/companion/summary", method="GET")
            expect((summary["matches"], summary["attended"], summary["fulfillmentRate"]),
                   (matches, attended, float(rate)))
            return {"matches": matches, "attended": attended, "rate": float(rate)}

        initial = snapshot()
        cid = context["create_pair"](f, b)
        path = base + f"/conversations/{cid}/attendance"
        matched = snapshot()
        expect(matched["matches"], initial["matches"] + 1)
        expect(matched["attended"], initial["attended"])
        code(f, path)
        expect(snapshot(), matched)
        code(b, path)
        both = snapshot()
        expect(both["attended"], initial["attended"] + 1)
        expect(both["matches"], matched["matches"])
        code(f, path)
        expect(snapshot(), both)
        return {"initial": initial, "one_confirmation": matched, "both": both,
                "duplicate_unchanged": True, "attendance_and_http_agree": True}

    check("W8-08 看板履约率与双方到场记录一致，单方和重复确认不增加履约数", fulfillment)
