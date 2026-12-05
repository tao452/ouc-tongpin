-- ============================================================
-- W8 / US-41 申请去重口径：只拦「待处理」的重复申请
-- 旧唯一键 (applicant, target, source, demand) 既允许跨入口重复 PENDING，
-- 又阻止已 ACCEPTED 后基于新状态再次回应。改为生成列 pending_key：
-- 仅 status='PENDING' 时生成「申请人:对方:需求」，其余状态为 NULL（MySQL 唯一
-- 索引允许多个 NULL），因此已处理的申请不占名额，accept 时自动释放。
-- 存量数据卷执行本脚本；新环境由 01-schema.sql 自动建列与索引。
-- 幂等：重复的 PENDING 先按最小 id 保留一条；索引按列名判断是否需要替换。
-- ============================================================
USE ouc_tongpin;

-- 1) 清理存量重复的待处理申请：同一申请人 + 对方 + 需求只保留最早一条 PENDING。
DELETE a FROM match_application a
JOIN match_application b
  ON a.applicant_user_id = b.applicant_user_id
 AND a.target_user_id   = b.target_user_id
 AND a.demand_id        = b.demand_id
 AND a.status           = 'PENDING'
 AND b.status           = 'PENDING'
 AND a.id > b.id;

-- 2) 若 pending_key 生成列不存在则新增（MySQL 8.0 支持 STORED 生成列）。
SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = 'ouc_tongpin'
    AND TABLE_NAME = 'match_application'
    AND COLUMN_NAME = 'pending_key'
);
SET @sql = IF(@col_exists = 0,
  'ALTER TABLE `match_application` ADD COLUMN `pending_key` VARCHAR(80) GENERATED ALWAYS AS (CASE WHEN `status` = ''PENDING'' THEN CONCAT(`applicant_user_id`, '':'', `target_user_id`, '':'', `demand_id`) ELSE NULL END) STORED',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3) 旧唯一键若仍存在则删除；确保新唯一键落在生成列上（重复执行安全）。
SET @old_idx = (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = 'ouc_tongpin'
    AND TABLE_NAME = 'match_application'
    AND INDEX_NAME = 'uk_apply_once'
);
SET @sql = IF(@old_idx > 0,
  'ALTER TABLE `match_application` DROP INDEX `uk_apply_once`',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @new_idx = (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = 'ouc_tongpin'
    AND TABLE_NAME = 'match_application'
    AND INDEX_NAME = 'uk_apply_pending'
);
SET @sql = IF(@new_idx = 0,
  'ALTER TABLE `match_application` ADD UNIQUE KEY `uk_apply_pending` (`pending_key`)',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
