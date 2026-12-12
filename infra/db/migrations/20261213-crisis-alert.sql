-- S3 / US-09: additive migration; encrypted text 24h, metadata/audit 30d.
USE ouc_tongpin;
CREATE TABLE IF NOT EXISTS crisis_alert (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  dedupe_key CHAR(64) NOT NULL,
  actor_id BIGINT NOT NULL,
  source VARCHAR(24) NOT NULL,
  level INT NOT NULL,
  reason_codes VARCHAR(200) NOT NULL,
  rule_version VARCHAR(64) NOT NULL,
  body_cipher TEXT NULL,
  body_expires_at DATETIME NOT NULL,
  status VARCHAR(24) NOT NULL,
  occurrences INT NOT NULL DEFAULT 1,
  assigned_to BIGINT NULL,
  created_at DATETIME NOT NULL,
  last_seen_at DATETIME NOT NULL,
  resolved_at DATETIME NULL,
  UNIQUE KEY uk_crisis_dedupe (dedupe_key),
  KEY ix_crisis_queue (status, level, created_at)
);
CREATE TABLE IF NOT EXISTS crisis_alert_audit (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  alert_id BIGINT NOT NULL,
  admin_id BIGINT NOT NULL,
  action VARCHAR(24) NOT NULL,
  note VARCHAR(500) NOT NULL,
  created_at DATETIME NOT NULL,
  KEY ix_crisis_audit (alert_id, id),
  CONSTRAINT fk_crisis_audit FOREIGN KEY (alert_id) REFERENCES crisis_alert(id) ON DELETE CASCADE
);
