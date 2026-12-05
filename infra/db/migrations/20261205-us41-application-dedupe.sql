-- ============================================================
-- W8 / US-41 申请去重口径统一：去掉 source 维度
-- 原唯一键 (applicant, target, source, demand) 允许从 PROFILE 与 STATUS
-- 两个入口对同一人各申请一次；现改为 (applicant, target, demand)，
-- 对人申请 demand_id=0，换入口也只能申请一次；对事申请按具体需求区分。
-- 存量数据卷执行本脚本；新环境由 01-schema.sql 自动建索引。
-- 幂等：重复数据先按最小 id 保留一条；索引按旧列是否存在决定是否替换。
-- ============================================================
USE ouc_tongpin;

-- 1) 清理存量重复：同一申请人 + 对方 + 需求只保留最早一条申请。
DELETE a FROM match_application a
JOIN match_application b
  ON a.applicant_user_id = b.applicant_user_id
 AND a.target_user_id   = b.target_user_id
 AND a.demand_id        = b.demand_id
 AND a.id > b.id;

-- 2) 若旧唯一键仍含 source 列，则替换为不含 source 的新唯一键。
SET @old_idx = (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = 'ouc_tongpin'
    AND TABLE_NAME = 'match_application'
    AND INDEX_NAME = 'uk_apply_once'
    AND COLUMN_NAME = 'source'
);
SET @sql = IF(@old_idx > 0,
  'ALTER TABLE `match_application` DROP INDEX `uk_apply_once`, ADD UNIQUE KEY `uk_apply_once` (`applicant_user_id`, `target_user_id`, `demand_id`)',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
