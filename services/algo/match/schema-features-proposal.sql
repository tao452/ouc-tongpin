-- W5数值特征快照草案，仅在本次隔离测试库验证；正式迁移及访问权限由M5确认。
-- 不保存原始情绪、兴趣、时间段、坐标、登录标识或真实学生资料。
CREATE TABLE match_pair_feature_snapshot_proposal (
    id BIGINT NOT NULL AUTO_INCREMENT,
    dataset_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    query_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    candidate_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    feature_version VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    feature_definition_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    config_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_pair_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    emotion_similarity DOUBLE NOT NULL,
    emotion_complement DOUBLE NOT NULL COMMENT '数学差异，非业务互补；不参与评分',
    interest_jaccard DOUBLE NOT NULL,
    time_jaccard DOUBLE NOT NULL,
    distance_decay DOUBLE NOT NULL,
    distance_m DOUBLE NULL,
    emotion_available BOOLEAN NOT NULL,
    interests_available BOOLEAN NOT NULL,
    time_available BOOLEAN NOT NULL,
    distance_available BOOLEAN NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_feature_pair_versions (dataset_sha256, query_key, candidate_key,
        feature_version, feature_definition_sha256, config_sha256),
    CONSTRAINT ck_pair_feature_range CHECK (
        emotion_similarity BETWEEN 0 AND 1 AND emotion_complement BETWEEN 0 AND 1
        AND interest_jaccard BETWEEN 0 AND 1 AND time_jaccard BETWEEN 0 AND 1
        AND distance_decay BETWEEN 0 AND 1 AND (distance_m IS NULL OR distance_m >= 0)),
    CONSTRAINT ck_pair_feature_flags CHECK (
        emotion_available IN (0, 1) AND interests_available IN (0, 1)
        AND time_available IN (0, 1) AND distance_available IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
