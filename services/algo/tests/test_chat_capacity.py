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
