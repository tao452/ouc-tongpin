"""Disposable #37 read workload, restricted to the GitHub-hosted CI stack."""

import os
import secrets
from collections.abc import Iterator
from contextlib import contextmanager
from dataclasses import dataclass, field

from regression_stack import Stack
from run_companion_regression import settings, sign

COUNT = 6400
USER, CONVERSATION, MESSAGE = 370_000_000, 371_000_000, 372_000_000
USERS = f"BETWEEN {USER} AND {USER + COUNT - 1}"
PAIRS = f"BETWEEN {CONVERSATION} AND {CONVERSATION + COUNT // 2 - 1}"
MESSAGES = f"BETWEEN {MESSAGE} AND {MESSAGE + COUNT // 2 - 1}"


@dataclass(frozen=True)
class Actor:
    uid: int
    peer: int
    conversation: int
    last: int
    token: str = field(repr=False)


# Count both reserved primary keys and references into the read workload. No DDL or
# temporary tables are needed with the restricted runtime MySQL account.
_SCOPE = {
    "users": f"id {USERS}",
    "auth": f"id {USERS} OR user_id {USERS}",
    "user_tag": f"id {USERS} OR user_id {USERS}",
    "user_credit": f"user_id {USERS}",
    "companion_conversation": f"id {PAIRS} OR user_low {USERS} OR user_high {USERS}",
    "companion_message": f"id {MESSAGES} OR conversation_id {PAIRS} OR sender_id {USERS}",
    "companion_attendance": f"conversation_id {PAIRS} OR user_id {USERS}",
    "companion_review": f"conversation_id {PAIRS} OR reviewer_id {USERS} OR target_id {USERS}",
    "user_status": f"user_id {USERS}",
    "credit_event": f"user_id {USERS}",
    "match_application": f"applicant_user_id {USERS} OR target_user_id {USERS}",
}
_TOTAL = " + ".join(f"(SELECT COUNT(*) FROM {t} WHERE {p})" for t, p in _SCOPE.items())

# Matching primary keys enforce a one-to-one join. The random marker is only stored
# in private fixture columns. An overlapping run must never clean up another run.
_OWNED = f"""
({_TOTAL}) = {5 * COUNT} AND (
 SELECT COUNT(*) FROM users u
 JOIN auth a ON a.id=u.id AND a.user_id=u.id AND a.verified=1
   AND CAST(a.openid AS BINARY)=CONCAT(@marker,u.id) AND a.verified_at IS NOT NULL
 JOIN user_tag t ON t.id=u.id AND t.user_id=u.id AND t.tag_type='INTEREST'
   AND t.tag_name='study'
 JOIN user_credit s ON s.user_id=u.id AND s.score=80
 JOIN companion_conversation c ON c.id={CONVERSATION}+((u.id-{USER}) DIV 2)
   AND c.user_low=u.id-MOD(u.id,2) AND c.user_high=c.user_low+1
 JOIN companion_message m ON m.id={MESSAGE}+(c.id-{CONVERSATION})
   AND m.conversation_id=c.id AND m.sender_id=c.user_low
   AND CAST(m.client_id AS BINARY)=@marker AND m.content='Study together'
 WHERE u.id {USERS} AND u.deleted=0 AND u.nickname=CONCAT('Capacity-',u.id)
) = {COUNT}
"""

_SEED = f"""
START TRANSACTION;
SET @free = (({_TOTAL}) = 0);
SET @ids = CONCAT('[', REPEAT('0,', {COUNT - 1}), '0]');
INSERT INTO users(id,nickname,created_at,deleted)
 SELECT {USER}+n-1, CONCAT('Capacity-',{USER}+n-1), NOW(), 0
 FROM JSON_TABLE(@ids, '$[*]' COLUMNS(n FOR ORDINALITY)) AS seq WHERE @free;
INSERT INTO auth(id,user_id,openid,verified,verified_at,created_at)
 SELECT id,id,CONCAT(@marker,id),1,NOW(),NOW() FROM users WHERE @free AND id {USERS};
INSERT INTO user_tag(id,user_id,tag_type,tag_name,created_at)
 SELECT id,id,'INTEREST','study',NOW() FROM users WHERE @free AND id {USERS};
INSERT INTO user_credit(user_id,score,updated_at)
 SELECT id,80,NOW() FROM users WHERE @free AND id {USERS};
INSERT INTO companion_conversation(id,user_low,user_high,created_at)
 SELECT {CONVERSATION}+((id-{USER}) DIV 2),id,id+1,NOW()
 FROM users WHERE @free AND id {USERS} AND MOD(id,2)=0;
INSERT INTO companion_message(id,conversation_id,sender_id,client_id,content,created_at)
 SELECT {MESSAGE}+(id-{CONVERSATION}),id,user_low,@marker,'Study together',NOW()
 FROM companion_conversation WHERE @free AND id {PAIRS};
COMMIT;
SELECT @free;
"""

_CLEAN = f"""
START TRANSACTION;
SET @owned = ({_OWNED});
DELETE FROM companion_message WHERE @owned AND id {MESSAGES};
DELETE FROM companion_conversation WHERE @owned AND id {PAIRS};
DELETE FROM user_credit WHERE @owned AND user_id {USERS};
DELETE FROM user_tag WHERE @owned AND id {USERS};
DELETE FROM auth WHERE @owned AND id {USERS};
DELETE FROM users WHERE @owned AND id {USERS};
COMMIT;
SELECT @owned AND ({_TOTAL})=0;
"""


@contextmanager
def fixture() -> Iterator[list[Actor]]:
    required = {"GITHUB_ACTIONS": "true", "CAPACITY_RUNNER": "github-hosted",
                "RUNNER_OS": "Linux"}
    if any(os.environ.get(k) != v for k, v in required.items()):
        raise RuntimeError("Requires a disposable GitHub-hosted Linux runner")
    config = settings()
    expected = {"WEB_PORT": "8080", "MYSQL_DATABASE": "ouc_tongpin", "MYSQL_USER": "tongpin"}
    if any(config.get(k) != v or os.environ.get(k, v) != v for k, v in expected.items()):
        raise RuntimeError("Unexpected CI web or database configuration")

    stack = Stack()
    marker = f"SET @marker='capacity-{secrets.token_hex(16)}';\n"
    if stack.sql(marker + _SEED) != "1":
        raise RuntimeError("Capacity fixture reservation is occupied")
    try:
        if stack.sql(marker + f"SELECT {_OWNED};") != "1":
            raise RuntimeError("Capacity fixture seed verification failed")
        yield [
            Actor(USER + i, USER + (i ^ 1), CONVERSATION + i // 2, MESSAGE + i // 2,
                  sign(config["JWT_SECRET"], USER + i))
            for i in range(COUNT)
        ]
    finally:
        if stack.sql(marker + _CLEAN) != "1":
            raise RuntimeError("Capacity fixture ownership or cleanup verification failed")
