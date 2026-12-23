-- 搭子好友关系独立于会话：申请通过只创建会话，用户从「最近对话」显式添加为搭子；
-- 删除搭子只解除好友关系，不删除会话与聊天消息（保留履约、互评与举报取证链路）。
CREATE TABLE IF NOT EXISTS buddy_relation (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 user_low BIGINT NOT NULL,
 user_high BIGINT NOT NULL,
 created_at TIMESTAMP NOT NULL,
 UNIQUE(user_low, user_high),
 CHECK(user_low < user_high)
);

-- 幂等回填：已有会话对应的搭子关系保留，避免升级后「我的搭子」突然变空。
INSERT IGNORE INTO buddy_relation(user_low, user_high, created_at)
SELECT user_low, user_high, created_at FROM companion_conversation;
