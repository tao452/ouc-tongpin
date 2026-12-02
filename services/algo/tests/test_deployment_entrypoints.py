"""Deployment must not report success when the actual AI service check fails."""

import importlib.util
import subprocess
from pathlib import Path
from types import SimpleNamespace

import pytest

ROOT = Path(__file__).resolve().parents[3]


def entrypoint(name):
    spec = importlib.util.spec_from_file_location(name, ROOT / "scripts" / name / "run.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def test_init_generates_private_secrets_and_preserves_existing_file(tmp_path, monkeypatch):
    runner = entrypoint("deploy")
    template = (ROOT / ".env.example").read_text(encoding="utf-8")
    (tmp_path / ".env.example").write_text(template, encoding="utf-8")
    monkeypatch.setattr(runner, "ROOT", tmp_path)
    monkeypatch.setattr(runner, "ENV", tmp_path / ".env")
    assert runner.main(["init"]) == 0
    original = runner.ENV.read_bytes()
    settings = dict(line.split("=", 1) for line in original.decode().splitlines()
                    if "=" in line and not line.startswith("#"))
    generated = [settings[key] for key in runner.SECRET_NAMES]
    assert len(set(generated)) == len(generated)
    assert all(len(secret) == 64 for secret in generated)
    assert settings["MODERATION_AI_API_KEY"] == ""
    assert settings["WX_MOCK_ENABLED"] == "false"
    runner.ENV.write_bytes(original + b"# existing private deployment\n")
    assert runner.main(["init"]) == 0
    assert runner.ENV.read_bytes() == original + b"# existing private deployment\n"


@pytest.mark.parametrize("name", ["deploy", "local"])
@pytest.mark.parametrize("up_result,ai_result", [(0, 0), (0, 1), (7, 0)])
def test_start_requires_ai_pass_without_removing_data(
    tmp_path, monkeypatch, capsys, name, up_result, ai_result,
):
    runner = entrypoint(name)
    env = tmp_path / ".env"
    private = ("MODERATION_AI_BASE_URL=https://provider.example\n"
               "MODERATION_AI_MODEL=test-model\nMODERATION_AI_API_KEY=private-test-key\n")
    env.write_text(private, encoding="utf-8")
    monkeypatch.setattr(runner, "ENV", env)
    monkeypatch.setattr("sys.argv", ["run.py", "start"])
    calls = []

    def compose(*args, **_kwargs):
        calls.append(args)
        code = up_result if args[0] == "up" else ai_result if args[0] == "exec" else 0
        return code if name == "deploy" else SimpleNamespace(returncode=code)

    monkeypatch.setattr(runner, "compose", compose)
    assert runner.main() == (up_result or ai_result)
    checks = [call for call in calls if call[0] == "exec"]
    assert checks == ([] if up_result else [
        ("exec", "-T", "algo", "python", "-m", "app.verify_moderation"),
    ])
    assert not any(call[0] in {"down", "stop", "rm"} for call in calls)
    assert env.read_text(encoding="utf-8") == private
    output = capsys.readouterr().out
    assert "private-test-key" not in output
    if not up_result and ai_result:
        assert "not ready" in output


def test_configuration_failure_stops_before_start_and_hides_parser_output(tmp_path, monkeypatch):
    runner = entrypoint("deploy")
    env = tmp_path / ".env"
    env.write_text("MODERATION_AI_API_KEY=\n", encoding="utf-8")
    monkeypatch.setattr(runner, "ENV", env)
    calls = []

    def compose(*args, **kwargs):
        calls.append(args)
        assert kwargs["stdout"] == kwargs["stderr"] == subprocess.DEVNULL
        return 1

    monkeypatch.setattr(runner, "compose", compose)
    assert runner.main(["start"]) == 1
    assert calls == [("config", "-q")]
