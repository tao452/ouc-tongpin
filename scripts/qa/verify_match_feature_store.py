"""仅在带专用标签的隔离Compose数据库验证W5特征快照。"""

import argparse
import hashlib
import json
import math
import re
import secrets
import subprocess
import sys
from datetime import UTC, datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "services/algo"))
from match.models import FeatureValues  # noqa: E402

TABLE = "match_pair_feature_snapshot_proposal"
DDL = ROOT / "services/algo/match/schema-features-proposal.sql"
NUMBERS = ("emotion_similarity", "emotion_complement", "interest_jaccard",
           "time_jaccard", "distance_decay", "distance_m")
FLAGS = ("emotion", "interests", "time", "distance")
COLUMNS = ("dataset_sha256", "query_key", "candidate_key", "feature_version",
           "feature_definition_sha256", "config_sha256", "source_pair_sha256",
           *NUMBERS, *(name + "_available" for name in FLAGS))


def checked_rows(path):
    """先验证完整产物和字段范围，再连接数据库；拒绝原始画像和混合版本。"""
    raw = path.read_bytes()
    manifest = json.loads(path.with_suffix(".manifest.json").read_bytes())
    if hashlib.sha256(raw).hexdigest() != manifest["output_sha256"]:
        raise ValueError("Feature artifact hash changed")
    if (manifest["business_acceptance"] or manifest["raw_profile_fields_exported"]
            or manifest["scores_or_labels_exported"] or manifest["excluded_rows"] != 0):
        raise ValueError("Unexpected artifact scope")
    rows = [json.loads(line) for line in raw.decode().splitlines()]
    fields = {"query_id", "candidate_id", "split", "cohort", "feature_version",
              "feature_definition_sha256", "config_sha256", "source_pair_sha256", "features"}
    pairs = set()
    for row in rows:
        if set(row) != fields:
            raise ValueError("Unexpected raw profile or output field")
        for name in ("query_id", "candidate_id"):
            if re.fullmatch(r"SYN-[A-Za-z0-9_-]{1,60}", row[name]) is None:
                raise ValueError("Only synthetic identifiers are accepted")
        if re.fullmatch(r"[A-Za-z0-9_.-]{1,64}", row["feature_version"]) is None:
            raise ValueError("Invalid feature version")
        for name in ("feature_definition_sha256", "config_sha256", "source_pair_sha256"):
            if re.fullmatch(r"[a-f0-9]{64}", row[name]) is None:
                raise ValueError("Invalid feature lineage hash")
        for name in ("feature_version", "feature_definition_sha256", "config_sha256"):
            if row[name] != manifest[name]:
                raise ValueError("Mixed feature versions")
        FeatureValues.model_validate(row["features"])
        pairs.add((row["query_id"], row["candidate_id"]))
    if (len(rows) != 5000 or len(pairs) != 5000
            or len({row["query_id"] for row in rows}) != 100):
        raise ValueError("Expected all5000 frozen feature pairs")
    if re.fullmatch(r"[a-f0-9]{64}", manifest["source_dataset_sha256"]) is None:
        raise ValueError("Invalid dataset hash")
    return rows, manifest


