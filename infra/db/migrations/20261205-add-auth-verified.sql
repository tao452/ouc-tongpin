-- Run on an authorized existing database, after backup and with API writes stopped.
-- 校内身份认证(CAS)新增 verified 标记：auth.verified / auth.verified_at。
-- 幂等：列已存在则跳过；不删除任何身份/数据。
DELIMITER //
DROP PROCEDURE IF EXISTS migrate_auth_verified//
CREATE PROCEDURE migrate_auth_verified()
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='auth' AND column_name='verified') THEN
    ALTER TABLE auth ADD COLUMN verified TINYINT NOT NULL DEFAULT 0 AFTER student_no;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='auth' AND column_name='verified_at') THEN
    ALTER TABLE auth ADD COLUMN verified_at DATETIME DEFAULT NULL AFTER verified;
  END IF;
  -- 兼容历史数据：已绑定学号的用户视为已认证，避免老用户被误判为未认证。
  UPDATE auth SET verified=1, verified_at=created_at
   WHERE verified=0 AND student_no IS NOT NULL AND student_no<>'';
END//
CALL migrate_auth_verified()//
DROP PROCEDURE migrate_auth_verified//
DELIMITER ;
