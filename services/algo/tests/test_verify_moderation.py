import json

import httpx
import pytest

from app import verify_moderation
from app.services.ai_moderation import AiModerationService


@pytest.mark.parametrize("outcome", ["ALLOW", "BLOCK", "REVIEW", "OUTAGE"])
def test_deployment_check_reports_actual_ai_result_without_credentials(
    monkeypatch, capsys, outcome
):
    monkeypatch.setenv("MODERATION_AI_BASE_URL", "https://provider.example/v1")
    monkeypatch.setenv("MODERATION_AI_API_KEY", "private-deployment-test-key")
    monkeypatch.setenv("MODERATION_AI_MODEL", "deployment-test-model")

    def provider(request):
        assert request.headers["Authorization"] == "Bearer private-deployment-test-key"
        if outcome == "OUTAGE":
            return httpx.Response(401, text="private-provider-error")
        decision = {"decision": outcome, "category": "NONE" if outcome == "ALLOW" else "OTHER"}
        return httpx.Response(200, json={"choices": [{"finish_reason": "stop",
                              "message": {"content": json.dumps(decision)}}]})

    with httpx.Client(transport=httpx.MockTransport(provider)) as client:
        monkeypatch.setattr(verify_moderation, "service", AiModerationService(client=client))
        assert verify_moderation.main() == (0 if outcome == "ALLOW" else 1)
    output = capsys.readouterr().out
    report = json.loads(output)
    assert report["engine"] == "ai" and report["provider"] == "provider.example"
    assert report["status"] == ("PASS" if outcome == "ALLOW" else "FAIL")
    assert "private-deployment-test-key" not in output
    assert "private-provider-error" not in output


def test_missing_key_fails_without_contacting_provider(monkeypatch, capsys):
    monkeypatch.setenv("MODERATION_AI_API_KEY", "")

    def unexpected(_request):
        pytest.fail("Missing key must not trigger a paid request")

    with httpx.Client(transport=httpx.MockTransport(unexpected)) as client:
        monkeypatch.setattr(verify_moderation, "service", AiModerationService(client=client))
        assert verify_moderation.main() == 1
    assert json.loads(capsys.readouterr().out)["reason"] == "AI_NOT_CONFIGURED"


def test_wrong_engine_is_not_reported_as_ai(monkeypatch, capsys):
    monkeypatch.setattr(verify_moderation, "service", object())
    assert verify_moderation.main() == 1
    assert json.loads(capsys.readouterr().out)["reason"] == "NOT_AI_ENGINE"
