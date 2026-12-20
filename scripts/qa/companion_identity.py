"""Identity and authorization assertions for the disposable companion stack only."""

import json
import secrets
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass

from regression_http import Client, expect
from run_companion_regression import open_local, sign

CASES = {
    "CAMPUS-UNAUTHENTICATED", "CAMPUS-INVALID", "CAMPUS-BIND", "CAMPUS-DUPLICATE",
    "CAMPUS-LEGACY", "CAMPUS-VERIFIED-FLAG", "PRIVILEGE-DATABASE", "PRIVILEGE-ADMIN",
    "PRIVACY-PARALLEL", "PRIVACY-LOGIN-RACE", "PRIVACY-CANARIES",
}


@dataclass(repr=False)
class Account:
    code: str
    user_id: int
    token: str


def check_grants(rows, database):
    """SHOW GRANTS as the application user. mysql --batch escapes each backslash."""
    target = "`" + database.replace("_", r"\_") + "`.*"
    allowed = {"SELECT", "INSERT", "UPDATE", "DELETE"}
    found = set()
    for row in rows.splitlines():
        grant, separator, recipient = row.replace("\\\\", "\\").partition(" TO ")
        expect(separator and " WITH " not in recipient and grant.startswith("GRANT "),
               "Invalid or delegable database grant")
        privileges, _, scope = grant.removeprefix("GRANT ").partition(" ON ")
        if privileges == "USAGE" and scope == "*.*":
            continue
        expect(scope == target, "Unexpected database, role or global privilege")
        found.update(privileges.split(", "))
    expect(found == allowed, "Runtime account must have only the four DML permissions")
    return sorted(found)


