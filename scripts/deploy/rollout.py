"""Two-slot API canary on the existing Compose stack, with an atomic one-command rollback.

The API shares MySQL/Redis/algo; only additive, backward-compatible migrations are supported.
Run migration separately before staging. Never rebuild, delete volumes or revert database data.
"""

import argparse
import json
import os
import re
import subprocess
import time
from contextlib import contextmanager
from datetime import UTC, datetime

from s3_support import PRIVATE, ROOT, private_json, tokens, valid_profile

STATE = PRIVATE / "rollout"
SLOTS = {"api", "api-canary"}


def nginx(stable, candidate=None, percent=0):
    if stable not in SLOTS or candidate not in SLOTS | {None}:
        raise ValueError("Unknown deployment slot")
    if percent not in {0, 5, 20, 50, 100} or (percent and not candidate):
        raise ValueError("Use a staged candidate and 0/5/20/50/100 percent")
    selected = candidate if percent == 100 else stable
    split = ""
    if percent in {5, 20, 50}:
        split = ('split_clients "$http_authorization$remote_addr$http_user_agent" $api_slot {\n'
                 f'  {percent}% "{candidate}";\n  * "{stable}";\n' + "}\n")
    else:
        split = 'map $host $api_slot { default "' + selected + '"; }\n'
    # Keep independent connections per live slot. An inactive or stopped candidate
    # must never be a prerequisite for validating the rollback configuration.
    slots = sorted({stable, candidate}) if percent in {5, 20, 50} else [selected]
    pools = "".join(f"""
upstream companion_{slot} {{
  zone companion_{slot} 64k;
  resolver 127.0.0.11 valid=5s ipv6=off;
  server {slot}:8080 resolve;
  keepalive 32;
  keepalive_timeout 10s;
}}
""" for slot in slots)
    return split + pools + r"""
server {
  listen 80;
  server_tokens off;
  root /usr/share/nginx/html;
  index index.html;
  client_max_body_size 16k;
  access_log off;
  error_log /dev/stderr crit;
  location = /api/moderation/check {
    proxy_pass http://algo:8000;
    proxy_connect_timeout 2s;
    proxy_read_timeout 25s;
  }
  location /api/ {
    proxy_pass http://companion_$api_slot;
    proxy_http_version 1.1;
    proxy_set_header Host $api_slot:8080;
    proxy_set_header Connection "";
    proxy_connect_timeout 2s;
    proxy_read_timeout 25s;
    add_header X-Release-Slot $api_slot always;
  }
  location /internal/ { return 404; }
  location / { try_files $uri $uri/ /index.html; }
}
"""


def atomic_text(path, text):
    temporary = path.with_suffix(".tmp")
    temporary.write_text(text, encoding="utf-8", newline="\n")
    temporary.replace(path)


@contextmanager
def lock():
    STATE.mkdir(parents=True, exist_ok=True)
    path = STATE / "operation.lock"
    try:
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError as exc:
        raise ValueError("Another rollout is running; inspect the lock before recovery") from exc
    try:
        os.close(descriptor)
        yield
    finally:
        path.unlink()


