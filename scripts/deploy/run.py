"""Standard deployment: private configuration, startup, then a real AI readiness check."""

import argparse
import os
import secrets
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ENV = ROOT / ".env"
SECRET_NAMES = {
    "MYSQL_ROOT_PASSWORD", "MYSQL_PASSWORD", "REDIS_PASSWORD", "JWT_SECRET", "ANON_ID_SECRET",
}


def initialize():
    template = (ROOT / ".env.example").read_text(encoding="utf-8")
    lines = []
    for line in template.splitlines():
        name = line.partition("=")[0]
        lines.append(f"{name}={secrets.token_hex(32)}" if name in SECRET_NAMES else line)
    try:
        descriptor = os.open(ENV, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:
        print("Existing .env preserved. Configure AI in that file; values are not displayed.")
        return 0
    with os.fdopen(descriptor, "w", encoding="utf-8", newline="\n") as output:
        output.write("\n".join(lines) + "\n")
    print("Created private .env with random infrastructure secrets. Set MODERATION_AI_API_KEY")
    print("and your WeChat settings before start. See infra/AI审核部署指南.md.")
    return 0


def compose(*args, **kwargs):
    return subprocess.run(
        ["docker", "compose", "--env-file", str(ENV),
         "-f", str(ROOT / "infra/docker-compose.yml"), *args],
        cwd=ROOT, check=False, **kwargs,
    ).returncode


def verify():
    result = compose("exec", "-T", "algo", "python", "-m", "app.verify_moderation")
    if result:
        print("AI verification FAILED. Deployment is not ready; services/data are retained.")
        print("Fix the reported reason, recreate algo to load changed settings, then run verify.")
    else:
        print("AI verification passed (one provider request; model accuracy is not evaluated).")
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["init", "start", "verify", "status", "stop"])
    action = parser.parse_args(argv).action
    try:
        if action == "init":
            return initialize()
        if not ENV.is_file():
            print("Missing .env. Run: python scripts/deploy/run.py init")
            return 1
        # Suppress parser output: malformed private env lines may contain credentials.
        if compose("config", "-q", stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL):
            print("Configuration check failed. Check Docker Compose and private .env values:")
            print("MODERATION_AI_API_KEY, database/cache passwords, JWT_SECRET and ANON_ID_SECRET.")
            return 1
        if action == "verify":
            return verify()
        if action == "start":
            result = compose("up", "-d", "--build", "--wait", "--wait-timeout", "240")
            return result if result else verify()
        return compose("ps" if action == "status" else "stop")
    except OSError:
        print("Cannot access private configuration or Docker. Check permissions and Docker PATH.")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