def register(runner, stack, config, accounts):
    owner, peer = accounts
    client = runner.client
    verify = "/api/auth/student-verify"
    status = "/api/auth/verify/status"
    me = "/api/companion/me"
    publish = "/api/companion/status"
    student = "000" + str(secrets.randbelow(10**8)).zfill(8)
    update = {"group": "INTENT", "mood": "找自习搭", "text": "图书馆自习"}
    material = []

    def call(actor, route, payload=None, *, method=None, expected=200, headers=None):
        auth = {"Authorization": "Bearer " + actor.token} if actor else {}
        code, body = client.request(route, payload, method=method, headers=headers or auth)
        expect(code == expected, "Unexpected HTTP status")
        if route != "/api/auth/login":
            material.append(json.dumps(body, ensure_ascii=False))
        if isinstance(body, dict) and "code" in body and code == 200:
            expect(body["code"] == 0, "Application rejected the request")
            return body["data"]
        return body

    def state(actor, verified):
        expect(call(actor, status) == {"verified": verified, "needStudentVerify": not verified},
               "Verification status is inconsistent")
        profile = call(actor, me)
        expect(profile["verified"] is verified and int(profile["userId"]) == actor.user_id,
               "Profile and authenticated account disagree")
        login = call(None, "/api/auth/login", {"code": actor.code})
        expect(login["needStudentVerify"] is not verified and login["isNewUser"] is False
               and int(login["userId"]) == actor.user_id, "Re-login changed identity or status")

    def guest():
        call(None, verify, {"studentId": student}, expected=401)
        for route in (status, "/api/auth/verify/url", me):
            call(None, route, expected=401)
        for value in ("Basic invalid", "Bearer invalid", "Bearer "):
            call(None, me, headers={"Authorization": value}, expected=401)
        call(None, me + "?token=" + owner.token, expected=401)
        call(None, "/api/match/needs", {}, expected=401)

    def invalid():
        for payload in ({}, {"studentId": "123"}, {"studentId": "X" * 11}):
            call(owner, verify, payload, expected=400)
        state(owner, False)
        call(owner, publish, update, method="PUT", expected=403)
        expect(stack.sql(f"SELECT COUNT(*) FROM user_status WHERE user_id={owner.user_id}") == "0",
               "Unverified status persisted")

    def bind():
        result = call(owner, verify, {"studentId": student, "userId": peer.user_id})
        expect(result == {"status": "VERIFIED"}, "Student binding response changed")
        expect(stack.sql("SELECT COUNT(*) FROM auth "
                         f"WHERE user_id={owner.user_id} AND student_no='{student}' "
                         "AND verified=1 AND verified_at IS NOT NULL") == "1",
               "Binding must affect the authenticated account")
        state(owner, True)
        state(peer, False)

    def duplicate():
        call(peer, verify, {"studentId": student}, expected=409)
        state(peer, False)
        expect(stack.sql(f"SELECT COUNT(*) FROM auth WHERE student_no='{student}'") == "1",
               "Duplicate binding persisted")

    def legacy():
        stack.sql(f"UPDATE auth SET verified=0,verified_at=NULL WHERE user_id={owner.user_id}")
        state(owner, True)
        call(owner, publish, update, method="PUT")

    def flag_only():
        # Emulate only the persisted result of CAS, never request a university URL or ticket.
        call(peer, "/api/user/profile", {"nickname": "合成同学", "bio": "图书馆自习"},
             method="PUT")

        def visible():
            people = call(owner, "/api/match/recommendations", {"size": 20})
            return any(int(row["userId"]) == peer.user_id for row in people)

        expect(not visible(), "Unverified account was recommended")
        stack.sql("UPDATE auth SET verified=1,verified_at=NOW() "
                  f"WHERE user_id={peer.user_id} AND student_no IS NULL")
        state(peer, True)
        call(peer, publish, update, method="PUT")
        expect(visible(), "Verified account missing from recommendations")

    def privileges():
        grants = check_grants(stack.sql("SHOW GRANTS"), config["MYSQL_DATABASE"])
        client.observations.append({"application_db_grants": grants})

    def admin():
        token = sign(config["JWT_SECRET"], owner.user_id, roles=["ADMIN"])
        call(None, "/api/admin/stats", headers={"Authorization": "Bearer " + token}, expected=403)

    def parallel():
        def read(index):
            actor, other = (owner, peer) if index % 2 else (peer, owner)
            reader = Client(client.base, actor.token, open_request=open_local)
            code, body = reader.request(me + f"?userId={other.user_id}")
            return code == 200 and int(body["data"]["userId"]) == actor.user_id

        with ThreadPoolExecutor(max_workers=8) as pool:
            expect(all(pool.map(read, range(24))), "Concurrent profiles crossed identities")
        client.observations.append({"isolated_reads": 24})

    def login_race():
        before = stack.count("users"), stack.count("auth")
        code = "ci-synthetic-" + secrets.token_hex(16)

        def login(_):
            return Client(client.base, open_request=open_local).request(
                "/api/auth/login", {"code": code})

        with ThreadPoolExecutor(max_workers=4) as pool:
            results = list(pool.map(login, range(4)))
        created = [Account(code, int(body["userId"]), body["token"])
                   for http, body in results if http == 200 and body["isNewUser"] is True]
        accounts.extend(created)
        expect(len(created) == 1 and all(http == 200 and int(body["userId"]) == created[0].user_id
                                        for http, body in results), "Login race changed identity")
        expect((stack.count("users"), stack.count("auth")) == tuple(n + 1 for n in before),
               "Concurrent login left duplicate or orphan rows")
        client.observations.append({"concurrent_logins": 4, "new_accounts": 1})

    def canaries():
        logs = stack.execute("logs", "--no-color", "api", "web", "algo")
        public = "\n".join([*material, logs])
        private = [student, *(a.code for a in accounts), *(a.token for a in accounts)]
        expect(all(value not in public for value in private), "Private value in response or log")
        client.observations.append({"private_values_found": 0, "responses": len(material)})

    for name, check in [
        ("CAMPUS-UNAUTHENTICATED", guest), ("CAMPUS-INVALID", invalid), ("CAMPUS-BIND", bind),
        ("CAMPUS-DUPLICATE", duplicate), ("CAMPUS-LEGACY", legacy),
        ("CAMPUS-VERIFIED-FLAG", flag_only), ("PRIVILEGE-DATABASE", privileges),
        ("PRIVILEGE-ADMIN", admin), ("PRIVACY-PARALLEL", parallel),
        ("PRIVACY-LOGIN-RACE", login_race), ("PRIVACY-CANARIES", canaries),
    ]:
        runner.run(name, check)