def verify(path, project, output):
    if output.exists():
        raise ValueError("Preserve prior SQL evidence")
    rows, manifest = checked_rows(path)
    if re.fullmatch(r"ouc-us12-[a-z0-9-]+", project) is None:
        raise ValueError("An explicitly named isolated US12 project is required")
    found = subprocess.check_output([
        "docker", "ps", "-q", "--filter", f"label=com.docker.compose.project={project}",
        "--filter", "label=com.docker.compose.service=mysql"], text=True).split()
    if len(found) != 1:
        raise ValueError("Expected exactly one owned test MySQL container")
    container = found[0]
    labels = json.loads(subprocess.check_output([
        "docker", "inspect", "--format", "{{json .Config.Labels}}", container], text=True))
    if (labels.get("com.ouc.qa.scope") != "us12-w5-features"
            or labels.get("com.docker.compose.project") != project):
        raise ValueError("MySQL container lacks the dedicated test label")

    def sql(statement, reader_password=None):
        # 密钥仅经容器环境或标准输入传递，证据不记录密钥及完整数据库日志。
        if reader_password is None:
            shell = 'export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"; '
            user = "root"
            payload = statement
        else:
            shell = 'IFS= read -r MYSQL_PWD; export MYSQL_PWD; '
            user = "qa_feature_reader"
            payload = reader_password + "\n" + statement
        shell += (f'exec mysql -u{user} -D "$MYSQL_DATABASE" '
                  '--default-character-set=utf8mb4 --batch --skip-column-names')
        return subprocess.run(["docker", "exec", "-i", container, "sh", "-c", shell],
                              input=payload.encode(), capture_output=True, check=False)

    def accepted(statement):
        result = sql(statement)
        if result.returncode:
            raise ValueError("MySQL feature validation failed; retain isolated environment")
        return result.stdout.decode().strip()

    exists = accepted(f"SHOW TABLES LIKE '{TABLE}';")
    if exists:
        raise ValueError("Test feature table exists; use a fresh project and volume")
    accepted(DDL.read_text(encoding="utf-8"))

    def values(row):
        item = row["features"]
        text = [manifest["source_dataset_sha256"], row["query_id"], row["candidate_id"],
                row["feature_version"], row["feature_definition_sha256"],
                row["config_sha256"], row["source_pair_sha256"]]
        return (["'" + value + "'" for value in text]
                + ["NULL" if item[name] is None else repr(item[name]) for name in NUMBERS]
                + [str(int(item["available"][name])) for name in FLAGS])

    prefix = f"INSERT INTO {TABLE}({','.join(COLUMNS)}) VALUES "
    inserts = ["(" + ",".join(values(row)) + ")" for row in rows]
    accepted(prefix + ",".join(inserts) + ";")
    stored = accepted(f"SELECT {','.join(COLUMNS)} FROM {TABLE} ORDER BY query_key,candidate_key;")
    actual = stored.splitlines()
    if len(actual) != 5000:
        raise ValueError("SQL row count differs")
    for row, line in zip(sorted(rows, key=lambda r: (r["query_id"], r["candidate_id"])),
                         actual, strict=True):
        received, expected = line.split("\t"), values(row)
        if len(received) != len(COLUMNS) or received[:7] != [x[1:-1] for x in expected[:7]]:
            raise ValueError("SQL lineage round-trip differs")
        for value, target in zip(received[7:], expected[7:], strict=True):
            if target == "NULL":
                if value != "NULL":
                    raise ValueError("SQL missing distance differs")
            elif not math.isclose(float(value), float(target), rel_tol=1e-12, abs_tol=1e-12):
                raise ValueError("SQL feature round-trip differs")
    checks = {}
    for name, column, value, code in [
        ("duplicate", None, None, b"1062"),
        ("feature_range", "emotion_similarity", "1.01", b"3819"),
        ("negative_distance", "distance_m", "-1", b"3819"),
        ("availability_boolean", "emotion_available", "2", b"3819"),
    ]:
        record = values(rows[0])
        if column:
            record[1] = "'SYN-INVALID-" + name + "'"
            record[COLUMNS.index(column)] = value
        rejected = sql(prefix + "(" + ",".join(record) + ");")
        if not rejected.returncode or code not in rejected.stderr:
            raise ValueError("Expected SQL constraint rejection: " + name)
        checks[name] = {"status": "PASS", "mysql_error": int(code)}
    password = secrets.token_hex(24)
    accepted("CREATE USER 'qa_feature_reader'@'localhost' IDENTIFIED BY '" + password + "';"
             "GRANT 'ouc_public_reader' TO 'qa_feature_reader'@'localhost';"
             "SET DEFAULT ROLE 'ouc_public_reader' TO 'qa_feature_reader'@'localhost';")
    denied = sql(f"SELECT * FROM {TABLE} LIMIT 1;", password)
    if not denied.returncode or b"1142" not in denied.stderr:
        raise ValueError("Public reader unexpectedly read feature snapshots")
    checks["public_reader_denied"] = {"status": "PASS", "mysql_error": 1142}
    if accepted(f"SELECT COUNT(*) FROM {TABLE};") != "5000":
        raise ValueError("Rejected writes changed row count")
    report = {"executed_at_utc": datetime.now(UTC).isoformat(), "project": project,
              "actual_rows": 5000, "query_groups": 100, "round_trip_rows": 5000,
              "row_count_after_rejected_writes": 5000, "checks": checks,
              "feature_artifact_sha256": manifest["output_sha256"],
              "source_dataset_sha256": manifest["source_dataset_sha256"],
              "feature_definition_sha256": manifest["feature_definition_sha256"],
              "ddl_sha256": hashlib.sha256(DDL.read_bytes()).hexdigest(),
              "sql_value_comparison_tolerance": 1e-12,
              "raw_profile_columns": False, "business_acceptance": False,
              "schema_status": "仅隔离库验证草案，正式迁移及权限待M5审核"}
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("x", encoding="utf-8", newline="\n") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--features", type=Path, required=True)
    parser.add_argument("--project", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(verify(args.features, args.project, args.output), ensure_ascii=False))


if __name__ == "__main__":
    main()
