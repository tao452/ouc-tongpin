-- Additive migration; works with MySQL 8 and the H2 acceptance database.
CREATE TABLE IF NOT EXISTS user_status (
 user_id BIGINT PRIMARY KEY, group_name VARCHAR(16) NOT NULL, mood VARCHAR(24) NOT NULL,
 text VARCHAR(100) NOT NULL, expires_at TIMESTAMP NOT NULL, created_at TIMESTAMP NOT NULL
);
CREATE TABLE IF NOT EXISTS companion_conversation (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, user_low BIGINT NOT NULL, user_high BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL, UNIQUE(user_low,user_high)
);
-- 搭子好友关系与会话分离：申请通过只建会话，好友需显式从最近对话添加；删除好友不删聊天记录。
CREATE TABLE IF NOT EXISTS buddy_relation (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, user_low BIGINT NOT NULL, user_high BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL,
 note_low VARCHAR(100) NOT NULL DEFAULT '', group_low VARCHAR(16) NOT NULL DEFAULT '其他',
 note_high VARCHAR(100) NOT NULL DEFAULT '', group_high VARCHAR(16) NOT NULL DEFAULT '其他',
 UNIQUE(user_low,user_high)
);
CREATE TABLE IF NOT EXISTS companion_message (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, conversation_id BIGINT NOT NULL, sender_id BIGINT NOT NULL,
 client_id VARCHAR(64) NOT NULL, content VARCHAR(500) NOT NULL, created_at TIMESTAMP NOT NULL,
 UNIQUE(conversation_id,sender_id,client_id)
);
CREATE TABLE IF NOT EXISTS companion_attendance (
 conversation_id BIGINT NOT NULL, user_id BIGINT NOT NULL, confirmed_at TIMESTAMP NOT NULL,
 PRIMARY KEY(conversation_id,user_id)
);
CREATE TABLE IF NOT EXISTS companion_review (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, conversation_id BIGINT NOT NULL, reviewer_id BIGINT NOT NULL,
 target_id BIGINT NOT NULL, rating INT NOT NULL, content VARCHAR(200) NOT NULL, created_at TIMESTAMP NOT NULL,
 UNIQUE(reviewer_id,target_id)
);
CREATE TABLE IF NOT EXISTS user_credit (
 user_id BIGINT PRIMARY KEY, score INT NOT NULL DEFAULT 80, updated_at TIMESTAMP NOT NULL,
 CHECK(score >= 0 AND score <= 100)
);
CREATE TABLE IF NOT EXISTS credit_event (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, event_key VARCHAR(120) NOT NULL,
 kind VARCHAR(32) NOT NULL, delta INT NOT NULL, score_after INT NOT NULL, created_at TIMESTAMP NOT NULL,
 UNIQUE(user_id,event_key)
);
CREATE TABLE IF NOT EXISTS companion_ticket (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, reporter_id BIGINT NOT NULL, type VARCHAR(16) NOT NULL,
 object_type VARCHAR(20) NOT NULL, object_id BIGINT NOT NULL, reason VARCHAR(500) NOT NULL,
 status VARCHAR(20) NOT NULL DEFAULT 'OPEN', resolution VARCHAR(500), created_at TIMESTAMP NOT NULL,
 resolved_at TIMESTAMP, UNIQUE(reporter_id,type,object_type,object_id)
);
CREATE TABLE IF NOT EXISTS companion_audit (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, admin_id BIGINT NOT NULL, object_type VARCHAR(20) NOT NULL,
 object_id BIGINT NOT NULL, action VARCHAR(24) NOT NULL, reason VARCHAR(500) NOT NULL,
 created_at TIMESTAMP NOT NULL
);
CREATE TABLE IF NOT EXISTS crisis_alert (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, dedupe_key VARCHAR(128) NOT NULL UNIQUE,
 actor_id BIGINT NOT NULL, source VARCHAR(20) NOT NULL, level INT NOT NULL,
 reason_codes VARCHAR(200) NOT NULL, rule_version VARCHAR(20) NOT NULL,
 body_cipher VARCHAR(600), body_expires_at TIMESTAMP NOT NULL,
 status VARCHAR(20) NOT NULL DEFAULT 'OPEN', occurrences INT NOT NULL DEFAULT 1,
 assigned_to BIGINT, created_at TIMESTAMP NOT NULL, last_seen_at TIMESTAMP NOT NULL,
 resolved_at TIMESTAMP
);
