import hashlib
import importlib.util
import json
import math
from pathlib import Path

import pytest

from match.models import Candidate, Profile, ScoreRequest
from match.scorer import Scorer
from scripts.build_match_features import build
from scripts.evaluate_match import reference_agrees

ROOT = Path(__file__).resolve().parents[3]
SPEC = importlib.util.spec_from_file_location(
    "feature_store", ROOT / "scripts/qa/verify_match_feature_store.py")
STORE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(STORE)


def test_w5_exports_all5000_pairs_with_lineage_without_raw_profiles_or_scores(tmp_path):
    output = tmp_path / "features.jsonl"
    report = build(output)
    rows = [json.loads(line) for line in output.read_text(encoding="utf-8").splitlines()]
    assert len(rows) == report["rows"] == 5000
    assert report["queries"] == 100
    assert report["split_rows"] == {"train": 3000, "development": 1000, "test": 1000}
    assert len({(r["query_id"], r["candidate_id"]) for r in rows}) == 5000
    assert not report["raw_profile_fields_exported"] and not report["scores_or_labels_exported"]
    assert not report["business_acceptance"] and report["excluded_rows"] == 0
    allowed = {"query_id", "candidate_id", "split", "cohort", "feature_version",
               "feature_definition_sha256", "config_sha256", "source_pair_sha256", "features"}
    assert all(set(row) == allowed for row in rows)
    assert all(row["query_id"].startswith("SYN-") for row in rows)
    for row in rows:
        values = row["features"]
        for name, available in values["available"].items():
            if not available:
                column = {"emotion": "emotion_similarity", "interests": "interest_jaccard",
                          "time": "time_jaccard", "distance": "distance_decay"}[name]
                assert values[column] == 0
        if not values["available"]["distance"]:
            assert values["distance_m"] is None
    original = output.read_bytes()
    with pytest.raises(ValueError, match="preserve prior"):
        build(output)
    assert output.read_bytes() == original
    repeated = tmp_path / "repeated.jsonl"
    second = build(repeated)
    assert repeated.read_bytes() == original
    assert second["output_sha256"] == report["output_sha256"]
    assert len(STORE.checked_rows(output)[0]) == 5000
    with pytest.raises(ValueError, match="Preserve prior SQL"):
        STORE.verify(output, "ouc-us12-test", output)


@pytest.mark.parametrize("change,reason", [
    ({"query": {"emotion_vector": [1, 0, 0, 0, 0, 0]}}, "raw profile"),
    ({"query_id": "real-user"}, "synthetic identifiers"),
    ({"config_sha256": "0" * 64}, "Mixed feature versions"),
])
def test_sql_validation_rejects_private_or_mixed_artifacts_before_connecting(tmp_path, change,
                                                                           reason):
    output = tmp_path / "invalid.jsonl"
    manifest = build(output)
    rows = [json.loads(line) for line in output.read_text(encoding="utf-8").splitlines()]
    rows[0].update(change)
    raw = "\n".join(json.dumps(row) for row in rows).encode()
    output.write_bytes(raw)
    with pytest.raises(ValueError, match="hash changed"):
        STORE.checked_rows(output)
    manifest["output_sha256"] = hashlib.sha256(raw).hexdigest()
    output.with_suffix(".manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
    with pytest.raises(ValueError, match=reason):
        STORE.checked_rows(output)


def test_m1_mathematical_difference_never_becomes_an_extra_scoring_dimension():
    query = Profile(emotion_vector=[1, 0, 0, 0, 0, 0])
    same = Candidate(id="SYN-SAME", emotion_vector=[1, 0, 0, 0, 0, 0])
    other = Candidate(id="SYN-OTHER", emotion_vector=[0, 1, 0, 0, 0, 0])
    result = Scorer().score(ScoreRequest(query=query, candidates=[same, other]))
    scores = {item["id"]: item for item in result["items"]}
    assert scores["SYN-SAME"]["score"] == 25
    assert scores["SYN-OTHER"]["score"] == 0
    assert scores["SYN-OTHER"]["features"]["emotion_complement"] == 1


def test_reference_metric_comparison_has_tolerance_without_accepting_large_drift():
    assert reference_agrees(0.5, 0.5 + 0.5e-12)
    assert not reference_agrees(0.5, 0.5 + 2e-12)
    assert not reference_agrees(math.nan, 0.5)
    assert not reference_agrees(0.5, math.inf)
