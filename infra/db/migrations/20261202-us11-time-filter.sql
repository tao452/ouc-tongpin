-- ============================================================
-- W5 / US-11 找搭子广场：时间筛选组合索引
-- 用于按「活动类型 + 时间 + 距离」筛选 OPEN 需求时走索引。
-- 存量数据卷执行本脚本；新环境由 01-schema.sql 自动建索引。
-- 幂等：先查 information_schema 再 ADD，重复执行不报错。
-- ============================================================
USE ouc_tongpin;

SET @idx_exists = (
  SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = 'ouc_tongpin'
    AND TABLE_NAME = 'buddy_demand'
    AND INDEX_NAME = 'idx_need_status_time'
);
SET @sql = IF(@idx_exists = 0,
  'ALTER TABLE `buddy_demand` ADD KEY `idx_need_status_time` (`status`, `event_time`)',
  'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
