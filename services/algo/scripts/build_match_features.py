"""导出封存5000条模拟数据的W5特征快照，不调用评分接口或写入业务数据库。"""

import argparse
import hashlib
import json
import sys
from collections import Counter
from datetime import UTC, datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from evaluate_match import ROOT, load, sha  # noqa: E402

from match.features import features  # noqa: E402
from match.models import Candidate, FeatureValues, Profile  # noqa: E402
from match.scorer import Scorer  # noqa: E402

DATA = ROOT / "docs/algorithms/data"
DEFAULT_DATASET = DATA / "us12-synthetic.v1.jsonl.gz"
DEFAULT_MANIFEST = DATA / "us12-synthetic.v1.validation-v1_2.manifest.json"
DEFINITION = ROOT / "services/algo/match/feature-definition.v1.json"


def canonical_sha(value):
    raw = json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(raw.encode()).hexdigest()


def build(output, dataset=DEFAULT_DATASET, manifest_path=DEFAULT_MANIFEST):
    output = Path(output)
    report_path = output.with_suffix(".manifest.json")
    if output.exists() or report_path.exists() or output == report_path:
        raise ValueError("Output exists; preserve prior feature artifacts")
    protected = [dataset, manifest_path, DEFINITION, Path(__file__)]
    if any(output.resolve() == path.resolve() or report_path.resolve() == path.resolve()
           for path in protected):
        raise ValueError("Output conflicts with source artifacts")
    rows, source = load(dataset, manifest_path)
    definition = json.loads(DEFINITION.read_text(encoding="utf-8"))
    scorer = Scorer()
    if (scorer.sha256 != source["weights_sha256"]
            or definition["feature_version"] != scorer.config.feature_version
            or definition["distance_scale_m"] != scorer.config.distance_scale_m):
        raise ValueError("Feature definition and frozen configuration differ")
    if (definition["features"]["emotion_complement"]["participates_in_score"]
            or definition["business_acceptance"]):
        raise ValueError("Mathematical difference is not a business-complement score")
    exported, queries, identifiers, flags = [], {}, set(), Counter()
    for row in rows:
        qid = row["query_id"]
        query = Profile.model_validate(row["query"])
        candidate = Candidate.model_validate(row["candidate"])
        query_fingerprint = canonical_sha(row["query"])
        group = (row["split"], query_fingerprint)
        if qid in queries and queries[qid] != group:
            raise ValueError("Query profile or split changed within its group")
        queries[qid] = group
        key = (qid, candidate.id)
        if key in identifiers:
            raise ValueError("Duplicate feature pair")
        identifiers.add(key)
        value = FeatureValues.model_validate(features(query, candidate,
                                          scorer.config.distance_scale_m)).model_dump()
        flags.update(name for name, present in value["available"].items() if not present)
        exported.append(dict(query_id=qid, candidate_id=candidate.id, split=row["split"],
            cohort=row["cohort"], feature_version=scorer.config.feature_version,
            feature_definition_sha256=sha(DEFINITION), config_sha256=scorer.sha256,
            source_pair_sha256=canonical_sha({
                "query": row["query"], "candidate": row["candidate"]}),
            features=value))
    split_rows = dict(Counter(row["split"] for row in exported))
    if len(exported) != 5000 or len(queries) != 100 or split_rows != {
            "train": 3000, "development": 1000, "test": 1000}:
        raise ValueError("Frozen W5 dataset accounting changed")
    raw = ("\n".join(json.dumps(row, ensure_ascii=False, sort_keys=True,
                               separators=(",", ":")) for row in exported) + "\n").encode()
    report = dict(executed_at_utc=datetime.now(UTC).isoformat(), pipeline="w5-features-v1",
        rows=len(exported), queries=len(queries), split_rows=split_rows,
        unavailable_feature_rows=dict(flags), source_dataset_sha256=source["raw_sha256"],
        compressed_source_sha256=source["gzip_sha256"], source_manifest_sha256=sha(manifest_path),
        feature_definition_sha256=sha(DEFINITION), config_sha256=scorer.sha256,
        feature_version=scorer.config.feature_version,
        output_sha256=hashlib.sha256(raw).hexdigest(), output_bytes=len(raw),
        raw_profile_fields_exported=False, scores_or_labels_exported=False,
        emotion_complement_semantics="数学差异，非业务互补；不参与评分",
        source_mapping_review="PENDING_M5", business_acceptance=False,
        m3_reproduction="PENDING", excluded_rows=0,
        reproducibility="封存原始数据逐行保留；输出SHA标识实际产物，跨平台数值比较使用容差")
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("xb") as handle:
        handle.write(raw)
    with report_path.open("x", encoding="utf-8", newline="\n") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    return report


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--dataset", type=Path, default=DEFAULT_DATASET)
    parser.add_argument("--manifest", type=Path, default=DEFAULT_MANIFEST)
    args = parser.parse_args(argv)
    try:
        report = build(args.output, args.dataset, args.manifest)
    except (OSError, ValueError, KeyError, TypeError):
        print("特征导出失败：请核对封存数据、版本及输出路径", file=sys.stderr)
        return 2
    print(json.dumps(report, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
