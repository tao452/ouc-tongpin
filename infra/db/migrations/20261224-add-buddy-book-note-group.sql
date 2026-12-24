-- US-40 搭子簿：复用现有 buddy_relation，不新建表；双方各自保存私有备注与活动分组。
-- 幂等：列已存在则跳过；保留已有好友关系与聊天取证链路。
DELIMITER //
DROP PROCEDURE IF EXISTS migrate_buddy_book_note_group//
CREATE PROCEDURE migrate_buddy_book_note_group()
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='buddy_relation' AND column_name='note_low') THEN
    ALTER TABLE buddy_relation ADD COLUMN note_low VARCHAR(100) NOT NULL DEFAULT '' AFTER created_at;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='buddy_relation' AND column_name='group_low') THEN
    ALTER TABLE buddy_relation ADD COLUMN group_low VARCHAR(16) NOT NULL DEFAULT '其他' AFTER note_low;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='buddy_relation' AND column_name='note_high') THEN
    ALTER TABLE buddy_relation ADD COLUMN note_high VARCHAR(100) NOT NULL DEFAULT '' AFTER group_low;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema=DATABASE() AND table_name='buddy_relation' AND column_name='group_high') THEN
    ALTER TABLE buddy_relation ADD COLUMN group_high VARCHAR(16) NOT NULL DEFAULT '其他' AFTER note_high;
  END IF;
END//
CALL migrate_buddy_book_note_group()//
DROP PROCEDURE IF EXISTS migrate_buddy_book_note_group//
DELIMITER ;
