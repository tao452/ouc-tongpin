"""Exercise chat refresh and capacity decisions without a server or database."""

import importlib
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, call

import pytest


@pytest.fixture
def capacity(monkeypatch):
    monkeypatch.syspath_prepend(str(Path(__file__).resolve().parents[3] / "scripts/qa"))
    return importlib.import_module("chat_capacity")


@pytest.fixture
def actor():
    return SimpleNamespace(uid=11, peer=12, conversation=50, last=70, token="synthetic")


@pytest.fixture
def detail():
    return {
        "id": 50,
        "counterpart": {"userId": 12, "verified": True, "credit": {"score": 80}},
        "topics": ["test"],
    }


@pytest.fixture
def message():
    return {"id": 70, "mine": True, "content": "hello"}


def test_refresh_uses_same_session_and_advances_cursor(capacity, actor, detail, message):
    client = Mock()
    client.get.side_effect = [detail, [message], detail, []]
    capacity.refresh(client, actor, first=True)
    capacity.refresh(client, actor, first=False)
    path = "/api/companion/conversations/50"
    assert client.get.call_args_list == [
        call(path, "synthetic"),
        call(f"{path}/messages?after=0", "synthetic"),
        call(path, "synthetic"),
        call(f"{path}/messages?after=70", "synthetic"),
    ]


@pytest.mark.parametrize("field", ["conversation", "counterpart"])
def test_rejects_another_chat_or_peer(capacity, actor, detail, message, field):
    if field == "conversation":
        detail["id"] = 51
    else:
        detail["counterpart"]["userId"] = 13
    client = Mock()
    client.get.side_effect = [detail, [message]]
    with pytest.raises(ValueError):
        capacity.refresh(client, actor, first=True)


@pytest.mark.parametrize("bad_id", [69, 71])
def test_initial_history_requires_expected_message(capacity, actor, detail, message, bad_id):
    client = Mock()
    client.get.side_effect = [detail, [dict(message, id=bad_id)]]
    with pytest.raises(ValueError):
        capacity.refresh(client, actor, first=True)


def test_missing_initial_history_is_a_failure(capacity, actor, detail):
    client = Mock()
    client.get.side_effect = [detail, []]
    with pytest.raises(ValueError):
        capacity.refresh(client, actor, first=True)


def test_poll_rejects_replayed_message(capacity, actor, detail, message):
    client = Mock()
    client.get.side_effect = [detail, [message]]
    with pytest.raises(ValueError):
        capacity.refresh(client, actor, first=False)


def explore_with(capacity, passes):
    trials = []

    def measure(users, seconds, phase):
        assert 0 < users <= 6400
        trial = {
            "users": users,
            "seconds": seconds,
            "phase": phase,
            "passed": passes(users, seconds),
        }
        trials.append(trial)
        return trial

    result = capacity.explore(measure)
    return result, trials


def test_explore_stops_at_upper_bound(capacity):
    result, trials = explore_with(capacity, lambda users, seconds: True)
    assert result["confirmed_users"] == 6400
    assert result["first_failed_users"] is None
    assert any(t["users"] == 6400 and t["seconds"] == 60 for t in trials)


def test_explore_confirms_highest_passing_stage(capacity):
    result, trials = explore_with(capacity, lambda users, seconds: users <= 400)
    assert result["confirmed_users"] == 400
    assert result["first_failed_users"] > 400
    assert any(t["users"] == 400 and t["seconds"] == 60 for t in trials)
    assert any(t["users"] == result["first_failed_users"] and not t["passed"] for t in trials)


def test_no_capacity_confirmed_when_every_stage_fails(capacity):
    result, trials = explore_with(capacity, lambda users, seconds: False)
    assert result["confirmed_users"] == 0
    assert result["first_failed_users"] in {t["users"] for t in trials}


def test_short_success_cannot_replace_failed_confirmation(capacity):
    result, trials = explore_with(capacity, lambda users, seconds: seconds < 60)
    assert any(t["passed"] for t in trials)
    assert any(t["seconds"] == 60 and not t["passed"] for t in trials)
    assert result["confirmed_users"] == 0


def test_mixed_schedule_per_minute(capacity):
    from collections import Counter

    plan = Counter(capacity.activity("mixed", i, tick)
                   for i in range(50) for tick in range(12))
    assert plan == {"home": 50, "inbox": 50, "credit": 50, "chat": 300, None: 150}
    assert all(capacity.activity("chat", i, 0) == "chat" for i in range(50))


def test_cannot_hide_home_latency_or_skips_in_chat_average(capacity):
    from collections import Counter

    plan = Counter(chat=99, home=1)
    results = [("ok", 10, 1, 2, "chat")] * 99

    def stats(extra):
        return capacity.summarize(results + extra, 100, 5, "ramp", 5, plan)

    assert stats([])["missed"] == 1 and not stats([])["passed"]
    slow = stats([("ok", 2001, 1, 2, "home")])
    assert slow["p95_ms"] == 10 and not slow["passed"]
    assert not stats([("http_500", 1, 1, 1, "home")])["passed"]
    assert stats([("ok", 2000, 1, 2, "home")])["passed"]


def test_mixed_read_contracts_and_bad_recommendations(capacity, actor):
    client = Mock()
    cards = [{"userId": i + 100, "score": 50} for i in range(20)]
    client.recommendations.return_value = cards
    client.get.side_effect = [[], [{"id": 50, "counterpart": {"userId": 12}}],
                              {"summary": {"score": 80}, "events": []}]
    for action in ("home", "inbox", "credit"):
        capacity.visit(client, actor, False, action)
    assert client.get.call_count == 3
    for uid in (actor.uid, actor.peer, 101):
        cards[0]["userId"] = uid
        with pytest.raises(ValueError, match="recommendations"):
            capacity.visit(client, actor, False, "home")


def test_requires_both_confirmation_windows(capacity):
    calls = iter([True, False])
    result, _ = explore_with(
        capacity, lambda n, s: n < 400 or (n == 400 and (s < 60 or next(calls))))
    assert 0 < result["confirmed_users"] < 400
    assert result["first_failed_users"] == 400
