"""Create synthetic, persistent local demo data through the real APIs; safe to repeat."""
import json
from datetime import datetime, timedelta, timezone
from urllib.request import Request, urlopen
from urllib.error import HTTPError
from run import sql

BASE = "http://127.0.0.1:18080"


def request(path, method="GET", data=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = Request(BASE + path, method=method, headers=headers,
                  data=json.dumps(data, ensure_ascii=False).encode("utf-8") if data is not None else None)
    try:
        with urlopen(req, timeout=20) as response:
            value = json.load(response)
            return response.status, value.get("data") if "code" in value else value
    except HTTPError as error:
        return error.code, json.load(error)


def ok(path, method="GET", data=None, token=None):
    code, body = request(path, method, data, token)
    if code not in range(200, 300):
        raise RuntimeError(f"{method} {path}: HTTP {code}")
    return body


def seed():
    admin = ok("/api/auth/login", "POST", {"code": "local-buddy-admin"})
    if int(admin["userId"]) != 1:
        raise RuntimeError("Local admin must be user 1 in this isolated volume; verify ADMIN_USER_IDS before continuing")
    people = [
        ("a", "海大同学", "喜欢看海与运动，想把校园生活过得丰富一点", ["篮球", "看海", "电影"], ["运动", "学习"], ["自习搭子", "饭搭子"]),
        ("b", "林沐同学", "课后去打球，周末去海边走走", ["篮球", "看海"], ["运动"], ["饭搭子", "运动搭子"]),
        ("c", "陈同学", "热爱美食和摄影，欢迎一起发现校园", ["美食", "摄影", "电影"], ["美食", "娱乐"], ["饭搭子"]),
        ("d", "周同学", "图书馆常驻，找一个互相督促的朋友", ["阅读", "电影"], ["学习"], ["自习搭子"]),
        ("e", "李同学", "喜欢散步和看海，珍惜每一次约定", ["散步", "看海"], ["散步", "运动"], ["散步搭子"]),
        ("f", "赵同学", "羽毛球入门选手，也喜欢聊电影", ["羽毛球", "电影"], ["运动", "娱乐"], ["运动搭子"]),
    ]
    accounts = {}
    for letter, nickname, bio, interests, skills, wants in people:
        account = ok("/api/auth/login", "POST", {"code": "local-buddy-" + letter})
        accounts[letter] = account
        user = int(account["userId"])
        # This is local fixture verification, never a claim of a real school verification.
        sql(f"UPDATE auth SET student_no='LOCAL-DEMO-{letter.upper()}' WHERE user_id={user};")
        ok("/api/user/profile", "PUT", {"nickname": nickname, "bio": bio, "avatarUrl": "",
            "interestTags": interests, "skillTags": skills, "tabooTags": ["临时失约"], "wantTags": wants}, account["token"])
    for letter, scene, text, place in [
        ("b", "运动", "约篮球搭子！周三傍晚操场见，欢迎一起运动", "校内篮球场"),
        ("d", "学习", "一起自习到九点，互相监督不摸鱼", "图书馆二层"),
        ("c", "美食", "求饭搭，一起试试食堂的新菜", "第一食堂"),
        ("e", "散步", "傍晚去海边散步，吹吹风聊聊天", "校园南门"),
        ("f", "娱乐", "周末一起看电影，看完交换感想", "地点待商议"),
    ]:
        user = int(accounts[letter]["userId"])
        exists = int(sql(f"SELECT COUNT(*) FROM buddy_demand WHERE user_id={user} AND deleted=0;"))
        if not exists:
            when = datetime.now(timezone(timedelta(hours=8))).replace(hour=18, minute=0, second=0, microsecond=0) + timedelta(days=1)
            ok("/api/match/needs", "POST", {"scene": scene, "time": when.isoformat(),
                "location": {"address": place, "lat": None, "lng": None}, "remark": text, "skillTags": []}, accounts[letter]["token"])
    for letter, mood, text in [("b", "想打球", "今晚有空，一起投几个球？"), ("c", "求饭搭", "想找同学一起吃晚饭"), ("a", "找自习搭", "这周想把计划里的书读完")]:
        ok("/api/companion/status", "PUT", {"group": "INTENT", "mood": mood, "text": text}, accounts[letter]["token"])
    a, b, c = [accounts[x] for x in "abc"]
    request("/api/match/applications", "POST", {"source": "PROFILE", "targetUserId": int(b["userId"]), "context": "一起运动，认识一下同频的同学"}, a["token"])
    inbox = ok("/api/match/applications?role=INBOUND", token=b["token"])
    for item in inbox:
        if int(item["applicantUserId"]) == int(a["userId"]) and item["status"] == "PENDING":
            ok(f"/api/match/applications/{item['id']}/accept", "POST", {}, b["token"])
    conversations = ok("/api/companion/conversations", token=a["token"])
    conversation = next(item for item in conversations if int(item["counterpart"]["userId"]) == int(b["userId"]))
    cid = conversation["id"]
    for number, account, text in [(1, a, "你好！看到你也喜欢运动，周末一起打球吗？"), (2, b, "可以呀，周六下午怎么样？"), (3, a, "好呀，球场见！到场后我们互相确认一下。")]:
        ok(f"/api/companion/conversations/{cid}/messages", "POST", {"clientId": f"seed-message-{number:03}", "text": text}, account["token"])
    request("/api/match/applications", "POST", {"source": "PROFILE", "targetUserId": int(a["userId"]), "context": "想约个饭搭子，一起吃晚饭吧"}, c["token"])
    print(json.dumps({"seeded_users": len(people), "conversation_id": cid, "synthetic_local_only": True}, ensure_ascii=False))


if __name__ == "__main__":
    seed()
