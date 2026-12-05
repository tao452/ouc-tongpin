-- ============================================================
-- W8 / US-19 申请成为搭子：三入口共用申请表
-- 既有数据卷请手工执行本脚本；新环境由 01-schema.sql 自动建表。
-- 幂等：CREATE TABLE IF NOT EXISTS。
-- ============================================================
USE ouc_tongpin;

CREATE TABLE IF NOT EXISTS `match_application` (
  `id`                BIGINT       NOT NULL AUTO_INCREMENT,
  `applicant_user_id` BIGINT       NOT NULL,
  `target_user_id`    BIGINT       NOT NULL,
  `source`            VARCHAR(16)  NOT NULL,
  `demand_id`         BIGINT       NOT NULL DEFAULT 0,
  `status`            VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
  `context`           VARCHAR(200) DEFAULT NULL,
  `created_at`        DATETIME     DEFAULT NULL,
  `updated_at`        DATETIME     DEFAULT NULL,
  `deleted`           INT          NOT NULL DEFAULT 0,
  `pending_key`       VARCHAR(80)  GENERATED ALWAYS AS (
    CASE WHEN `status` = 'PENDING'
      THEN CONCAT(`applicant_user_id`, ':', `target_user_id`, ':', `demand_id`)
      ELSE NULL END) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_apply_pending` (`pending_key`),
  KEY `idx_apply_target` (`target_user_id`, `status`),
  KEY `idx_apply_applicant` (`applicant_user_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
