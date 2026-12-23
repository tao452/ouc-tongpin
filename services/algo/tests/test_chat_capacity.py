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


def test_tiny_estimate_can_be_confirmed_below_first_ramp(capacity):
    result, _ = explore_with(capacity, lambda users, seconds: users <= 20)
    assert result == {"confirmed_users": 20, "first_failed_users": 30}


def test_worker_limit_does_not_count_as_success_or_replay(capacity, monkeypatch):
    now = [0.0]
    monkeypatch.setattr(capacity, "CLOCK", lambda: now[0])
    monkeypatch.setattr(capacity.time, "sleep", lambda dt: now.__setitem__(0, now[0] + dt))
    monkeypatch.setattr(capacity, "resource_sample", lambda: {})
    row = capacity.stage([None] * 50, 50, 15, "ramp", lambda *_: None, "chat")
    assert not row["passed"] and row["requests"] == 0
    assert row["busy"] == 10 and row["late"] == 0
    assert row["not_offered_after_stop"] == 140 and row["missed"] == 150


@pytest.fixture
def cohort(monkeypatch):
    monkeypatch.syspath_prepend(str(Path(__file__).resolve().parents[3] / "scripts/qa"))
    module = importlib.import_module("capacity_fixture")
    for key, value in {"GITHUB_ACTIONS": "true", "CAPACITY_RUNNER": "github-hosted",
                       "RUNNER_OS": "Linux"}.items():
        monkeypatch.setenv(key, value)
    config = {"WEB_PORT": "8080", "MYSQL_DATABASE": "ouc_tongpin", "MYSQL_USER": "tongpin"}
    for key, value in config.items():
        monkeypatch.setenv(key, value)
    monkeypatch.setattr(module, "settings", lambda: {**config, "JWT_SECRET": "fake"})
    monkeypatch.setattr(module, "Stack", Mock())
    monkeypatch.setattr(module, "sign", lambda key, uid: f"not-a-token-{uid}")
    return module


def test_no_sql_outside_disposable_context(cohort, monkeypatch):
    monkeypatch.setenv("CAPACITY_RUNNER", "self-hosted")
    with pytest.raises(RuntimeError, match="GitHub-hosted"), cohort.fixture():
        pytest.fail("Self-hosted runners are out of scope")
    cohort.Stack.assert_not_called()


def test_fixture_does_not_clean_a_collision(cohort):
    sql = cohort.Stack.return_value.sql
    sql.return_value = "0"
    with pytest.raises(RuntimeError, match="occupied"), cohort.fixture():
        pytest.fail("Never load an occupied range")
    assert sql.call_count == 1 and "DELETE" not in sql.call_args.args[0]


def test_fixture_pairs_unique_identities_and_cleans_even_on_failure(cohort):
    sql = cohort.Stack.return_value.sql
    sql.return_value = "1"
    with pytest.raises(RuntimeError, match="stop"), cohort.fixture() as actors:
        assert len({a.uid for a in actors}) == len({a.token for a in actors}) == 6400
        assert len({a.conversation for a in actors}) == 3200
        for i, a in enumerate(actors):
            b = actors[i ^ 1]
            assert (a.peer, a.conversation, a.last) == (b.uid, b.conversation, b.last)
            assert a.token not in repr(a)
        raise RuntimeError("stop")
    assert sql.call_count == 3 and "DELETE FROM users WHERE @owned" in sql.call_args.args[0]


def test_comparison_restores_candidate_after_stage_exception(cohort, monkeypatch):
    from contextlib import nullcontext

    monkeypatch.syspath_prepend(str(Path(__file__).resolve().parents[3] / "scripts/deploy"))
    comparison = importlib.import_module("compare_gateways")
    for key in ("GITHUB_RUN_ID", "GITHUB_SHA"):
        monkeypatch.setenv(key, "example")
    monkeypatch.setattr(comparison, "fixture", lambda: nullcontext([]))
    monkeypatch.setattr(comparison, "workers", lambda: nullcontext(None))
    monkeypatch.setattr(comparison.subprocess, "check_output", lambda *_: b"original")
    monkeypatch.setattr(comparison.Path, "read_bytes", lambda _: b"candidate")
    stack = Mock()
    stack.return_value.execute.side_effect = ["candidate", "TCP: inuse 5 tw 10"]
    monkeypatch.setattr(comparison, "Stack", stack)
    monkeypatch.setattr(comparison, "private_json", Mock())
    swap = Mock()
    monkeypatch.setattr(comparison, "swap", swap)
    monkeypatch.setattr(comparison, "stage", Mock(
        side_effect=[{"passed": True}, RuntimeError("diagnostic interrupted")]))
    with pytest.raises(RuntimeError, match="diagnostic interrupted"):
        comparison.main()
    assert swap.call_args_list == [call(b"original"), call(b"candidate")]


def test_capacity_is_opt_in_and_archived_before_browser_setup():
    import yaml

    root = Path(__file__).resolve().parents[3]
    workflow = yaml.safe_load((root / ".github/workflows/deploy-test.yml").read_text("utf-8"))
    steps = workflow["jobs"]["deploy"]["steps"]
    job, = [s for s in steps if s.get("id") == "capacity"]
    assert "github.event_name == 'workflow_dispatch'" in job["if"]
    assert "inputs.capacity != 'skip'" in job["if"]
    archive, = [s for s in steps if s.get("with", {}).get("name") == "capacity-evidence"]
    assert "always()" in archive["if"] and "steps.capacity.outcome" in archive["if"]
    browser, = [s for s in steps if "playwright install" in s.get("run", "")]
    assert steps.index(job) < steps.index(archive) < steps.index(browser)
    assert set(archive["with"]["path"].split()) == {
        "qa-private/chat-capacity.json", "qa-private/gateway-comparison.json"
    }