class Rollout:
    def __init__(self, token):
        self.token = token
        self.path = STATE / "state.json"
        self.routes = STATE / "routes"
        self.routes.mkdir(parents=True, exist_ok=True)
        self.config = self.routes / "default.conf"
        self.override = STATE / "compose.json"
        self.base = ["docker", "compose", "--env-file", str(ROOT / ".env"),
                     "-f", str(ROOT / "infra/docker-compose.yml")]

    def command(self, *args, input=None):
        result = subprocess.run(args, input=input, capture_output=True, text=True,
                                timeout=240, cwd=ROOT, check=False)
        if result.returncode:
            # Docker parser/error output may contain private environment values.
            raise ValueError("Docker operation failed; inspect service state locally")
        return result.stdout.strip()

    def compose(self, *args, override=True, input=None):
        extra = ["-f", str(self.override)] if override and self.override.exists() else []
        return self.command(*self.base, *extra, *args, input=input)

    def image(self, image):
        value = self.command("docker", "image", "inspect", "--format", "{{.Id}}", image)
        if not re.fullmatch(r"sha256:[0-9a-f]{64}", value):
            raise ValueError("Image is not a local immutable image ID")
        return value

    def read(self):
        if not self.path.exists():
            raise ValueError("No release state: run init first")
        state = json.loads(self.path.read_text(encoding="utf-8"))
        if state.get("version") != 1 or state.get("stable") not in SLOTS:
            raise ValueError("Unsupported release state")
        return state

    def save(self, state, action):
        state["updated_at"] = datetime.now(UTC).isoformat()
        state["history"].append({"action": action, "at": state["updated_at"],
                                 "stable": state["stable"], "candidate": state["candidate"],
                                 "percent": state["percent"], "images": dict(state["images"])})
        private_json(self.path, state)

    def configuration(self, state):
        services = {slot: {"image": image} for slot, image in state["images"].items()}
        if "api-canary" in services:
            services["api-canary"]["extends"] = {
                "file": str(ROOT / "infra/docker-compose.yml"), "service": "api"}
        services["web"] = {"volumes": [{
            "type": "bind", "source": str(self.routes),
            "target": "/etc/nginx/conf.d", "read_only": True}]}
        private_json(self.override, {"services": services})

    def healthy(self, slot):
        container = self.compose("ps", "-q", slot)
        if not container or "\n" in container:
            raise ValueError("Expected exactly one API container per slot")
        health = self.command("docker", "inspect", "--format",
                              "{{.State.Health.Status}}", container)
        if health != "healthy":
            raise ValueError("API slot is not healthy")
        # Token goes to curl over stdin, never command-line arguments or evidence.
        curl_config = ('url = "http://127.0.0.1:8080/api/companion/me"\n'
                       'header = "Authorization: Bearer ' + self.token + '"\n')
        response = self.compose("exec", "-T", slot, "curl", "--silent", "--fail",
                                "--max-time", "10", "--config", "-", input=curl_config)
        payload = json.loads(response)
        if payload.get("code") != 0 or not valid_profile(payload.get("data")):
            raise ValueError("API authenticated business check failed")

    def switch(self, state):
        before = self.config.read_text(encoding="utf-8") if self.config.exists() else None
        after = nginx(state["stable"], state["candidate"], state["percent"])
        atomic_text(self.config, after)
        try:
            self.compose("exec", "-T", "web", "nginx", "-t")
            self.compose("exec", "-T", "web", "nginx", "-s", "reload")
        except ValueError:
            if before is not None:
                atomic_text(self.config, before)
                self.compose("exec", "-T", "web", "nginx", "-t")
                self.compose("exec", "-T", "web", "nginx", "-s", "reload")
            raise

    def init(self):
        if self.path.exists():
            raise ValueError("Release state already exists; use status, stage or rollback")
        container = self.compose("ps", "-q", "api", override=False)
        current = self.command("docker", "inspect", "--format", "{{.Image}}", container)
        state = {"version": 1, "stable": "api", "candidate": None, "previous": None,
                 "percent": 0, "images": {"api": self.image(current)}, "history": []}
        self.healthy("api")
        self.configuration(state)
        atomic_text(self.config, nginx("api"))
        self.compose("up", "-d", "--no-deps", "--no-build", "--wait", "web")
        self.switch(state)
        self.save(state, "init")
        return state

    def stage(self, state, image):
        if state["percent"] != 0:
            raise ValueError("Rollback or accept the current canary before staging again")
        if not re.fullmatch(r"(?:sha256:|[a-zA-Z0-9./:_-]+@sha256:)[0-9a-f]{64}", image):
            raise ValueError("Pin a local sha256 image ID or a pulled repository digest")
        inactive = (SLOTS - {state["stable"]}).pop()
        candidate = self.image(image)
        # Freeze the rollback target; do not recreate the live stable container.
        state["images"][inactive] = candidate
        state["candidate"] = inactive
        state["previous"] = None
        self.configuration(state)
        self.compose("up", "-d", "--no-deps", "--no-build", "--wait",
                     "--wait-timeout", "180", inactive)
        self.healthy(inactive)
        self.save(state, "stage")
        return state

    def traffic(self, state, percent):
        if state["candidate"] is None:
            raise ValueError("Stage an image before changing traffic")
        self.healthy(state["stable"])
        if percent:
            self.healthy(state["candidate"])
        state["percent"] = percent
        self.switch(state)
        self.save(state, "traffic")
        return state

    def rollback(self, state):
        started = time.perf_counter()
        if state["candidate"] is None and state["previous"] is not None:
            state["stable"], state["previous"] = state["previous"], None
        self.healthy(state["stable"])
        state["percent"] = 0
        self.switch(state)
        state["last_rollback_seconds"] = round(time.perf_counter() - started, 3)
        self.save(state, "rollback")
        return state

    def accept(self, state):
        if state["percent"] != 100 or state["candidate"] is None:
            raise ValueError("Only a 100 percent canary can become the next baseline")
        self.healthy(state["candidate"])
        state["previous"] = state["stable"]
        state["stable"], state["candidate"], state["percent"] = state["candidate"], None, 0
        self.switch(state)
        self.save(state, "accept")
        return state


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "action", choices=["init", "status", "stage", "traffic", "rollback", "accept"])
    parser.add_argument("--token-file")
    parser.add_argument("--image")
    parser.add_argument("--percent", type=int, choices=[0, 5, 20, 50, 100])
    args = parser.parse_args(argv)
    try:
        if args.action != "status" and not args.token_file:
            raise ValueError("Provide a private token file for authenticated readiness checks")
        token = tokens(args.token_file)[0] if args.token_file else ""
        with lock():
            release = Rollout(token)
            if args.action == "init":
                state = release.init()
            else:
                state = release.read()
                if args.action == "stage":
                    state = release.stage(state, args.image or "")
                elif args.action == "traffic":
                    if args.percent is None:
                        raise ValueError("Provide a traffic percentage")
                    state = release.traffic(state, args.percent)
                elif args.action == "rollback":
                    state = release.rollback(state)
                elif args.action == "accept":
                    state = release.accept(state)
            print(json.dumps({key: state[key] for key in
                              ("stable", "candidate", "percent", "images", "updated_at")}))
        return 0
    except (OSError, ValueError, KeyError, subprocess.SubprocessError):
        print("Release operation failed; inspect private state, routing and service health.")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
