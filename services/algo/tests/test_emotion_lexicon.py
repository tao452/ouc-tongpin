import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]


# test_emotion_lexicon_matches_contract 已随 Beta 重构下线：
# 情绪打卡与 /api/emotions/checkins 已删除，词库一致性校验不再适用。
# 24h 状态的分组词库由 #105 单独定义并配测试。


def test_poc_corpus_has_distinct_categories_and_ids():
    data = json.loads((ROOT / "scripts/w1/poc-cases.json").read_text(encoding="utf-8"))
    cases = data["cases"]
    assert len(cases) == len({c["id"] for c in cases}) == 128
    assert sum(c["expected_word"] is not None for c in cases) == 64
    assert sum(c["expected_word"] is None for c in cases) == 64
    assert len({c["category"] for c in cases}) >= 10
