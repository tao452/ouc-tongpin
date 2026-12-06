"""Local-only stack management. Stop retains the database volume. Never prints credentials."""
import argparse
import os
from pathlib import Path
import secrets
import subprocess
import shutil
from functools import lru_cache

ROOT = Path(__file__).resolve().parents[2]
PROJECT = "ouc-tongpin-local"
ENV = ROOT / ".env.local-buddy"


def local_settings():
    if not ENV.exists():
        return {}
    return dict(line.split("=", 1) for line in ENV.read_text(encoding="utf-8").splitlines()
                if "=" in line and not line.lstrip().startswith("#"))


@lru_cache(maxsize=1)
def docker_prefix():
    settings = local_settings()
    host = os.environ.get("LOCAL_DOCKER_HOST", settings.get("LOCAL_DOCKER_HOST", "")).strip()
    distro = os.environ.get("LOCAL_DOCKER_DISTRO", settings.get("LOCAL_DOCKER_DISTRO", "")).strip()
    if os.name == "nt" and (distro or not shutil.which("docker")):
        prefix = ["wsl"] + (["-d", distro] if distro else [])
        # A custom root-owned daemon may be selected explicitly in the private env file.
        if host:
            prefix += ["-u", "root"]
        prefix += ["--exec", "docker"]
    else:
        prefix = ["docker"]
    return prefix + (["--host", host] if host else [])


def linux_path(path):
    value = str(path.resolve()).replace("\\", "/")
    return "/mnt/" + value[0].lower() + value[2:] if docker_prefix()[0] == "wsl" else value


def docker(*args, **kwargs):
    return subprocess.run(docker_prefix() + list(args), **kwargs)


def compose(*args, **kwargs):
    return docker("compose", "--project-name", PROJECT, "--env-file", linux_path(ENV),
                  "-f", linux_path(ROOT / "infra/docker-compose.local.yml"), *args, **kwargs)


def sql(statement):
    result = compose("exec", "-T", "mysql", "sh", "-c",
        'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --default-character-set=utf8mb4 -utongpin -D ouc_tongpin -N -B',
        input=statement.encode("utf-8"), stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True)
    return result.stdout.decode("utf-8").strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["init", "start", "stop", "status", "build", "verify"])
    parser.add_argument("--cached", action="store_true", help="Use locally built jar/dist and the existing demo runtime images without downloading base images")
    parser.add_argument("--services", nargs="+", choices=["api", "web", "algo"],
                        help="Only rebuild/start the selected application services")
    args = parser.parse_args()
    if not ENV.exists():
        keys = ["MYSQL_ROOT_PASSWORD", "MYSQL_PASSWORD", "REDIS_PASSWORD", "JWT_SECRET", "ANON_ID_SECRET"]
        ENV.write_text("\n".join(key + "=" + secrets.token_hex(32) for key in keys)
                       + "\nADMIN_USER_IDS=1\nMODERATION_AI_BASE_URL=https://api.deepseek.com\n"
                       + "MODERATION_AI_MODEL=deepseek-v4-flash\nMODERATION_AI_API_KEY=\n", encoding="utf-8")
    if args.action == "init":
        print("Private .env.local-buddy is ready; configure the AI key before start. Existing values were preserved.")
        return 0
    commands = {"start": ["up", "-d", "--build", "--wait", "--wait-timeout", "240"],
                "stop": ["stop"], "status": ["ps"], "build": ["build"],
                "verify": ["exec", "-T", "algo", "python", "-m", "app.verify_moderation"]}
    if args.services and args.action != "start":
        parser.error("--services requires start")
    selected = set(args.services or ["api", "web", "algo"])
    if args.action in {"start", "build"} and "algo" in selected:
        configured = local_settings()
        missing = [key for key in ["MODERATION_AI_BASE_URL", "MODERATION_AI_API_KEY", "MODERATION_AI_MODEL"]
                   if not os.environ.get(key, configured.get(key, "")).strip()]
        if missing:
            parser.error("AI review needs server configuration in .env.local-buddy: " + ", ".join(missing)
                         + ". Use --services api web to update other fixes without restarting the current review service.")
    if args.cached:
        if args.action != "start":
            parser.error("--cached requires start")
        runtime = ROOT / "qa-private/local-runtime"
        api = runtime / "api"
        web = runtime / "web"
        api.mkdir(parents=True, exist_ok=True)
        web.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ROOT / "services/api-server/target/api-server-0.1.0.jar", api / "app.jar")
        shutil.copytree(ROOT / "apps/admin-web/dist", web / "dist", dirs_exist_ok=True)
        shutil.copy2(ROOT / "infra/nginx.conf", web / "nginx.conf")
        (api / "Dockerfile").write_text("FROM ouc-tongpin-demo-api:latest\nCOPY app.jar /app/app.jar\n", encoding="utf-8")
        (web / "Dockerfile").write_text("FROM ouc-tongpin-demo-web:latest\nCOPY dist/ /usr/share/nginx/html/\nCOPY nginx.conf /etc/nginx/conf.d/default.conf\n", encoding="utf-8")
        for component, directory in [("api", api), ("web", web)]:
            if component in selected:
                docker("build", "--pull=false", "-t", PROJECT + "-" + component, linux_path(directory), check=True)
        if "algo" in selected:
            algo = runtime / "algo"
            algo.mkdir(parents=True, exist_ok=True)
            shutil.copytree(ROOT / "services/algo/app", algo / "app", dirs_exist_ok=True)
            shutil.copy2(ROOT / "services/algo/requirements.txt", algo / "requirements.txt")
            (algo / "Dockerfile").write_text(
                "FROM ouc-tongpin-demo-algo:latest\nUSER root\nCOPY requirements.txt /app/requirements.txt\n"
                "RUN pip install --no-cache-dir -r /app/requirements.txt\nCOPY app/ /app/app/\nUSER appuser\n",
                encoding="utf-8")
            docker("build", "--pull=false", "-t", PROJECT + "-algo", linux_path(algo), check=True)
        commands["start"] = ["up", "-d", "--no-build", "--wait", "--wait-timeout", "240"]
    if args.services:
        commands["start"] += ["--no-deps", *args.services]
    result = compose(*commands[args.action]).returncode
    if args.action == "start" and result == 0:
        result = compose(*commands["verify"]).returncode
        if result:
            print("AI verification FAILED. Deployment is not ready; existing services/data are retained.")
            print("Fix AI settings, recreate algo, then run: python scripts/local/run.py verify")
    return result


if __name__ == "__main__":
    raise SystemExit(main())
